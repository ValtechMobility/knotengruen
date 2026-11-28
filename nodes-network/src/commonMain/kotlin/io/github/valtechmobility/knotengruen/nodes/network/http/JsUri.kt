// detekt: port of ECMAScript encodeURIComponent/decodeURIComponent (UTF-8 byte arithmetic);
// numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements", "MagicNumber")

package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.formatJsNumber

/** A JS `URIError` (`URI malformed`). */
internal class JsUriError : Exception("URI malformed")

/** JS URI helpers and Node's `querystring.stringify`. */
internal object JsUri {
    private const val HEX = "0123456789ABCDEF"

    /** Characters `encodeURIComponent` leaves alone besides ASCII letters and digits. */
    private const val COMPONENT_SAFE = "-_.!~*'()"

    /** JS `encodeURIComponent`; throws [JsUriError] for lone surrogates. */
    fun encodeURIComponent(s: String): String = percentEncode(s) { c ->
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in COMPONENT_SAFE
    }

    /** Percent-encodes UTF-8 bytes of every code point for which [keep] is false. */
    fun percentEncode(s: String, keep: (Char) -> Boolean): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.code < 0x80 && keep(c)) {
                out.append(c)
                i++
                continue
            }
            val cp: Int
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) throw JsUriError()
                cp = 0x10000 + ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
                i += 2
            } else if (c.isLowSurrogate()) {
                throw JsUriError()
            } else {
                cp = c.code
                i++
            }
            utf8(cp).forEach { b -> out.append('%').append(HEX[(b shr 4) and 0xF]).append(HEX[b and 0xF]) }
        }
        return out.toString()
    }

    private fun utf8(cp: Int): IntArray = when {
        cp < 0x80 -> intArrayOf(cp)

        cp < 0x800 -> intArrayOf(0xC0 or (cp shr 6), 0x80 or (cp and 0x3F))

        cp < 0x10000 -> intArrayOf(0xE0 or (cp shr 12), 0x80 or ((cp shr 6) and 0x3F), 0x80 or (cp and 0x3F))

        else -> intArrayOf(
            0xF0 or (cp shr 18),
            0x80 or ((cp shr 12) and 0x3F),
            0x80 or ((cp shr 6) and 0x3F),
            0x80 or (cp and 0x3F)
        )
    }

    /** JS `decodeURIComponent`; throws [JsUriError] for malformed sequences. */
    fun decodeURIComponent(s: String): String {
        if ('%' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        fun byteAt(p: Int): Int {
            if (p + 2 >= s.length || s[p] != '%') throw JsUriError()
            return s.substring(p + 1, p + 3).toIntOrNull(16)?.takeIf { s[p + 1] != '+' && s[p + 1] != '-' }
                ?: throw JsUriError()
        }
        while (i < s.length) {
            val c = s[i]
            if (c != '%') {
                out.append(c)
                i++
                continue
            }
            val b0 = byteAt(i)
            i += 3
            if (b0 < 0x80) {
                out.append(b0.toChar())
                continue
            }
            val (len, min) = when {
                b0 in 0xC0..0xDF -> 2 to 0x80
                b0 in 0xE0..0xEF -> 3 to 0x800
                b0 in 0xF0..0xF7 -> 4 to 0x10000
                else -> throw JsUriError()
            }
            var cp = b0 and (0xFF shr (len + 1))
            repeat(len - 1) {
                if (i >= s.length) throw JsUriError()
                val b = byteAt(i)
                if (b and 0xC0 != 0x80) throw JsUriError()
                cp = (cp shl 6) or (b and 0x3F)
                i += 3
            }
            if (cp < min || cp > 0x10FFFF || cp in 0xD800..0xDFFF) throw JsUriError()
            if (cp >= 0x10000) {
                val v = cp - 0x10000
                out.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
            } else {
                out.append(cp.toChar())
            }
        }
        return out.toString()
    }

    /** Node's `querystring.stringify(obj)` (`&`, `=`, `querystring.escape`). */
    fun stringifyQuery(obj: KgValue): String {
        val keys: List<Pair<String, KgValue>> = when (obj) {
            is KgObject -> obj.entries()
            is KgArray -> obj.items.mapIndexed { i, v -> i.toString() to v }
            is KgBuffer -> obj.bytes.mapIndexed { i, b -> i.toString() to KgNumber((b.toInt() and 0xff).toDouble()) }
            else -> return ""
        }
        val fields = StringBuilder()
        for ((k, v) in keys) {
            val ks = encodeURIComponent(k) + "="
            if (v is KgArray) {
                if (v.size == 0) continue
                if (fields.isNotEmpty()) fields.append('&')
                v.items.forEachIndexed { j, item ->
                    if (j > 0) fields.append('&')
                    fields.append(ks).append(encodeURIComponent(stringifyPrimitive(item)))
                }
            } else {
                if (fields.isNotEmpty()) fields.append('&')
                fields.append(ks).append(encodeURIComponent(stringifyPrimitive(v)))
            }
        }
        return fields.toString()
    }

    private fun stringifyPrimitive(v: KgValue): String = when (v) {
        is KgString -> v.value
        is KgNumber -> if (v.value.isFinite()) formatJsNumber(v.value) else ""
        is KgBool -> v.value.toString()
        KgNull, KgUndefined -> ""
        else -> ""
    }
}
