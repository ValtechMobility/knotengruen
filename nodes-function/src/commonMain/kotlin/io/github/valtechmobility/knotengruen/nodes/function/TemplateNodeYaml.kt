// detekt: js-yaml subset: YAML 1.2 core schema scalars and escapes; numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "MagicNumber")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.toJsString

/** A js-yaml load error for documents inside the supported subset (e.g. duplicated keys). */
internal class YamlException(message: String) : Exception(message)

/**
 * `yaml.load(text)` of js-yaml 4 (default schema) for the subset of YAML that template output typically
 * produces: a single document that is empty, one scalar, or a flat block mapping of `key: value` lines,
 * with plain, single- and double-quoted scalars, comments and the implicit null/bool/int/float/timestamp
 * types. Anything else (nesting, sequences, flow collections, block scalars, anchors, tags, multi-line
 * scalars, directives, tabs) throws [UnsupportedFeatureException] (`unsupported: yaml …`) instead of
 * risking a result that differs from js-yaml. The parser nodes (and thus full YAML) are deferred.
 */
internal object YamlSubset {
    fun load(input: String): KgValue {
        var text = input.removePrefix("\uFEFF")
        text.firstOrNull {
            (it < ' ' && it != '\n' && it != '\r') || it in '\u007f'..'\u009f' ||
                it in "\u2028\u2029\uFEFF"
        }
            ?.let { unsupported(if (it == '\t') "tabs" else "special characters") }
        // js-yaml: a stream without content (after leading spaces) holds no document → undefined
        if (text.isNotEmpty() && !text.endsWith('\n') && !text.endsWith('\r')) text += "\n"
        if (text.indexOfFirst { it != ' ' }.let { if (it < 0) text.length else it } >=
            text.length - 1
        ) {
            return KgUndefined
        }

        val lines = text.split(Regex("\r\n|\r|\n")).withIndex().filter { (_, line) ->
            val trimmed = line.trimStart(' ')
            trimmed.isNotEmpty() && !trimmed.startsWith('#')
        }
        if (lines.isEmpty()) return KgNull
        for ((_, line) in lines) {
            if (line.startsWith(' ')) unsupported("indentation")
            if (line.startsWith("---") || line.startsWith("...") ||
                line.startsWith('%')
            ) {
                unsupported("documents and directives")
            }
        }
        val separators = lines.map { (_, line) -> separatorIndex(line) }
        if (lines.size == 1 && separators[0] < 0) return scalar(lines[0].value, resolve = true)

        val result = KgObject()
        lines.forEachIndexed { i, (lineIndex, line) ->
            val sep = separators[i]
            if (sep < 0) unsupported("multi-line scalars")
            val rawKey = line.substring(0, sep).trimEnd(' ')
            if (rawKey.isEmpty()) unsupported("empty keys")
            if (rawKey == "<<") unsupported("merge keys")
            val key = when (val k = scalar(rawKey, resolve = true)) {
                is KgDate -> unsupported("timestamp keys")
                else -> k.toJsString()
            }
            if (result.containsKey(key)) throw YamlException("duplicated mapping key (${lineIndex + 1}:1)")
            result[key] = scalar(line.substring(sep + 1), resolve = true)
        }
        return result
    }

    private fun unsupported(what: String): Nothing = throw UnsupportedFeatureException("yaml $what")

    /** Index of the `:` that separates an implicit key from its value (followed by a space or end of line), or -1. */
    private fun separatorIndex(line: String): Int {
        if (line[0] == '"' || line[0] == '\'') {
            if (quotedEnd(line, 0) < line.length && line.substring(quotedEnd(line, 0)).trimStart(' ').startsWith(':')) {
                unsupported("quoted keys")
            }
            return -1
        }
        for (i in line.indices) {
            val c = line[i]
            if (c == ':' && (i + 1 == line.length || line[i + 1] == ' ')) return i
            if (c == '#' && i > 0 && line[i - 1] == ' ') return -1
        }
        return -1
    }

    /** Index just after the closing quote of the quoted scalar starting at [start], or `line.length` if unclosed. */
    private fun quotedEnd(line: String, start: Int): Int {
        val quote = line[start]
        var i = start + 1
        while (i < line.length) {
            val c = line[i]
            when {
                quote == '\'' && c == '\'' -> if (i + 1 < line.length && line[i + 1] == '\'') i++ else return i + 1
                quote == '"' && c == '\\' -> i++
                quote == '"' && c == '"' -> return i + 1
            }
            i++
        }
        return line.length + 1
    }

    /** A scalar node occupying the rest of a line (leading spaces and trailing comments allowed). */
    private fun scalar(raw: String, resolve: Boolean): KgValue {
        val s = raw.trimStart(' ')
        if (s.isEmpty() || s.startsWith('#')) return KgNull
        if (s[0] == '\'' || s[0] == '"') {
            val end = quotedEnd(s, 0)
            if (end > s.length) unsupported("multi-line quoted scalars")
            val rest = s.substring(end).trimStart(' ')
            if (rest.isNotEmpty() && !rest.startsWith('#')) unsupported("text after a quoted scalar")
            val body = s.substring(1, end - 1)
            return KgString(if (s[0] == '\'') body.replace("''", "'") else unescape(body))
        }
        val first = s[0]
        val second = s.getOrNull(1)
        if (first in "[]{},#&*!|>%@`" || (first in "-?:" && (second == null || second == ' '))) {
            unsupported("'$first' indicators")
        }
        var end = s.length
        for (i in 1 until s.length) {
            if (s[i] == '#' && s[i - 1] == ' ') {
                end = i
                break
            }
        }
        val plain = s.substring(0, end).trimEnd(' ')
        if (plain.endsWith(':') || plain.contains(": ")) unsupported("nested mappings")
        return if (resolve) resolvePlain(plain) else KgString(plain)
    }

    private fun unescape(body: String): String = buildString {
        var i = 0
        while (i < body.length) {
            val c = body[i++]
            if (c != '\\') {
                append(c)
                continue
            }
            val e = body[i++]
            when (e) {
                '0' -> append('\u0000')

                'a' -> append('\u0007')

                'b' -> append('\b')

                't' -> append('\t')

                'n' -> append('\n')

                'v' -> append('\u000b')

                'f' -> append('\u000c')

                'r' -> append('\r')

                'e' -> append('\u001b')

                ' ' -> append(' ')

                '"' -> append('"')

                '/' -> append('/')

                '\\' -> append('\\')

                'N' -> append('\u0085')

                '_' -> append('\u00A0')

                'L' -> append('\u2028')

                'P' -> append('\u2029')

                'x', 'u', 'U' -> {
                    val len = when (e) {
                        'x' -> 2
                        'u' -> 4
                        else -> 8
                    }
                    val hex = body.substring(i, minOf(i + len, body.length))
                    if (hex.length < len || hex.any { hexDigit(it) < 0 }) unsupported("invalid escapes")
                    val code = hex.toLong(16)
                    if (code > 0x10FFFF) unsupported("invalid escapes")
                    if (code > 0xFFFF) {
                        val v = code - 0x10000
                        append((0xD800 + (v shr 10)).toInt().toChar())
                        append((0xDC00 + (v and 0x3FF)).toInt().toChar())
                    } else {
                        append(code.toInt().toChar())
                    }
                    i += len
                }

                else -> unsupported("invalid escapes")
            }
        }
    }

    // --- implicit types of the js-yaml default schema, in resolution order ---

    private val floatPattern =
        Regex(
            "^(?:[-+]?(?:[0-9]+)(?:\\.[0-9]*)?(?:[eE][-+]?[0-9]+)?|\\.[0-9]+(?:[eE][-+]?[0-9]+)?" +
                "|[-+]?\\.(?:inf|Inf|INF)|\\.(?:nan|NaN|NAN))$"
        )
    private val datePattern = Regex("^([0-9][0-9][0-9][0-9])-([0-9][0-9])-([0-9][0-9])$")
    private val timestampPattern = Regex(
        "^([0-9][0-9][0-9][0-9])-([0-9][0-9]?)-([0-9][0-9]?)(?:[Tt]|[ \\t]+)([0-9][0-9]?):([0-9][0-9]):([0-9][0-9])" +
            "(?:\\.([0-9]*))?(?:[ \\t]*(Z|([-+])([0-9][0-9]?)(?::([0-9][0-9]))?))?$"
    )

    private fun resolvePlain(s: String): KgValue {
        when (s) {
            "~", "null", "Null", "NULL" -> return KgNull
            "true", "True", "TRUE" -> return KgBool(true)
            "false", "False", "FALSE" -> return KgBool(false)
        }
        resolveInt(s)?.let { return KgNumber(it) }
        if (floatPattern.matches(s)) {
            val lower = s.lowercase()
            val sign = if (lower[0] == '-') -1.0 else 1.0
            val value = lower.trimStart('+', '-')
            when (value) {
                ".inf" -> return KgNumber(sign * Double.POSITIVE_INFINITY)
                ".nan" -> return KgNumber(Double.NaN)
            }
            val d = value.toDouble()
            if (d.isFinite()) return KgNumber(sign * d)
        }
        resolveTimestamp(s)?.let { return it }
        return KgString(s)
    }

    private fun resolveInt(s: String): Double? {
        var body = s
        var sign = 1.0
        if (body.startsWith('-') || body.startsWith('+')) {
            if (body[0] == '-') sign = -1.0
            body = body.substring(1)
        }
        if (body.isEmpty()) return null
        if (body == "0") return 0.0
        val (radix, digits) = when {
            body.startsWith("0b") -> 2 to body.substring(2)
            body.startsWith("0x") -> 16 to body.substring(2)
            body.startsWith("0o") -> 8 to body.substring(2)
            else -> 10 to body
        }
        if (digits.isEmpty() || digits.any { hexDigit(it) !in 0 until radix }) return null
        val value = if (radix == 10) digits.toDouble() else digits.fold(0.0) { acc, c -> acc * radix + hexDigit(c) }
        return if (value.isFinite()) sign * value else null
    }

    private fun resolveTimestamp(s: String): KgValue? {
        val date = datePattern.find(s)
        if (date != null) {
            val (y, m, d) = date.destructured
            return KgDate(utc(y.toInt(), m.toInt() - 1, d.toInt(), 0, 0, 0, 0))
        }
        val m = timestampPattern.find(s) ?: return null
        val g = m.groupValues
        val fraction = g[7].take(3).padEnd(3, '0').let { if (g[7].isEmpty()) 0 else it.toInt() }
        var millis =
            utc(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt(), fraction)
        if (g[9].isNotEmpty()) {
            val delta = (g[10].toInt() * 60 + (g[11].toIntOrNull() ?: 0)) * 60000.0
            millis -= if (g[9] == "-") -delta else delta
        }
        return KgDate(millis)
    }

    /** JS `Date.UTC` (component overflow allowed; years 0–99 mean 1900–1999). */
    private fun utc(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int, ms: Int): Double {
        val y = (if (year in 0..99) 1900 + year else year) + month.floorDiv(12)
        val mo = month.mod(12) + 1
        val days = daysFromCivil(y, mo, 1) + (day - 1)
        return days * 86_400_000.0 + hour * 3_600_000.0 + minute * 60_000.0 + second * 1000.0 + ms
    }

    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = y.floorDiv(400L)
        val yoe = y - era * 400
        val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }
}

/** Value of a hex digit, or -1. */
private fun hexDigit(c: Char): Int = c.digitToIntOrNull(16) ?: -1
