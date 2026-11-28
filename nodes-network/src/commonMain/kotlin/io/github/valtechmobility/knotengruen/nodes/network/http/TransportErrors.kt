package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgString

/**
 * What the node makes of a failed exchange (D4): a built-in transport's exact failure, else the Node.js
 * error [HttpTransportException.code] names, with got's message and `cause` object (Linux errno values, as in the
 * reference runs). `host`/`port` come from the node's request URL.
 */
internal fun HttpTransportException.toRequestFailure(url: HttpUrl): RequestFailure {
    exact?.let { return it }
    val text = message
    val code = code ?: return RequestFailure(null, text ?: "Request failed")
    CONNECT_ERRNOS[code]?.let { errno ->
        return connectFailure(errno, code, url.hostname.removePrefix("[").removeSuffix("]"), url.effectivePort, text)
    }
    return when (code) {
        HttpTransportException.ENOTFOUND -> RequestFailure(
            code,
            text ?: "getaddrinfo ENOTFOUND ${url.hostname}",
            cause = systemErrorCause(ERRNO_ENOTFOUND, code, "getaddrinfo", "hostname" to KgString(url.hostname))
        )

        HttpTransportException.ECONNRESET -> RequestFailure(
            code,
            text ?: "read ECONNRESET",
            cause = systemErrorCause(ERRNO_ECONNRESET, code, "read")
        )

        // TLS codes and every other code: `{code}` as the cause
        else -> tlsFailure(code, text ?: TLS_MESSAGES[code] ?: code)
    }
}

private val CONNECT_ERRNOS = mapOf(
    HttpTransportException.ECONNREFUSED to ERRNO_ECONNREFUSED,
    HttpTransportException.EHOSTUNREACH to ERRNO_EHOSTUNREACH,
    HttpTransportException.ETIMEDOUT to ERRNO_ETIMEDOUT
)

private val TLS_MESSAGES = mapOf(
    HttpTransportException.EPROTO to "TLS error",
    HttpTransportException.ERR_TLS_CERT_ALTNAME_INVALID to "certificate altname invalid",
    HttpTransportException.UNABLE_TO_VERIFY_LEAF_SIGNATURE to "unable to verify the first certificate"
)

/** A built-in transport's failure as an exception whose node output stays byte-identical ([toRequestFailure]). */
internal fun RequestFailure.asTransportException(): HttpTransportException =
    HttpTransportException(code, message).also { it.exact = this }

/**
 * A response header value as Node.js presents it: each received byte as one char (Latin-1, `rawHeaders`), so
 * `msg.headers` and got's UTF-8 decoding of `Location` behave the same on every platform. Transports return decoded
 * text (OkHttp decodes header lines as UTF-8), so non-ASCII values are re-encoded to their UTF-8 bytes. The Node.js
 * built-in already returns raw values ([HttpTransportResponse.rawLatin1Headers]). Bytes that were not valid UTF-8 were
 * replaced with U+FFFD by the decoder and cannot be recovered.
 */
internal fun nodeHeaderText(value: String): String {
    if (value.all { it.code < ASCII_LIMIT }) return value
    val bytes = value.encodeToByteArray()
    return CharArray(bytes.size) { (bytes[it].toInt() and BYTE_MASK).toChar() }.concatToString()
}

/** A connect failure with the Node.js system error got wraps (Linux errno values, as in the reference runs). */
internal fun connectFailure(
    errno: Int,
    code: String,
    host: String,
    port: Int,
    message: String? = null,
): RequestFailure = RequestFailure(
    code,
    message ?: "connect $code $host:$port",
    cause = systemErrorCause(errno, code, "connect", "address" to KgString(host), "port" to KgNumber(port.toDouble()))
)

internal fun tlsFailure(code: String, message: String): RequestFailure =
    RequestFailure(code, message, cause = systemErrorCause(null, code, null))

private const val ASCII_LIMIT = 0x80
private const val BYTE_MASK = 0xFF

// libuv negative errno values as reported by Node.js
internal const val ERRNO_ECONNREFUSED = -111
internal const val ERRNO_EHOSTUNREACH = -113
internal const val ERRNO_ENOTFOUND = -3008
internal const val ERRNO_ETIMEDOUT = -110
internal const val ERRNO_ECONNRESET = -104
