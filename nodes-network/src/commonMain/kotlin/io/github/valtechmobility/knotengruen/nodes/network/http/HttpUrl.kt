// detekt: WHATWG URL parsing (char codes, default ports); control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.JsTypeError

/**
 * A parsed `http:`/`https:` URL following the WHATWG URL rules Node's `new URL()` applies to these schemes
 * (lower-cased host, default port dropped, dot segments resolved, percent-encoding of the path/query encode sets).
 * Other schemes are not needed by the http request node.
 */
internal class HttpUrl private constructor(
    val scheme: String,
    val username: String,
    val password: String,
    val hostname: String,
    /** Empty when it is the scheme's default port. */
    val port: String,
    val path: String,
    /** Without `?`; null when the URL has no query. */
    val query: String?,
    /** Without `#`, percent-encoded; null when the URL has no fragment. Never sent, only part of [nodeHref]. */
    val fragment: String? = null,
) {
    val isHttps: Boolean get() = scheme == "https"
    val effectivePort: Int get() = port.toIntOrNull() ?: if (isHttps) HTTPS_PORT else HTTP_PORT
    val host: String get() = if (port.isEmpty()) hostname else "$hostname:$port"

    /** `pathname + search`. */
    val pathAndQuery: String get() = path + (query?.let { "?$it" } ?: "")

    /** The serialised URL without credentials and fragment (what is requested). */
    val href: String get() = "$scheme://$host$pathAndQuery"

    /** The serialised URL including credentials (Node's `url.href`). */
    val hrefWithCredentials: String
        get() {
            val auth = if (username.isEmpty() && password.isEmpty()) {
                ""
            } else {
                username + (if (password.isNotEmpty()) ":$password" else "") + "@"
            }
            return "$scheme://$auth$host$pathAndQuery"
        }

    /** Node's `url.href`: with credentials and fragment (got's `response.url`, i.e. `msg.responseUrl`). */
    val nodeHref: String get() = hrefWithCredentials + (fragment?.let { "#$it" } ?: "")

    fun sameOrigin(other: HttpUrl): Boolean = hostname == other.hostname && port == other.port

    /** Resolves [ref] (e.g. a `Location` header) against this URL. */
    fun resolve(ref: String): HttpUrl = parse(ref, this)

    override fun toString(): String = href

    companion object {
        private const val HTTP_PORT = 80
        private const val HTTPS_PORT = 443
        private const val MAX_PORT = 65535
        private const val SPACE_CODE = 0x20
        private val PRINTABLE_RANGE = 0x21..0x7E

        /** C0 controls, space, `"`, `#`, `<`, `>`, `?`, `` ` ``, `{`, `}` and non-ASCII. */
        private fun pathSafe(c: Char) = c.code in PRINTABLE_RANGE && c !in "\"#<>?`{}"
        private fun querySafe(c: Char) = c.code in PRINTABLE_RANGE && c !in "\"#<>'"
        private fun userinfoSafe(c: Char) = pathSafe(c) && c !in "/:;=@[\\]^|"
        private fun fragmentSafe(c: Char) = c.code in PRINTABLE_RANGE && c !in "\"<>`"

        /** `new URL(input, base)`; throws a JS `TypeError: Invalid URL` like Node. */
        fun parse(input: String, base: HttpUrl? = null): HttpUrl =
            parseOrNull(input, base) ?: throw JsTypeError("Invalid URL")

        fun parseOrNull(input: String, base: HttpUrl? = null): HttpUrl? {
            val s = input.trim { it.code <= SPACE_CODE }.filter { it != '\t' && it != '\n' && it != '\r' }
            val hash = s.indexOf('#')
            val fragment = if (hash < 0) null else encodeKeepingEscapes(s.substring(hash + 1), ::fragmentSafe)
            val url = parseWithoutFragment(if (hash < 0) s else s.substring(0, hash), base) ?: return null
            return HttpUrl(
                url.scheme,
                url.username,
                url.password,
                url.hostname,
                url.port,
                url.path,
                url.query,
                fragment
            )
        }

        private fun parseWithoutFragment(s: String, base: HttpUrl?): HttpUrl? {
            val schemeMatch = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):").find(s)
            if (schemeMatch != null) {
                val scheme = schemeMatch.groupValues[1].lowercase()
                if (scheme != "http" && scheme != "https") return null
                var rest = s.substring(schemeMatch.value.length).replace('\\', '/')
                if (base != null && base.scheme == scheme && !rest.startsWith("/")) {
                    return relative(rest, base)
                }
                rest = rest.trimStart('/')
                return absolute(scheme, rest)
            }
            if (base == null) return null
            val rest = s.replace('\\', '/')
            if (rest.startsWith("//")) return absolute(base.scheme, rest.trimStart('/'))
            return relative(rest, base)
        }

        private fun absolute(scheme: String, rest: String): HttpUrl? {
            val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) rest.length else it }
            val authority = rest.substring(0, authorityEnd)
            val at = authority.lastIndexOf('@')
            var user = ""
            var pass = ""
            if (at >= 0) {
                val info = authority.substring(0, at)
                val colon = info.indexOf(':')
                user = JsUri.percentEncode(if (colon < 0) info else info.substring(0, colon), ::userinfoSafe)
                pass = if (colon < 0) "" else JsUri.percentEncode(info.substring(colon + 1), ::userinfoSafe)
            }
            val hostPort = authority.substring(at + 1)
            val (hostname, port) = parseHostPort(hostPort, scheme) ?: return null
            val tail = rest.substring(authorityEnd)
            val q = tail.indexOf('?')
            val rawPath = if (q < 0) tail else tail.substring(0, q)
            val rawQuery = if (q < 0) null else tail.substring(q + 1)
            return HttpUrl(scheme, user, pass, hostname, port, normalisePath(rawPath), rawQuery?.let(::encodeQuery))
        }

        private fun relative(ref: String, base: HttpUrl): HttpUrl {
            val q = ref.indexOf('?')
            val rawPath = if (q < 0) ref else ref.substring(0, q)
            val rawQuery = if (q < 0) null else ref.substring(q + 1)
            val path = when {
                rawPath.isEmpty() -> base.path
                rawPath.startsWith("/") -> normalisePath(rawPath)
                else -> normalisePath(base.path.substringBeforeLast('/') + "/" + rawPath)
            }
            val query = if (rawPath.isEmpty() && rawQuery == null) base.query else rawQuery?.let(::encodeQuery)
            return HttpUrl(base.scheme, base.username, base.password, base.hostname, base.port, path, query)
        }

        private fun parseHostPort(hostPort: String, scheme: String): Pair<String, String>? {
            val hostEnd = if (hostPort.startsWith("[")) {
                hostPort.indexOf(']').takeIf { it > 0 }?.plus(1) ?: return null
            } else {
                hostPort.indexOf(':').let { if (it < 0) hostPort.length else it }
            }
            val rawHost = hostPort.substring(0, hostEnd)
            val rawPort = hostPort.substring(hostEnd).removePrefix(":")
            if (hostEnd < hostPort.length && hostPort[hostEnd] != ':') return null
            val host = (
                if (rawHost.contains('%')) {
                    runCatching { JsUri.decodeURIComponent(rawHost) }.getOrNull()
                        ?: return null
                } else {
                    rawHost
                }
                ).lowercase()
            if (host.isEmpty() ||
                host.any { it.code <= SPACE_CODE || (it in "#%/:<>?@\\^|" && !host.startsWith("[")) }
            ) {
                return null
            }
            if (rawPort.isNotEmpty() && (!rawPort.all { it in '0'..'9' } || rawPort.toLong() > MAX_PORT)) return null
            val default = if (scheme == "https") HTTPS_PORT.toLong() else HTTP_PORT.toLong()
            val port = if (rawPort.isEmpty() || rawPort.toLong() == default) "" else rawPort.toLong().toString()
            return host to port
        }

        private fun normalisePath(raw: String): String {
            val segments = raw.split('/').drop(1)
            val out = mutableListOf<String>()
            segments.forEachIndexed { i, seg ->
                val last = i == segments.size - 1
                when (seg.lowercase()) {
                    ".", "%2e" -> if (last) out.add("")

                    "..", ".%2e", "%2e.", "%2e%2e" -> {
                        if (out.isNotEmpty()) out.removeAt(out.size - 1)
                        if (last) out.add("")
                    }

                    else -> out.add(encodeKeepingEscapes(seg, ::pathSafe))
                }
            }
            return "/" + out.joinToString("/")
        }

        private fun encodeQuery(raw: String): String = encodeKeepingEscapes(raw, ::querySafe)

        /** Percent-encodes characters outside [safe]; existing `%` signs are kept as they are (WHATWG). */
        private fun encodeKeepingEscapes(s: String, safe: (Char) -> Boolean): String = try {
            JsUri.percentEncode(s) { it == '%' || safe(it) }
        } catch (ignored: JsUriError) {
            // lone surrogates become U+FFFD, like the WHATWG UTF-8 encoder
            JsUri.percentEncode(replaceLoneSurrogates(s)) { it == '%' || safe(it) }
        }

        private fun replaceLoneSurrogates(s: String): String = buildString {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                    append(c).append(s[i + 1])
                    i += 2
                    continue
                }
                append(if (c.isSurrogate()) '�' else c)
                i++
            }
        }
    }
}
