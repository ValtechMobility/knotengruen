package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.Int8Array
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// Node.js: Node's http/https modules directly (no Ktor on js; before, the Ktor Js engine with its `fetch`
// replaced by the same http/https code). Node's global fetch() adds headers (accept, accept-language,
// sec-fetch-mode…), lower-cases header names and forbids TRACE — got (used by Node-RED) sits on http/https, so this
// is faithful. GET/HEAD bodies and `insecureHTTPParser` stay unsupported. TLS verification uses Node's CA
// store (bundled Mozilla roots, plus NODE_EXTRA_CA_CERTS), as in Node-RED (D12). The request headers are merged
// and the response headers read exactly as the Ktor Js engine did (kept its behaviour, see
// [ktorMergedHeaders] and [responseHeaders]); the query string is sent as given (Ktor regrouped repeated names).

internal actual fun createPlatformTransport(): HttpTransport = NodeHttpTransport

/** Node's http module rejects malformed responses (no `insecureHTTPParser` here). */
internal actual val lenientResponseParser: Boolean = false

/** The transport on Node's http/https modules: one exchange, no redirects, no automatic `User-Agent`. */
private object NodeHttpTransport : BuiltInTransport {
    override suspend fun exchange(request: HttpTransportRequest): HttpTransportResponse = try {
        val headers = requestHeaderObject(request)
        val body = request.body?.let { bytes ->
            val view = bytes.unsafeCast<Int8Array>()
            js("Buffer").from(view.buffer, view.byteOffset, view.length)
        }
        val raw: dynamic = suspendCancellableCoroutine<dynamic> { cont ->
            val req: dynamic = nodeRequest(
                request.url,
                request.method,
                headers,
                body,
                { response: dynamic -> if (cont.isActive) cont.resume(response) },
                { error: dynamic -> if (cont.isActive) cont.resumeWithException(error.unsafeCast<Throwable>()) }
            )
            cont.invokeOnCancellation { req.destroy(js("new Error('aborted')")) }
        }
        // `raw` is dynamic: no extension calls on it (they would be dynamic member calls)
        val status: Int = raw.status.unsafeCast<Int>()
        val bodyBytes: ByteArray = raw.body().unsafeCast<ByteArray>()
        // Node's `rawHeaders` are Latin-1 strings already: flagged, so the node does not convert the values again
        HttpTransportResponse(status, responseHeaders(raw.headers, request.method), bodyBytes, rawLatin1Headers = true)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: HttpTransportException) {
        throw e
    } catch (e: Throwable) {
        val url = HttpUrl.parseOrNull(request.url) ?: throw HttpTransportException(null, e.message ?: e.toString(), e)
        throw platformErrorInfo(e, url).asTransportException()
    }
}

/**
 * The request headers as the Ktor Js engine passed them to Node ([ktorMergedHeaders] into a plain object: a repeated
 * date header keeps its last value).
 */
private fun requestHeaderObject(request: HttpTransportRequest): dynamic {
    val result: dynamic = js("({})")
    for ((name, value) in ktorMergedHeaders(request)) result[name] = value
    return result
}

/**
 * The response headers as the Ktor Js engine read them: through a WHATWG `Headers` object (lower-cased names, values
 * of one name combined with `, `, `set-cookie` kept per line, invalid lines dropped), without `content-encoding` /
 * `content-length` when the response has a `Content-Encoding` (except for HEAD and OPTIONS requests).
 */
private fun responseHeaders(fetchHeaders: dynamic, method: String): List<Pair<String, String>> {
    val result = mutableListOf<Pair<String, String>>()
    fetchHeaders.forEach { value: String, key: String -> result += key.lowercase() to value }
    if (method != "HEAD" && method != "OPTIONS" && result.any { it.first == "content-encoding" }) {
        return result.filter { it.first != "content-encoding" && it.first != "content-length" }
    }
    return result
}

/** Node's http module writes header values as Latin-1 (`0x80–0xFF` allowed). */
internal actual val latin1HeaderValues: Boolean = true

/** Node's `crypto.randomUUID()` (the module, available since Node.js 14.17), as Node-RED uses it. */
internal actual fun secureRandomUuid(): String = js("require('crypto').randomUUID()").unsafeCast<String>()

/**
 * One exchange on Node's http/https: `onResponse({status, headers: WHATWG Headers, body(): ByteArray})` after the
 * whole body was read, `onError(err)` with the Node error. Returns the `ClientRequest` (for cancellation).
 */
private val nodeRequest: dynamic = js(
    """
    (function () {
      var http = require('http');
      var https = require('https');
      var NULL_BODY = { 101: true, 103: true, 204: true, 205: true, 304: true };
      return function (url, method, headers, body, onResponse0, onError0) {
        // settle once: a reset mid-body fires `error` on both the request and the response
        var settled = false;
        function onResponse(r) { if (!settled) { settled = true; onResponse0(r); } }
        function onError(e) { if (!settled) { settled = true; onError0(e); } }
        var u = new URL(url);
        var lib = u.protocol === 'https:' ? https : http;
        var req;
        try {
          req = lib.request(u, { method: method, headers: headers });
        } catch (e) { onError(e); return { destroy: function () {} }; }
        req.on('error', onError);
        req.on('response', function (res) {
          var chunks = [];
          res.on('data', function (c) { chunks.push(c); });
          res.on('error', onError);
          res.on('end', function () {
            try {
              var h = new Headers();
              var raw = res.rawHeaders;
              for (var i = 0; i + 1 < raw.length; i += 2) {
                try { h.append(raw[i], raw[i + 1]); } catch (e) { /* invalid header names are dropped */ }
              }
              var buf = NULL_BODY[res.statusCode] ? Buffer.alloc(0) : Buffer.concat(chunks);
              onResponse({
                status: res.statusCode,
                headers: h,
                body: function () { return new Int8Array(buf.buffer, buf.byteOffset, buf.length).slice(); }
              });
            } catch (e) { onError(e); }
          });
        });
        if (body != null) req.end(body); else req.end();
        return req;
      };
    })()
    """
)

/** The Node.js system error as `JSON.parse(JSON.stringify(err))` shows it (own enumerable primitive properties). */
private fun ownPrimitiveProperties(error: dynamic): KgObject {
    val result = KgObject()
    val keys: Array<String> = js("Object").keys(error).unsafeCast<Array<String>>()
    for (key in keys) {
        val value: dynamic = error[key]
        when (jsTypeOf(value)) {
            "string" -> result[key] = KgString(value.unsafeCast<String>())
            "number" -> result[key] = KgNumber(value.unsafeCast<Double>())
            "boolean" -> result[key] = KgBool(value.unsafeCast<Boolean>())
        }
    }
    return result
}

/** The Node error (`code`, `message`), possibly wrapped (`cause`). */
internal actual fun platformErrorInfo(e: Throwable, url: HttpUrl): RequestFailure {
    var cause: dynamic = e.asDynamic()
    var depth = 0
    while (cause != null && cause != undefined && depth < MAX_CAUSE_DEPTH) {
        val code = cause.code
        if (code != null && code != undefined && jsTypeOf(code) == "string") {
            val message = (cause.message as? String) ?: code as String
            return RequestFailure(code as String, message, cause = ownPrimitiveProperties(cause))
        }
        val next: dynamic = cause.cause
        cause = if (next != null && next != undefined) next else null
        depth++
    }
    return RequestFailure(null, e.message ?: e.toString())
}

private const val MAX_CAUSE_DEPTH = 8
