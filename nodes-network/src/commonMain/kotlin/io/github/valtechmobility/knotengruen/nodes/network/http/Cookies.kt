// detekt: ports of the cookie / tough-cookie npm modules; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")

package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString

/** Port of the `cookie` npm module 0.7.2 (`parse`/`serialize`) as used by the http request node. */
internal object CookieCodec {
    private val nameRe = Regex("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")
    private val valueRe = Regex("^(\"?)[\\u0021\\u0023-\\u002B\\u002D-\\u003A\\u003C-\\u005B\\u005D-\\u007E]*\\1$")

    /** `cookie.parse(str)`; [decode] defaults to `decodeURIComponent` when the value contains `%` (errors ignored). */
    fun parse(str: String, decode: (String) -> String = ::defaultDecode): LinkedHashMap<String, String> {
        val obj = LinkedHashMap<String, String>()
        val len = str.length
        if (len < 2) return obj
        var index = 0
        do {
            val eqIdx = str.indexOf('=', index)
            if (eqIdx == -1) break
            var endIdx = str.indexOf(';', index)
            if (endIdx == -1) {
                endIdx = len
            } else if (eqIdx > endIdx) {
                index = str.lastIndexOf(';', eqIdx - 1) + 1
                continue
            }
            val keyStart = startIndex(str, index, eqIdx)
            val keyEnd = endIndex(str, eqIdx, keyStart)
            val key = str.substring(keyStart, keyEnd)
            if (!obj.containsKey(key)) {
                var valStart = startIndex(str, eqIdx + 1, endIdx)
                var valEnd = endIndex(str, endIdx, valStart)
                if (valStart < len && str[valStart] == '"' && valEnd - 1 >= 0 && str[valEnd - 1] == '"') {
                    valStart++
                    valEnd--
                }
                val v = if (valStart <= valEnd) str.substring(valStart, valEnd) else ""
                obj[key] = try {
                    decode(v)
                } catch (ignored: JsUriError) {
                    v
                }
            }
            index = endIdx + 1
        } while (index < len)
        return obj
    }

    private fun startIndex(str: String, index: Int, max: Int): Int {
        var i = index
        do {
            if (i >= str.length) return max
            val c = str[i]
            if (c != ' ' && c != '\t') return i
        } while (++i < max)
        return max
    }

    private fun endIndex(str: String, index: Int, min: Int): Int {
        var i = index
        while (i > min) {
            val c = str[--i]
            if (c != ' ' && c != '\t') return i + 1
        }
        return min
    }

    private fun defaultDecode(s: String) = if ('%' in s) JsUri.decodeURIComponent(s) else s

    /** `cookie.serialize(name, value)` (no options); [encode] defaults to `encodeURIComponent`. */
    fun serialize(name: String, value: String, encode: (String) -> String = JsUri::encodeURIComponent): String {
        if (!nameRe.matches(name)) throw JsTypeError("argument name is invalid")
        val v = encode(value)
        if (!valueRe.matches(v)) throw JsTypeError("argument val is invalid")
        return "$name=$v"
    }

    /** `extractCookies(setCookie)` of 21-httprequest.js: `{name: {value, <attributes>}}`. */
    fun extractCookies(setCookie: List<String>): KgObject {
        val cookies = KgObject()
        for (c in setCookie) {
            val parsed = try {
                parse(c)
            } catch (ignored: Exception) {
                continue
            }
            val eq = c.indexOf('=')
            if (eq == -1) continue
            val key = c.substring(0, eq).trim()
            if (key.isEmpty()) continue
            val obj = KgObject()
            parsed.forEach { (k, v) -> obj[k] = KgString(v) }
            // parsedCookie.value = parsedCookie[key]; delete parsedCookie[key]
            val value = obj[key]
            obj.remove(key)
            obj["value"] = value
            cookies[key] = obj
        }
        return cookies
    }
}

/**
 * A minimal per-request cookie jar with tough-cookie's matching rules (host-only/domain cookies, path match,
 * secure, expiry via Max-Age/Expires) and its `getCookieString` order (longest path first, then creation order).
 * Invalid cookies are ignored (`ignoreError`/`ignoreInvalidCookies`). [nowMillis] is `Date.now()` for `Expires`
 * (the runtime's clock).
 */
internal class CookieJar(private val nowMillis: () -> Long) {
    private class Cookie(
        val name: String,
        var value: String,
        val domain: String,
        val hostOnly: Boolean,
        val path: String,
        val secure: Boolean,
        val created: Int,
    )

    private val cookies = mutableListOf<Cookie>()
    private var counter = 0

    /** tough-cookie `setCookieSync(setCookie, url, {ignoreError: true})`. */
    fun setCookie(setCookie: String, url: HttpUrl) {
        val parts = setCookie.split(';')
        val pair = parts[0]
        val eq = pair.indexOf('=')
        if (eq < 0) return
        val name = pair.substring(0, eq).trim()
        val value = pair.substring(eq + 1).trim()
        if (value.any { it.code < SPACE_CODE || it.code == DEL_CODE }) return
        var domain: String? = null
        var path: String? = null
        var secure = false
        var expired = false
        var maxAgeSeen = false
        for (attr in parts.drop(1)) {
            val aeq = attr.indexOf('=')
            val aName = (if (aeq < 0) attr else attr.substring(0, aeq)).trim().lowercase()
            val aValue = if (aeq < 0) "" else attr.substring(aeq + 1).trim()
            when (aName) {
                "domain" -> if (aValue.isNotEmpty()) domain = aValue.trimStart('.').lowercase()

                "path" -> path = aValue.takeIf { it.startsWith("/") }

                "secure" -> secure = true

                "max-age" -> aValue.toLongOrNull()?.let {
                    maxAgeSeen = true
                    expired = it <= 0
                }

                "expires" -> if (!maxAgeSeen && isPastDate(aValue)) expired = true
            }
        }
        val host = url.hostname
        if (domain != null && !domainMatch(host, domain)) return
        val cookiePath = path ?: defaultPath(url.path)
        val cookieDomain = domain ?: host
        val existing = cookies.indexOfFirst { it.name == name && it.domain == cookieDomain && it.path == cookiePath }
        if (expired) {
            if (existing >= 0) cookies.removeAt(existing)
            return
        }
        if (existing >= 0) {
            cookies[existing].value = value
        } else {
            cookies += Cookie(name, value, cookieDomain, domain == null, cookiePath, secure, counter++)
        }
    }

    /** tough-cookie `getCookieStringSync(url)`. */
    fun cookieString(url: HttpUrl): String = cookies
        .filter { c ->
            (if (c.hostOnly) c.domain == url.hostname else domainMatch(url.hostname, c.domain)) &&
                pathMatch(url.path, c.path) && (!c.secure || url.isHttps)
        }
        .sortedWith(compareByDescending<Cookie> { it.path.length }.thenBy { it.created })
        .joinToString("; ") { if (it.name.isEmpty()) it.value else "${it.name}=${it.value}" }

    private fun domainMatch(host: String, domain: String): Boolean =
        host == domain || (host.endsWith(".$domain") && !host.all { it.isDigit() || it == '.' })

    private fun pathMatch(reqPath: String, cookiePath: String): Boolean = reqPath == cookiePath || (
        reqPath.startsWith(cookiePath) &&
            (cookiePath.endsWith("/") || reqPath.getOrNull(cookiePath.length) == '/')
        )

    private fun defaultPath(path: String): String {
        if (!path.startsWith("/")) return "/"
        val idx = path.lastIndexOf('/')
        return if (idx == 0) "/" else path.substring(0, idx)
    }

    private fun isPastDate(s: String): Boolean {
        val millis = parseCookieDate(s) ?: return false
        return millis <= nowMillis()
    }

    internal companion object {
        /** RFC 6265 §5.1.1 cookie date as epoch millis (tough-cookie's `parseDate`, [CookieDate]); null if invalid. */
        fun parseCookieDate(s: String): Long? = CookieDate.parse(s)
    }
}

private const val SPACE_CODE = 0x20
private const val DEL_CODE = 0x7F
