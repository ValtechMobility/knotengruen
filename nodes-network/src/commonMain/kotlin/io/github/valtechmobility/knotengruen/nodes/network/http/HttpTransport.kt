package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.JsError
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
/**
 * Performs one HTTP exchange for the http request node; the host may send, rewrite, answer or refuse it.
 *
 * The node does everything Node-RED's `got` usage does around the wire (URL, headers, body encoding, auth, cookies,
 * redirects, digest retry, request timeout, mapping to `msg`); a transport is "one wire exchange" and must not
 * follow redirects, retry, keep cookies, cache, decompress or add authentication from the URL. It must be
 * thread-safe (one instance serves all nodes of all runtimes using the module, concurrently from
 * `Dispatchers.Default` threads; on Node.js the event loop) and must not block the calling thread.
 *
 * Built-in transports: [HttpTransports.default] (OkHttp 4.x on Android/JVM, DECISIONS D27 and D53; Node's
 * http/https on Node.js) and, on Android/JVM, `HttpTransports.okHttp(client)`.
 */
public fun interface HttpTransport {
    /**
     * Sends [request] once — no redirects, retries, cookies, caching or decompression — and returns the complete
     * response; suspends cancellably (the node cancels it on its request timeout and on node close); failures throw
     * [HttpTransportException] (or [io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException]).
     *
     * Cancellation must abort the underlying call and let the `CancellationException` propagate. A
     * `CancellationException` thrown while the node's coroutine is still active (the host's own timeout or scope) is
     * treated as a transport failure, not as the node's cancellation.
     */
    public suspend fun exchange(request: HttpTransportRequest): HttpTransportResponse
}

/** One request exactly as the http request node wants it sent (auth, cookies and body already applied). */
public class HttpTransportRequest(
    /** Upper-case method, e.g. `GET`, `POST`, `PROPFIND` (never GET/HEAD with a body). */
    public val method: String,
    /** Absolute `http:`/`https:` URL without credentials and fragment, query as built by the node. */
    public val url: String,
    /**
     * Header lines in send order, names as given by the flow, repeated names allowed (one entry per value). For host
     * transports the node has already checked them like Node.js: a name that is not an HTTP token fails with
     * `ERR_INVALID_HTTP_TOKEN`, a value with a forbidden character with `ERR_INVALID_CHAR`; neither reaches the
     * transport. The built-in transports check them themselves.
     */
    public val headers: List<Pair<String, String>>,
    /**
     * The body, or null for none; an empty array is an explicit empty body. Transports must not modify it: the array
     * is shared across redirect hops and the digest retry.
     */
    public val body: ByteArray?,
    /** The node's timeout for this exchange in ms; the node cancels the call when it expires (informational). */
    public val timeoutMillis: Long,
) {
    /** A copy with the given values replaced (for rewriting transports). */
    public fun copy(
        method: String = this.method,
        url: String = this.url,
        headers: List<Pair<String, String>> = this.headers,
        body: ByteArray? = this.body,
        timeoutMillis: Long = this.timeoutMillis,
    ): HttpTransportRequest = HttpTransportRequest(method, url, headers, body, timeoutMillis)

    /** The first value of header [name] (case-insensitive), or null. */
    public fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** `HttpTransportRequest(GET http://host/path?query)`: no headers or body; the URL includes the query. */
    override fun toString(): String = "HttpTransportRequest($method $url)"
}

/** The complete response of one exchange. */
public class HttpTransportResponse internal constructor(
    /** Status code of this response (redirects are returned as-is, never followed; no 1xx). */
    public val status: Int,
    /** Header lines in received order, names in any case, values as decoded text; repeated names allowed. */
    public val headers: List<Pair<String, String>>,
    /** The whole body as received (not decompressed); empty for none. */
    public val body: ByteArray,
    /**
     * The header values are Node's `rawHeaders` (one char per received byte) already; only the Node.js built-in sets
     * this. Everything else is decoded text that the node converts with [nodeHeaderText].
     */
    internal val rawLatin1Headers: Boolean,
) {
    public constructor(
        status: Int,
        headers: List<Pair<String, String>> = emptyList(),
        body: ByteArray = ByteArray(0),
    ) : this(status, headers, body, false)

    /** The first value of header [name] (case-insensitive), or null. */
    public fun header(name: String): String? = headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** `HttpTransportResponse(200, 3 headers, 512 bytes)`. */
    override fun toString(): String = "HttpTransportResponse($status, ${headers.size} headers, ${body.size} bytes)"
}

/**
 * A failed exchange. [code] is the Node.js error code (`msg.statusCode` of the error output, constants below; any
 * string is allowed, null = none). A null message lets the node use Node.js' message for known codes.
 */
public open class HttpTransportException(public val code: String?, message: String? = null, cause: Throwable? = null) :
    Exception(message, cause) {
    /** The exact failure of a built-in transport (byte-identical node output); null for host-made exceptions. */
    internal var exact: RequestFailure? = null

    public companion object {
        public const val ECONNREFUSED: String = "ECONNREFUSED"
        public const val ECONNRESET: String = "ECONNRESET"
        public const val EHOSTUNREACH: String = "EHOSTUNREACH"
        public const val ENOTFOUND: String = "ENOTFOUND"

        /** Reported like the node's own timeout ("no response from server"). */
        public const val ETIMEDOUT: String = "ETIMEDOUT"
        public const val EPROTO: String = "EPROTO"
        public const val ERR_TLS_CERT_ALTNAME_INVALID: String = "ERR_TLS_CERT_ALTNAME_INVALID"
        public const val UNABLE_TO_VERIFY_LEAF_SIGNATURE: String = "UNABLE_TO_VERIFY_LEAF_SIGNATURE"
        public const val CERT_HAS_EXPIRED: String = "CERT_HAS_EXPIRED"
        public const val DEPTH_ZERO_SELF_SIGNED_CERT: String = "DEPTH_ZERO_SELF_SIGNED_CERT"
        public const val SELF_SIGNED_CERT_IN_CHAIN: String = "SELF_SIGNED_CERT_IN_CHAIN"
    }
}

/** The built-in transports. */
public object HttpTransports {
    /**
     * The platform default (OkHttp 4.x on its own client on Android/JVM, Node's http/https on Node.js), created on
     * first use, shared process-wide, thread-safe; wrap it to delegate: `HttpTransport { r -> … default.exchange(r) }`.
     * Return the default's response unchanged; on Node.js its header values are Latin-1 byte strings. If you rewrite
     * the URL before calling the default, its error messages name the rewritten host.
     */
    public val default: HttpTransport = LazyTransport(::createPlatformTransport)
}

/**
 * A transport created on its first exchange (like Node's global http agent, whose pool outlives deploys). It is never
 * closed: a host-supplied OkHttpClient's dispatcher threads and connection pool belong to the app.
 */
internal class LazyTransport(create: () -> HttpTransport) : BuiltInTransport {
    private val delegate: HttpTransport by lazy(create)

    override suspend fun exchange(request: HttpTransportRequest): HttpTransportResponse = delegate.exchange(request)
}

/** The platform default transport ([HttpTransports.default] creates it on first use). */
internal expect fun createPlatformTransport(): HttpTransport

/**
 * Maps a platform exception to Node's error code and message (what `got` reports, e.g. `ECONNREFUSED` /
 * `connect ECONNREFUSED 127.0.0.1:1`); null code if unknown.
 */
internal expect fun platformErrorInfo(e: Throwable, url: HttpUrl): RequestFailure

/**
 * Whether the platform parses malformed responses leniently anyway: OkHttp (Android/JVM) does, so a node's
 * `insecureHTTPParser` option needs nothing there; Node.js' strict parser has no lenient mode here.
 */
internal expect val lenientResponseParser: Boolean

/**
 * Whether request header values may contain chars `0x80–0xFF` (sent as Latin-1 bytes, Node.js). OkHttp (JVM/Android)
 * writes header values as UTF-8 and accepts only ASCII, so such values are unsupported there.
 */
internal expect val latin1HeaderValues: Boolean

/**
 * A random (version 4) UUID from a cryptographically secure generator, as Node's `crypto.randomUUID()` (digest
 * `cnonce`). Platform functions instead of `kotlin.uuid`: the stdlib's JS implementation needs the global Web Crypto
 * `crypto`, which Node.js 18 (supported by the npm packages) only has behind a flag.
 */
internal expect fun secureRandomUuid(): String

/**
 * Node's `checkIsHttpToken` (`/^[\^_`a-zA-Z\-0-9!#$%&'*+.|~]+$/`): got fails with `ERR_INVALID_HTTP_TOKEN` for other
 * header names. Only host transports are checked ([BuiltInTransport]s check themselves, byte-identical output).
 */
private fun isHttpToken(name: String): Boolean =
    name.isNotEmpty() && name.all { c -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in TOKEN_SYMBOLS }

private const val TOKEN_SYMBOLS = "^_`-!#$%&'*+.|~"

/** Marks the library's own transports; the node leaves their header checks and errors to them. */
internal interface BuiltInTransport : HttpTransport

/**
 * Node's `checkInvalidHeaderChar` (`/[^\t\x20-\x7e\x80-\xff]/`): got fails with `ERR_INVALID_CHAR`; values with
 * `0x80–0xFF` are unsupported where [latin1HeaderValues] is false. With [checkNames] also [isHttpToken] per header
 * (name before value, as Node's `setHeader`).
 */
internal fun checkHeaders(headers: List<Pair<String, String>>, checkNames: Boolean) {
    for ((name, value) in headers) {
        if (checkNames && !isHttpToken(name)) {
            throw RequestFailure(
                "ERR_INVALID_HTTP_TOKEN",
                "Header name must be a valid HTTP token [\"$name\"]",
                cause = systemErrorCause(null, "ERR_INVALID_HTTP_TOKEN", null)
            )
        }
        if (value.any { c -> c != '\t' && c.code !in PRINTABLE_ASCII && c.code !in LATIN1_HIGH }) {
            throw RequestFailure(
                "ERR_INVALID_CHAR",
                "Invalid character in header content [\"$name\"]",
                cause = systemErrorCause(null, "ERR_INVALID_CHAR", null)
            )
        }
    }
    if (!latin1HeaderValues) {
        headers.firstOrNull { (_, value) -> value.any { it.code in LATIN1_HIGH } }?.let { (name, _) ->
            throw UnsupportedFeatureException("non-ASCII header value ($name)")
        }
    }
}

private const val PRINTABLE_ASCII_START = 0x20
private const val PRINTABLE_ASCII_END = 0x7E
private const val LATIN1_HIGH_START = 0x80
private const val LATIN1_HIGH_END = 0xFF
private val PRINTABLE_ASCII = PRINTABLE_ASCII_START..PRINTABLE_ASCII_END
private val LATIN1_HIGH = LATIN1_HIGH_START..LATIN1_HIGH_END

/**
 * A failed exchange in `got` terms: `name` (`RequestError`, `TimeoutError`, …), Node error `code`, message;
 * [cause] mirrors the Node.js system error got wraps (`msg.error.cause` in catch nodes).
 */
internal class RequestFailure(
    code: String?,
    message: String,
    name: String = "RequestError",
    cause: KgValue = KgUndefined,
) : JsError(message, name, code, cause)

/** A Node.js system error as `JSON.parse(JSON.stringify(err))` shows it: `{errno, code, syscall, ...}`. */
internal fun systemErrorCause(
    errno: Int?,
    code: String,
    syscall: String?,
    vararg extra: Pair<String, KgValue>,
): KgObject = KgObject().also { o ->
    errno?.let { o["errno"] = KgNumber(it.toDouble()) }
    o["code"] = KgString(code)
    syscall?.let { o["syscall"] = KgString(it) }
    extra.forEach { (k, v) -> o[k] = v }
}
