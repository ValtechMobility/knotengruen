// detekt: port of Node-RED 21-httprequest.js; control flow mirrors the upstream code
@file:Suppress(
    "CyclomaticComplexMethod",
    "LongMethod",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth"
)

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.mustache.Mustache
import io.github.valtechmobility.knotengruen.nodes.network.http.BuiltInTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.CookieCodec
import io.github.valtechmobility.knotengruen.nodes.network.http.CookieJar
import io.github.valtechmobility.knotengruen.nodes.network.http.DigestAuth
import io.github.valtechmobility.knotengruen.nodes.network.http.HashSum
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportRequest
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpUrl
import io.github.valtechmobility.knotengruen.nodes.network.http.JsUri
import io.github.valtechmobility.knotengruen.nodes.network.http.JsUriError
import io.github.valtechmobility.knotengruen.nodes.network.http.MultipartForm
import io.github.valtechmobility.knotengruen.nodes.network.http.RequestFailure
import io.github.valtechmobility.knotengruen.nodes.network.http.checkHeaders
import io.github.valtechmobility.knotengruen.nodes.network.http.lenientResponseParser
import io.github.valtechmobility.knotengruen.nodes.network.http.nodeHeaderText
import io.github.valtechmobility.knotengruen.nodes.network.http.platformErrorInfo
import io.github.valtechmobility.knotengruen.nodes.network.http.toRequestFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.io.encoding.Base64

/**
 * The `http request` node (Node-RED 5.0.8 `21-httprequest.js`, which uses `got`), on an [HttpTransport]
 * (the default is OkHttp on Android/JVM).
 *
 * Network I/O runs on [Dispatchers.Default] so request timeouts are wall-clock time even when the runtime runs on
 * a virtual-time test dispatcher; results are handled back on the runtime dispatcher.
 * Deferred (D12): `tls-config`, proxies (`proxy` config) and `msg.rejectUnauthorized = false` fail with
 * `unsupported: …`. Metrics/timing logs are not implemented (Node-RED only emits them when metrics are enabled).
 */
internal class HttpRequestNode internal constructor(
    env: NodeEnv,
    private val transport: HttpTransport,
    private val urlExpander: HttpUrlExpander? = null,
) : KgNode(env) {
    private val nodeUrl: String? = config["url"].takeIf { it.isTruthy() }?.toJsString()
    private val configMethod: KgValue = config["method"]
    private val nodeMethod: String = configMethod.takeIf { it.isTruthy() }?.toJsString() ?: "GET"
    private val paytoqs = config["paytoqs"] == KgBool(true) || config["paytoqs"] == KgString("query")
    private val paytobody = !paytoqs && config["paytoqs"] == KgString("body")
    private val sendErrorsToCatch = config["senderr"].isTruthy()
    private val headerDefs: List<KgObject> =
        (config["headers"] as? KgArray)?.items?.mapNotNull { it as? KgObject } ?: emptyList()
    private val ret: String = config["ret"].takeIf { it.isTruthy() }?.toJsString() ?: "txt"
    private val authType: String = config["authType"].takeIf { it.isTruthy() }?.toJsString() ?: "basic"
    private val tlsConfigured = config["tls"].isTruthy()
    private val proxyConfigured = config["proxy"].isTruthy()
    private val reqTimeout: Double = red.settings["httpRequestTimeout"].let { t ->
        if (t.isTruthy()) parseIntOr(t, DEFAULT_REQUEST_TIMEOUT_MS) else DEFAULT_REQUEST_TIMEOUT_MS
    }

    /** `this.credentials` — mutated like the reference (user/password taken over from URLs persist). */
    private val credentials: KgObject = config.credentials.deepCopy()
    private var count = 0
    private val insecureHTTPParser = config["insecureHTTPParser"].isTruthy()

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        count++
        val redirectList = KgArray()
        status(NodeStatus("blue", "dot", "httpin.status.requesting"))
        if (tlsConfigured) return fail(done, UnsupportedFeatureException("tls-config"))
        if (proxyConfigured) return fail(done, UnsupportedFeatureException("proxy"))
        // OkHttp (Android/JVM) parses leniently anyway; Node.js has no lenient parser here
        if (insecureHTTPParser && !lenientResponseParser) {
            return fail(done, UnsupportedFeatureException("insecureHTTPParser"))
        }

        val msgUrl = msg["url"]
        if (msgUrl.isTruthy() && nodeUrl != null && nodeUrl != msgUrl.toJsString()) {
            warn(red.t("common.errors.nooverride"))
        }
        // The host hook expands the configured URL (never msg.url); `{{` check + mustache use its result
        val configuredUrl = if (nodeUrl != null && urlExpander != null) {
            expandUrl(urlExpander, nodeUrl, msg) ?: return done()
        } else {
            nodeUrl
        }
        var url: String? = configuredUrl ?: msgUrl.takeIf { it.isTruthy() }?.toJsString()
        if (configuredUrl != null && configuredUrl.contains("{{")) url = Mustache.render(configuredUrl, msg)
        if (url.isNullOrEmpty()) {
            error(red.t("httpin.errors.no-url"), msg)
            done()
            return
        }
        if (url.contains("://") && !url.startsWith("http")) {
            warn(red.t("httpin.errors.invalid-transport"))
            status(NodeStatus("red", "ring", "httpin.errors.invalid-transport"))
            done()
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://$url"
        url = escapeLonePercents(url)

        var method = nodeMethod.uppercase().ifEmpty { "GET" }
        val msgMethod = msg["method"]
        if (msgMethod.isTruthy() && configMethod.isTruthy() && configMethod != KgString("use")) {
            warn(red.t("common.errors.nooverride"))
        }
        if (msgMethod.isTruthy() && configMethod == KgString("use")) method = msgMethod.toJsString().uppercase()

        var timeout = reqTimeout.takeIf { it != 0.0 } ?: FALLBACK_TIMEOUT_MS
        val requestTimeout = msg["requestTimeout"]
        if (requestTimeout != KgUndefined) {
            val n = requestTimeout.toJsNumber()
            when {
                n.isNaN() -> warn(red.t("httpin.errors.timeout-isnan"))
                n < 1 -> warn(red.t("httpin.errors.timeout-isnegative"))
                else -> timeout = n
            }
        }

        val headers = HeaderMap()
        val incoming = msg["headers"]
        if (incoming is KgObject) {
            if (incoming.containsKey(NODE_HASH_HEADER)) {
                val headerHash = incoming[NODE_HASH_HEADER]
                incoming.remove(NODE_HASH_HEADER)
                if (headerHash == KgString(HashSum.sum(incoming))) msg.remove("headers")
            }
            (msg["headers"] as? KgObject)?.entries()?.forEach { (hn, v) ->
                headers.update(headers.normaliseKnownHeader(hn), v)
            }
        }
        for (header in headerDefs) {
            val headerName: KgValue = when (val keyType = header["keyType"].toJsString()) {
                "other" -> header["keyValue"]
                "msg" -> evaluateOrNull(header["keyValue"], msg)
                else -> KgString(keyType)
            }
            if (!headerName.isTruthy()) continue
            val headerValue: KgValue = when (val valueType = header["valueType"].toJsString()) {
                "other" -> header["valueValue"]
                "msg" -> evaluateOrNull(header["valueValue"], msg)
                else -> KgString(valueType)
            }
            headers.update(headers.normaliseKnownHeader(headerName.toJsString()), headerValue)
        }

        val followRedirect = if (msg.containsKey("followRedirects")) msg["followRedirects"].isTruthy() else true

        val jar = CookieJar(red.clock::nowMillis)
        val jarUrl = HttpUrl.parseOrNull(url)
        headers["cookie"]?.let { cookieHeader ->
            if (cookieHeader !is KgString) {
                throw io.github.valtechmobility.knotengruen.core.model.JsTypeError(
                    "argument str must be a string"
                )
            }
            CookieCodec.parse(cookieHeader.value) { it }.forEach { (name, value) ->
                if (jarUrl != null) jar.setCookie(CookieCodec.serialize(name, value) { it }, jarUrl)
            }
            headers.remove("cookie")
        }
        (msg["cookies"] as? KgObject)?.entries()?.forEach { (name, c) ->
            val cookieValue = (c as? KgObject)?.get("value")
            when {
                c == KgNull || cookieValue == KgNull -> Unit

                // clears a cookie for http in/response; ignored here
                c.jsTypeOf() == "object" -> {
                    val v = (if (c is KgObject) c["value"] else KgUndefined).toJsString()
                    val serialised = if ((c as? KgObject)?.get("encode") == KgBool(false)) {
                        CookieCodec.serialize(name, v) { it }
                    } else {
                        CookieCodec.serialize(name, v)
                    }
                    if (jarUrl != null) jar.setCookie(serialised, jarUrl)
                }

                else -> if (jarUrl != null) jar.setCookie(CookieCodec.serialize(name, c.toJsString()), jarUrl)
            }
        }

        val parsedUrl = HttpUrl.parse(url)
        if (parsedUrl.username.isNotEmpty() && !credentials["user"].isTruthy()) {
            credentials["user"] = KgString(parsedUrl.username)
        }
        if (parsedUrl.password.isNotEmpty() && !credentials["password"].isTruthy()) {
            credentials["password"] = KgString(parsedUrl.password)
        }
        var digest = false
        if (credentials.size != 0) {
            when (authType) {
                "basic" -> if (credentials["user"].isTruthy() || credentials["password"].isTruthy()) {
                    if (credentials["user"] == KgUndefined) credentials["user"] = KgString("")
                    if (credentials["password"] == KgUndefined) credentials["password"] = KgString("")
                    val token = "${credentials["user"].toJsString()}:${credentials["password"].toJsString()}"
                    headers["Authorization"] = KgString("Basic " + Base64.encode(token.encodeToByteArray()))
                }

                "digest" -> digest = true

                "bearer" -> headers["Authorization"] = KgString(
                    "Bearer " + (credentials["password"].takeIf { it.isTruthy() }?.toJsString() ?: "")
                )
            }
        }

        var body: ByteArray? = null
        val payload = msg["payload"]
        if (method != "GET" && method != "HEAD" && payload != KgUndefined) {
            if (headers.isValue("content-type", "multipart/form-data") && payload.jsTypeOf() == "object") {
                val form = MultipartForm.of(payload)
                headers.remove("content-type")
                headers["content-type"] = KgString(form.contentType)
                body = form.bytes()
            } else {
                val bytes: ByteArray = when (payload) {
                    is KgString -> payload.value.encodeToByteArray()

                    is KgBuffer -> payload.bytes

                    is KgNumber -> payload.toJsString().encodeToByteArray()

                    else -> if (headers.isValue("content-type", "application/x-www-form-urlencoded")) {
                        JsUri.stringifyQuery(payload).encodeToByteArray()
                    } else {
                        if (headers["content-type"] == null || headers["content-type"] == KgNull) {
                            headers[headers.ctSet] = KgString("application/json")
                        }
                        KgJson.stringify(payload).encodeToByteArray()
                    }
                }
                if (headers["content-length"] == null || headers["content-length"] == KgNull) {
                    headers[headers.clSet] = KgNumber(bytes.size.toDouble())
                }
                body = bytes
            }
        }

        if (method == "GET" && payload != KgUndefined && paytoqs) {
            val qs = if (payload.jsTypeOf() == "object") {
                try {
                    JsUri.stringifyQuery(payload)
                } catch (ignored: JsUriError) {
                    null
                }
            } else {
                null
            }
            if (qs == null) {
                error(red.t("httpin.errors.invalid-payload"), msg)
                done()
                return
            }
            url += if (url.contains("?")) (if (url.endsWith("?")) "" else "&") + qs else "?$qs"
        } else if (method == "GET" && payload != KgUndefined && paytobody) {
            body = when (payload) {
                is KgString -> payload.value.encodeToByteArray()
                is KgBuffer -> payload.bytes
                is KgNumber -> payload.toJsString().encodeToByteArray()
                is KgBool -> null
                else -> KgJson.stringify(payload).encodeToByteArray()
            }
        }
        headers.restoreKnownHeaderCase()

        if (msg.containsKey("rejectUnauthorized")) {
            val ru = msg["rejectUnauthorized"]
            val reject: Boolean? = when {
                ru is KgBool -> ru.value
                ru is KgString && ru.value.lowercase() in setOf("true", "false") -> ru.value.lowercase() == "true"
                else -> null
            }
            if (reject == null) {
                warn(red.t("httpin.errors.rejectunauthorized-invalid"))
            } else if (!reject) {
                return fail(done, UnsupportedFeatureException("rejectUnauthorized=false"))
            }
        }

        val startUrl = HttpUrl.parse(url)
        // OkHttp and Node's fetch() cannot send GET/HEAD bodies (got's `allowGetBody`)
        if ((method == "GET" || method == "HEAD") && body != null) {
            return fail(done, UnsupportedFeatureException("request body with $method (paytoqs: body)"))
        }
        val digestCreds = if (digest) credentials.deepCopy() else null
        try {
            val result = withContext(Dispatchers.Default) {
                perform(
                    startUrl,
                    method,
                    headers.toList(),
                    body,
                    jar,
                    followRedirect,
                    timeout,
                    redirectList,
                    digestCreds
                )
            }
            onResponse(msg, result, redirectList)
            count--
            if (count == 0) status(NodeStatus.Clear)
            send(msg)
            done()
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnsupportedFeatureException) {
            fail(done, e)
        } catch (e: Throwable) {
            val failure = e as? RequestFailure ?: platformErrorInfo(e, startUrl)
            if (failure.code == "ETIMEDOUT" || failure.code == "ESOCKETTIMEDOUT") {
                error(red.t("common.notification.errors.no-response"), msg)
                status(NodeStatus("red", "ring", "common.notification.errors.no-response"))
            } else {
                error(failure, msg) // like node.error(err, msg): msg.error gets got's code and cause
                status(NodeStatus("red", "ring", failure.code ?: "undefined"))
            }
            msg["payload"] = KgString("$failure : $url")
            msg["statusCode"] = failure.code?.let { KgString(it) } ?: KgUndefined
            if (!sendErrorsToCatch) send(msg)
            count--
            done()
        }
    }

    /** A response as the node sees it: lower-case names, Node.js' Latin-1 view of the values. */
    private class NodeResponse(val status: Int, val headers: List<Pair<String, String>>, val body: ByteArray)

    private class Result(val response: NodeResponse, val url: HttpUrl, val warning: String? = null)

    /** got's request lifecycle: redirects (with cookies and `beforeRedirect` info), digest retry, timeouts. */
    private suspend fun perform(
        startUrl: HttpUrl,
        startMethod: String,
        startHeaders: List<Pair<String, KgValue>>,
        startBody: ByteArray?,
        jar: CookieJar,
        followRedirect: Boolean,
        timeout: Double,
        redirectList: KgArray,
        digestCreds: KgObject?,
    ): Result {
        var url = startUrl
        var method = startMethod
        var headers = startHeaders
        var body = startBody
        var redirects = 0
        var sentDigest = false
        while (true) {
            val response = hop(url, method, headers, body, jar, timeout)
            response.headers.filter { it.first == "set-cookie" }.forEach { jar.setCookie(it.second, url) }
            val location = response.headers.firstOrNull { it.first == "location" }?.second
            if (location != null && response.status in REDIRECT_CODES && followRedirect) {
                if (redirects >= MAX_REDIRECTS) {
                    throw RequestFailure(
                        "ERR_TOO_MANY_REDIRECTS",
                        "Redirected $MAX_REDIRECTS times. Aborting.",
                        "MaxRedirectsError"
                    )
                }
                redirects++
                if (response.status == HTTP_SEE_OTHER && method != "GET" && method != "HEAD") {
                    method = "GET"
                    body = null
                    headers = headers.filter { !it.first.equals("content-length", ignoreCase = true) }
                }
                val target = url.resolve(latin1ToUtf8(location))
                if (!target.sameOrigin(url)) {
                    headers = headers.filter { (n, _) -> n.lowercase() !in setOf("host", "cookie", "authorization") }
                }
                val info = KgObject()
                info["location"] = KgString(location)
                val setCookies = response.headers.filter { it.first == "set-cookie" }.map { it.second }
                if (setCookies.isNotEmpty()) info["cookies"] = CookieCodec.extractCookies(setCookies)
                redirectList.items += info
                url = target
                continue
            }
            if (digestCreds != null && response.status == HTTP_UNAUTHORIZED && !sentDigest) {
                sentDigest = true
                val retryHeaders = headers.toMutableList()
                val challenge = response.headers.firstOrNull { it.first == "www-authenticate" }?.second
                if (challenge != null) {
                    try {
                        val auth = DigestAuth.buildHeader(
                            digestCreds["user"].toJsString(),
                            digestCreds["password"].toJsString(),
                            method,
                            // got: the URL that received the challenge (after redirects)
                            url.pathAndQuery,
                            challenge
                        )
                        retryHeaders.removeAll { it.first.equals("authorization", ignoreCase = true) }
                        retryHeaders += "Authorization" to KgString(auth)
                    } catch (e: IllegalArgumentException) {
                        return Result(response, url, "Digest authentication failed: " + e.message)
                    }
                }
                headers = retryHeaders
                continue
            }
            return Result(response, url)
        }
    }

    // detekt 1.23.5 does not see that toRequestFailure carries the transport exception's code and message
    @Suppress("SwallowedException")
    private suspend fun hop(
        url: HttpUrl,
        method: String,
        headers: List<Pair<String, KgValue>>,
        body: ByteArray?,
        jar: CookieJar,
        timeout: Double,
    ): NodeResponse {
        val finalHeaders = mutableListOf<Pair<String, String>>()
        headers.forEach { (name, value) ->
            when (value) {
                KgUndefined -> Unit
                is KgArray -> value.items.forEach { finalHeaders += name to it.toJsString() }
                else -> finalHeaders += name to value.toJsString()
            }
        }
        val cookies = jar.cookieString(url)
        if (cookies.isNotEmpty()) {
            finalHeaders.removeAll { it.first.equals("cookie", ignoreCase = true) }
            finalHeaders += "cookie" to cookies
        }
        checkHeaders(finalHeaders, checkNames = transport !is BuiltInTransport)
        val ms = timeout.toLong().coerceAtLeast(1)
        val request = HttpTransportRequest(method, url.href, finalHeaders, body, ms)
        val response = try {
            withTimeout(ms) {
                try {
                    transport.exchange(request)
                } catch (e: CancellationException) {
                    throw cancellationFailure(e, url)
                } catch (e: UnsupportedFeatureException) {
                    currentCoroutineContext().ensureActive() // the node's timeout/close wins over the host's error
                    throw e
                } catch (e: HttpTransportException) {
                    currentCoroutineContext().ensureActive()
                    throw e.toRequestFailure(url)
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    throw e as? RequestFailure ?: platformErrorInfo(e, url)
                }
            }
        } catch (ignored: TimeoutCancellationException) {
            throw RequestFailure(
                "ETIMEDOUT",
                "Timeout awaiting 'request' for ${formatTimeout(timeout)}ms",
                "TimeoutError"
            )
        }
        val raw = response.rawLatin1Headers
        return NodeResponse(
            response.status,
            response.headers.map { (name, value) -> name.lowercase() to if (raw) value else nodeHeaderText(value) },
            response.body
        )
    }

    /**
     * A transport's [CancellationException]: the node's own cancellation (timeout, close) propagates; one thrown
     * while the node's coroutine is still active (the host's own timeout or scope) is a transport failure.
     */
    private suspend fun cancellationFailure(e: CancellationException, url: HttpUrl): Throwable {
        if (!currentCoroutineContext().isActive) return e
        return if (e is TimeoutCancellationException) {
            HttpTransportException(HttpTransportException.ETIMEDOUT).toRequestFailure(url)
        } else {
            HttpTransportException(null, e.message ?: "Request cancelled", e).toRequestFailure(url)
        }
    }

    private fun onResponse(msg: KgObject, result: Result, redirectList: KgArray) {
        result.warning?.let { warn(it) }
        val res = result.response
        msg["statusCode"] = KgNumber(res.status.toDouble())
        val headers = nodeHeaders(res.headers)
        msg["headers"] = headers
        // got's response.url: the full href (credentials and fragment included)
        msg["responseUrl"] = KgString(result.url.nodeHref)
        msg["payload"] = KgBuffer(res.body)
        msg["redirectList"] = redirectList
        msg["retry"] = KgNumber(0.0)
        (headers["set-cookie"] as? KgArray)?.let { arr ->
            msg["responseCookies"] = CookieCodec.extractCookies(arr.items.map { it.toJsString() })
        }
        headers[NODE_HASH_HEADER] = KgString(HashSum.sum(headers))
        if (ret != "bin") {
            var text = res.body.decodeToString()
            msg["payload"] = KgString(text)
            if (ret == "obj") {
                if (res.status == HTTP_NO_CONTENT) text = "{}"
                msg["payload"] = KgString(text)
                try {
                    msg["payload"] = KgJson.parse(text)
                } catch (ignored: Exception) {
                    warn(red.t("httpin.errors.json-error"))
                }
            }
        }
    }

    override suspend fun onClose(removed: Boolean) {
        status(NodeStatus.Clear)
    }

    /** The hook's result, or null after reporting its failure like "No url specified" (`node.error(text, msg)`). */
    @Suppress("TooGenericExceptionCaught") // anything the host throws is a node error and completes the message
    private suspend fun expandUrl(expander: HttpUrlExpander, url: String, msg: KgObject): String? = try {
        expander.expand(url, msg.deepClone() as KgObject)
    } catch (e: CancellationException) {
        // the node's own cancellation propagates; a hook's own one (e.g. its withTimeout) is a hook failure
        currentCoroutineContext().ensureActive()
        hookFailed(e, msg)
    } catch (e: Throwable) {
        hookFailed(e, msg)
    }

    private fun hookFailed(e: Throwable, msg: KgObject): String? {
        error(e.message ?: e::class.simpleName ?: "Error", msg)
        return null
    }

    private suspend fun evaluateOrNull(value: KgValue, msg: KgObject): KgValue = try {
        red.util.evaluateNodeProperty(value, "msg", this, msg)
    } catch (e: CancellationException) {
        throw e
    } catch (ignored: Exception) {
        KgUndefined
    }

    private fun fail(done: Done, e: Exception) {
        count--
        status(NodeStatus("red", "ring", e.message))
        done(e)
    }

    /** `opts.headers` with `updateHeader`/`normaliseKnownHeader` from 21-httprequest.js. */
    private class HeaderMap {
        private val map = LinkedHashMap<String, KgValue>()
        var ctSet = "Content-Type"
        var clSet = "Content-Length"

        operator fun get(name: String): KgValue? = map[name]
        operator fun set(name: String, value: KgValue) {
            map[name] = value
        }

        fun remove(name: String) = map.remove(name)

        /** `opts.headers[name] == value` (loose equality with a string). */
        fun isValue(name: String, value: String): Boolean {
            val v = map[name] ?: return false
            return (v is KgString || v is KgNumber || v is KgBool) && v.toJsString() == value
        }

        fun normaliseKnownHeader(name: String): String {
            val lower = name.lowercase()
            return when (lower) {
                "content-type" -> {
                    ctSet = name
                    lower
                }

                "content-length" -> {
                    clSet = name
                    lower
                }

                else -> name
            }
        }

        /** `updateHeader`: case-insensitive replace; a falsy value removes the header. */
        fun update(name: String, value: KgValue) {
            val hn = name.lowercase()
            val matching = map.keys.filter { it.lowercase() == hn }
            if (matching.isEmpty()) {
                map.remove(name)
                if (value.isTruthy()) map[name] = value
            } else {
                matching.forEach {
                    map.remove(it)
                    if (value.isTruthy()) map[name] = value
                }
            }
        }

        fun restoreKnownHeaderCase() {
            if (map.containsKey("content-type") && ctSet != "content-type") {
                val v = map.remove("content-type")!!
                map[ctSet] = v
            }
            if (map.containsKey("content-length") && clSet != "content-length") {
                val v = map.remove("content-length")!!
                map[clSet] = v
            }
        }

        /** got lower-cases header names, so for names differing only in case the last one wins. */
        fun toList(): List<Pair<String, KgValue>> {
            val byLower = LinkedHashMap<String, Pair<String, KgValue>>()
            map.forEach { (k, v) -> byLower[k.lowercase()] = k to v }
            return byLower.values.toList()
        }
    }

    public companion object {
        private const val NODE_HASH_HEADER = "x-node-red-request-node"
        private const val MAX_REDIRECTS = 21
        private const val DEFAULT_REQUEST_TIMEOUT_MS = 120000.0
        private const val FALLBACK_TIMEOUT_MS = 5000.0
        private const val HTTP_SEE_OTHER = 303
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_NO_CONTENT = 204
        private const val PERCENT_ESCAPE_LENGTH = 3
        private const val ASCII_LIMIT = 0x80
        private const val LATIN1_MAX = 0xFF
        private val REDIRECT_CODES = setOf(300, 301, 302, 303, 304, 307, 308)

        /** Node's `IncomingMessage` header rules: lower-case names, `set-cookie` array, duplicates dropped/joined. */
        private val DISCARD_DUPLICATES = setOf(
            "content-type", "content-length", "user-agent", "referer", "host", "authorization",
            "proxy-authorization", "if-modified-since", "if-unmodified-since", "from", "location", "max-forwards",
            "retry-after", "etag", "last-modified", "server", "age", "expires"
        )

        public val type: NodeType = typeWith(HttpTransports.default)

        /** The node type on [transport] (e.g. tests trusting a test-only CA) and the optional host [urlExpander]. */
        internal fun typeWith(transport: HttpTransport, urlExpander: HttpUrlExpander? = null): NodeType = NodeType(
            type = "http request",
            nodeSet = "node-red/httprequest",
            credentials = mapOf("user" to CredentialDef("text"), "password" to CredentialDef("password"))
        ) { HttpRequestNode(it, transport, urlExpander) }

        internal fun nodeHeaders(lines: List<Pair<String, String>>): KgObject {
            val headers = KgObject()
            for ((name, value) in lines) {
                val existing = headers[name]
                when {
                    name == "set-cookie" -> {
                        val arr = existing as? KgArray ?: KgArray().also { headers[name] = it }
                        arr.items += KgString(value)
                    }

                    existing == KgUndefined -> headers[name] = KgString(value)

                    name in DISCARD_DUPLICATES -> Unit

                    name == "cookie" -> headers[name] = KgString(existing.toJsString() + "; " + value)

                    else -> headers[name] = KgString(existing.toJsString() + ", " + value)
                }
            }
            return headers
        }

        /** The query-string `%` fix-up of 21-httprequest.js (`/(%.?.?)/g`, keep `%XX`, else `%` → `%25`). */
        internal fun escapeLonePercents(url: String): String {
            val q = url.indexOf('?')
            if (q < 0) return url
            val hostPath = url.substring(0, q)
            val query = url.substring(q + 1)
            if (query.isEmpty()) return url
            val out = StringBuilder()
            var i = 0
            while (i < query.length) {
                val c = query[i]
                if (c != '%') {
                    out.append(c)
                    i++
                    continue
                }
                var end = i + 1
                while (end < query.length && end < i + PERCENT_ESCAPE_LENGTH && !isLineTerminator(query[end])) end++
                val chunk = query.substring(i, end)
                val hex = chunk.length == PERCENT_ESCAPE_LENGTH && chunk[1].isHex() && chunk[2].isHex()
                out.append(if (hex) chunk else "%25" + chunk.substring(1))
                i = end
            }
            return "$hostPath?$out"
        }

        private fun isLineTerminator(c: Char) = c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029'
        private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        /**
         * `Buffer.from(location, 'binary').toString()`: header text is Latin-1 bytes holding UTF-8 on every platform
         * ([io.github.valtechmobility.knotengruen.nodes.network.http.nodeHeaderText]); chars above U+00FF cannot
         * occur.
         */
        private fun latin1ToUtf8(s: String): String =
            if (s.all { it.code < ASCII_LIMIT } || s.any { it.code > LATIN1_MAX }) {
                s
            } else {
                ByteArray(s.length) { s[it].code.toByte() }.decodeToString()
            }

        private fun parseIntOr(v: KgValue, fallback: Double): Double {
            val s = v.toJsString().trimStart()
            val m = Regex("^[+-]?\\d+").find(s) ?: return fallback
            val n = m.value.toDouble()
            return if (n == 0.0) fallback else n
        }

        private fun formatTimeout(t: Double): String = KgNumber(t).toJsString()
    }
}

private fun KgObject.deepCopy(): KgObject = KgObject().also { copy -> entries().forEach { (k, v) -> copy[k] = v } }
