// detekt: control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.KgString
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

// Shared by the jvm and android compilations (added to both via srcDir in build.gradle.kts): OkHttp 4.x used
// directly (DECISIONS D27; no Ktor on the Android/JVM runtime classpath, so host apps may use any Ktor
// version). OkHttp uses the platform TLS stack (TLS 1.3) and trust store, and on Android the app's network security
// config (cleartext policy, per-domain trust anchors and pins).

/** Our own client when the host supplies none (OkHttp defaults; the node-specific settings are added per transport). */
private val defaultOkHttpClient: OkHttpClient by lazy { OkHttpClient() }

/**
 * One transport for every default node type: the [HttpRequestLimits] caps hold for all default-client requests of the
 * process together.
 */
private val defaultTransport: HttpTransport by lazy { OkHttpTransport(defaultOkHttpClient, HttpRequestLimits.DEFAULT) }

internal actual fun createPlatformTransport(): HttpTransport = defaultTransport

/** OkHttp parses responses leniently (e.g. a bare `\n` line end, `HTTP/1.0 200` without a reason phrase). */
internal actual val lenientResponseParser: Boolean = true

/**
 * Concurrency caps of the http request node's own OkHttp request queue (Android/JVM). Node-RED has none (Node's
 * agents use `maxSockets: Infinity`), but OkHttp runs every in-flight call on its own executor thread with its own
 * connection, so a message flood would otherwise create unbounded threads and sockets in the host process.
 *
 * The caps apply per transport (the default transport, or one `HttpTransports.okHttp(…)` call) across all node
 * node types and runtimes. Defaults: [maxRequests] 256 in flight in total, [maxRequestsPerHost] 64 per host — far above
 * typical fan-out flows (OkHttp's own defaults, 64 / 5, serialised a 6-way split to one API) while bounding threads
 * (~256 stacks) and file descriptors. Calls above a cap wait in the queue; as with a socket-limited agent under got,
 * that wait counts toward the node's request timeout (`httpRequestTimeout`, default 120 s, or `msg.requestTimeout`).
 */
public class HttpRequestLimits(
    public val maxRequests: Int = DEFAULT_MAX_REQUESTS,
    public val maxRequestsPerHost: Int = DEFAULT_MAX_REQUESTS_PER_HOST,
) {
    init {
        require(maxRequests >= 1) { "maxRequests < 1: $maxRequests" }
        require(maxRequestsPerHost >= 1) { "maxRequestsPerHost < 1: $maxRequestsPerHost" }
    }

    public companion object {
        public const val DEFAULT_MAX_REQUESTS: Int = 256
        public const val DEFAULT_MAX_REQUESTS_PER_HOST: Int = 64

        /** The limits of the default client and of [HttpTransports.okHttp] without explicit limits. */
        public val DEFAULT: HttpRequestLimits = HttpRequestLimits()
    }
}

/**
 * The http request transport on a **host-supplied [OkHttpClient]** (Android/JVM), e.g.
 * `NetworkNodes(transport = HttpTransports.okHttp(appClient))`; one request queue per call of this function.
 *
 * The node's client is derived with `client.newBuilder()`, so it keeps everything the host configured: the
 * dispatcher's executor (threads) and the connection pool, application and network interceptors (logging, auth
 * tokens, …), `socketFactory` and `dns` (e.g. bound to an `android.net.Network`), `sslSocketFactory`/trust manager,
 * `connectionSpecs`, certificate pinner, hostname verifier, proxy and authenticator. Only what Node-RED's semantics
 * (got) need is changed on the derived client: HTTP/1.1 only (got's default, no HTTP/2), no redirects (the node
 * follows them itself for `redirectList`/cookies), no retries (got `retry: 0`), no OkHttp timeouts (the node applies
 * `httpRequestTimeout`/`msg.requestTimeout` to each request), no cookie jar (the node keeps a cookie jar per
 * request), no response cache, no transparent gzip (got `decompress: false`), no empty body on DELETE/OPTIONS & co.,
 * and an own request queue on the host's executor with the caps of [limits] instead of OkHttp's 5-per-host /
 * 64-total defaults (Node's agents are unlimited, see [HttpRequestLimits]): flow requests neither wait behind the
 * app's calls nor hold up the app's queue.
 *
 * Security: the host's interceptors, authenticator and certificate settings apply to **every** request a flow
 * makes, to any URL — scope auth-token interceptors by host, or supply a dedicated client for Node-RED.
 * The node never closes the client, its dispatcher threads or its connection pool.
 */
public fun HttpTransports.okHttp(
    client: OkHttpClient,
    limits: HttpRequestLimits = HttpRequestLimits.DEFAULT,
): HttpTransport = LazyTransport { OkHttpTransport(client, limits) }

/**
 * The changes the node makes to the (host's) client, see [okHttp]. Network/TLS settings are never touched; requests
 * run on the base client's [executor] (its threads) through an own [Dispatcher] queue capped by [limits].
 */
internal fun OkHttpClient.Builder.httpRequestSemantics(
    executor: ExecutorService,
    limits: HttpRequestLimits,
): OkHttpClient.Builder = apply {
    dispatcher(
        Dispatcher(executor).apply {
            maxRequests = limits.maxRequests
            maxRequestsPerHost = limits.maxRequestsPerHost
        }
    )
    protocols(listOf(Protocol.HTTP_1_1))
    followRedirects(false)
    followSslRedirects(false)
    retryOnConnectionFailure(false)
    connectTimeout(0, TimeUnit.MILLISECONDS)
    readTimeout(0, TimeUnit.MILLISECONDS)
    writeTimeout(0, TimeUnit.MILLISECONDS)
    callTimeout(0, TimeUnit.MILLISECONDS)
    cookieJar(CookieJar.NO_COOKIES)
    cache(null)
    // first in their chains, so the host's interceptors see the request as it is sent
    interceptors().add(0, NoEmptyBody)
    networkInterceptors().add(0, NoTransparentGzip)
}

/**
 * Requests without content get an empty body whenever OkHttp permits one (e.g. DELETE, OPTIONS; see
 * [OkHttpTransport], as Ktor's OkHttp engine did), which OkHttp sends as `Content-Length: 0`; got
 * sends none. Drop it for methods that do not require a body.
 * An explicit empty payload on such methods is sent as a `Content-Length: 0` header without a body.
 */
private object NoEmptyBody : Interceptor {
    private val bodyRequired = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        val body = request.body
        return if (body != null && body.contentLength() == 0L && request.method !in bodyRequired) {
            chain.proceed(request.newBuilder().method(request.method, null).build())
        } else {
            chain.proceed(request)
        }
    }
}

/**
 * got runs with `decompress: false`: no `Accept-Encoding` is sent and bodies are returned as received. OkHttp adds
 * `Accept-Encoding: gzip` (and then decompresses) unless the request has the header; remove it again here.
 */
private object NoTransparentGzip : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        val userSet = chain.call().request().header("Accept-Encoding") != null
        return if (!userSet && request.header("Accept-Encoding") == "gzip") {
            chain.proceed(request.newBuilder().removeHeader("Accept-Encoding").build())
        } else {
            chain.proceed(request)
        }
    }
}

/** OkHttp's `Headers.checkValue` accepts only `\t` and `0x20–0x7E`; it writes header values as UTF-8. */
internal actual val latin1HeaderValues: Boolean = false

/** `UUID.randomUUID()` uses `SecureRandom`. */
internal actual fun secureRandomUuid(): String = java.util.UUID.randomUUID().toString()

internal actual fun platformErrorInfo(e: Throwable, url: HttpUrl): RequestFailure {
    val host = url.hostname.removePrefix("[").removeSuffix("]")
    val port = url.effectivePort
    val causes = generateSequence(e) { t -> t.cause.takeIf { it !== t } }.take(MAX_CAUSES).toList()
    val certificateError = causes.firstOrNull { it is CertificateException || it is CertPathValidatorException }
    val message = e.message
    return when {
        e is ConnectException -> connectFailure(ERRNO_ECONNREFUSED, "ECONNREFUSED", host, port)

        e is NoRouteToHostException -> connectFailure(ERRNO_EHOSTUNREACH, "EHOSTUNREACH", host, port)

        e is UnknownHostException -> RequestFailure(
            "ENOTFOUND",
            "getaddrinfo ENOTFOUND ${url.hostname}",
            cause = systemErrorCause(ERRNO_ENOTFOUND, "ENOTFOUND", "getaddrinfo", "hostname" to KgString(url.hostname))
        )

        e is SocketTimeoutException -> connectFailure(ERRNO_ETIMEDOUT, "ETIMEDOUT", host, port)

        // OkHttp: "Hostname <host> not verified: ..." (host name not in the certificate) or a pin mismatch
        e is SSLPeerUnverifiedException -> tlsFailure(
            "ERR_TLS_CERT_ALTNAME_INVALID",
            message ?: "certificate altname invalid"
        )

        certificateError != null -> tlsFailure(
            "UNABLE_TO_VERIFY_LEAF_SIGNATURE",
            certificateError.message ?: "unable to verify the first certificate"
        )

        e is SSLException -> tlsFailure("EPROTO", message ?: "TLS error")

        e is SocketException && message?.contains("reset", ignoreCase = true) == true ->
            RequestFailure(
                "ECONNRESET",
                "read ECONNRESET",
                cause = systemErrorCause(ERRNO_ECONNRESET, "ECONNRESET", "read")
            )

        else -> RequestFailure(null, message ?: e.toString())
    }
}

private const val MAX_CAUSES = 8
