// detekt: port of Node-RED util.normalisePropertyExpression (character scanner);
// control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.model

/*
 * Port of Node-RED util.js normalisePropertyExpression (5.0.8), kept structurally close to the original so
 * that error messages and positions match exactly.
 */

private fun invalid(message: String) = InvalidExpressionException(message)

private fun isAsciiDigit(c: Char) = c in '0'..'9'

private fun isDigits(v: String) = v.isNotEmpty() && v.all(::isAsciiDigit)

private fun isIdentifierStart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || isAsciiDigit(c) || c == '$' || c == '_'

/** `/^\d+$/.test(v) ? parseInt(v) : v` */
private fun numberOrString(v: String): KgValue = if (isDigits(v)) KgNumber(v.toDouble()) else KgString(v)

/**
 * Parses [str] into JS-shaped parts: [KgString] keys, [KgNumber] indices, and for `[msg.x]` cross references
 * either the referenced value (when [msg] is truthy) or a nested [KgArray] of parts.
 */
internal fun parsePropertyExpression(str: String, msg: KgValue?): List<KgValue> {
    val length = str.length
    if (length == 0) throw invalid("Invalid property expression: zero-length")
    val parts = mutableListOf<KgValue>()
    var start = 0
    var inString = false
    var inBox = false
    var quoteChar = ' '
    var i = 0
    while (i < length) {
        val c = str[i]
        if (!inString) {
            when (c) {
                '\'', '"' -> {
                    if (i != start) throw invalid("Invalid property expression: unexpected $c at position $i")
                    inString = true
                    quoteChar = c
                    start = i + 1
                }

                '.' -> {
                    if (i == 0) throw invalid("Invalid property expression: unexpected . at position 0")
                    if (start != i) parts.add(numberOrString(str.substring(start, i)))
                    if (i == length - 1) throw invalid("Invalid property expression: unterminated expression")
                    if (!isIdentifierStart(str[i + 1])) {
                        throw invalid("Invalid property expression: unexpected ${str[i + 1]} at position ${i + 1}")
                    }
                    start = i + 1
                }

                '[' -> {
                    if (i == 0) throw invalid("Invalid property expression: unexpected $c at position $i")
                    if (start != i) parts.add(KgString(str.substring(start, i)))
                    if (i == length - 1) throw invalid("Invalid property expression: unterminated expression")
                    if (str.startsWith("msg.", i + 1) || str.startsWith("msg[", i + 1)) {
                        val end = parseCrossReference(str, i, msg, parts)
                        inBox = false
                        start = end + 1
                        i = end + 1
                        continue
                    } else if (str[i + 1] != '"' && str[i + 1] != '\'' && !isAsciiDigit(str[i + 1])) {
                        throw invalid("Invalid property expression: unexpected ${str[i + 1]} at position ${i + 1}")
                    }
                    start = i + 1
                    inBox = true
                }

                ']' -> {
                    if (!inBox) throw invalid("Invalid property expression: unexpected $c at position $i")
                    if (start != i) {
                        val v = str.substring(start, i)
                        if (!isDigits(v)) {
                            throw invalid("Invalid property expression: unexpected array expression at position $start")
                        }
                        parts.add(KgNumber(v.toDouble()))
                    }
                    start = i + 1
                    inBox = false
                }

                ' ' -> throw invalid("Invalid property expression: unexpected ' ' at position $i")
            }
        } else if (c == quoteChar) {
            if (i - start == 0) throw invalid("Invalid property expression: zero-length string at position $start")
            parts.add(KgString(str.substring(start, i)))
            val next = str.getOrNull(i + 1)
            if (inBox && next != ']') {
                throw invalid("Invalid property expression: unexpected array expression at position $start")
            } else if (!inBox && i + 1 != length && next != '[' && next != '.') {
                throw invalid("Invalid property expression: unexpected $next expression at position ${i + 1}")
            }
            start = i + 1
            inString = false
        }
        i++
    }
    if (inBox || inString) throw invalid("Invalid property expression: unterminated expression")
    if (start < length) parts.add(KgString(str.substring(start)))
    return parts
}

/** Scans the `[msg.x]` reference opening at [open]; adds its part and returns the index of the closing `]`. */
private fun parseCrossReference(str: String, open: Int, msg: KgValue?, parts: MutableList<KgValue>): Int {
    var depth = 1
    var inLocalString = false
    var localStringQuote = ' '
    for (j in open + 1 until str.length) {
        val ch = str[j]
        if (ch == '"' || ch == '\'') {
            if (inLocalString) {
                if (ch == localStringQuote) inLocalString = false
            } else {
                inLocalString = true
                localStringQuote = ch
            }
        }
        // Like Node-RED, brackets are counted even inside quoted strings.
        if (ch == '[') {
            depth++
        } else if (ch == ']') {
            depth--
        }
        if (depth == 0) {
            val inner = str.substring(open + 1, j)
            try {
                if (msg != null && msg.isTruthy()) {
                    val crossRefProp = KgUtil.getMessageProperty(msg, inner)
                    if (crossRefProp == KgUndefined) {
                        throw invalid("Invalid expression: undefined reference at position ${open + 1} : $inner")
                    }
                    parts.add(crossRefProp)
                } else {
                    parts.add(KgArray(parsePropertyExpression(inner, msg).toMutableList()))
                }
            } catch (_: Exception) {
                throw invalid("Invalid expression started at position ${open + 1}")
            }
            return j
        }
    }
    throw invalid("Invalid property expression: unmatched '[' at position $open")
}

/** The `toString=true` form: `first["key"][0]['with"quote']`. */
internal fun propertyPartsToString(parts: List<KgValue>): String {
    val result = StringBuilder(parts[0].toJsString())
    for (p in parts.drop(1)) {
        val text = if (p is KgString) {
            if ('"' in p.value) "'${p.value}'" else "\"${p.value}\""
        } else {
            p.toJsString()
        }
        result.append('[').append(text).append(']')
    }
    return result.toString()
}

/** Maps a JS-shaped part to a [PathPart]: non-negative integer numbers are indices, all else a property key. */
internal fun KgValue.toPathPart(): PathPart {
    if (this is KgNumber && value >= 0 && value <= Int.MAX_VALUE && value == kotlin.math.floor(value)) {
        return PathPart.Index(value.toInt())
    }
    return PathPart.Key(toPropertyKey())
}
