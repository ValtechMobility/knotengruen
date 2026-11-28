// detekt: JS RegExp pattern translator: char codes and the grammar's branch structure;
// numbers and control flow mirror the upstream code
@file:Suppress("ComplexCondition", "CyclomaticComplexMethod", "LongMethod", "MagicNumber", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.model

/** A JS `SyntaxError` raised by [JsRegExp.compile]; [message] is V8's text (without the `SyntaxError: ` prefix). */
public class JsSyntaxError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** The error as JS `String(err)` renders it. */
    override fun toString(): String = "SyntaxError: $message"
}

/**
 * A JavaScript `RegExp` (non-unicode mode, flags `g` and `i`) on top of Kotlin [Regex].
 *
 * The JS pattern is translated into an equivalent pattern that both `java.util.regex` (JVM/Android) and the
 * JS engine in unicode mode (Kotlin/JS always adds the `u` flag) accept with JS semantics: Annex B forms (lone `{`,
 * `]`, identity escapes like `\-` or `\a`, legacy octal escapes, `\c`, `[]`/`[^]`) are rewritten, `.`, `$`, `\s`,
 * `\b` are spelled out, literals are emitted as `\uXXXX`, named groups become numbered groups.
 * Known remaining differences: `\S` inside a character class uses the platform's whitespace set on the JVM, and
 * case-insensitive matching uses Unicode case folding rather than JS's `toUpperCase` mapping for non-ASCII letters.
 */
public class JsRegExp private constructor(
    public val source: String,
    public val flags: String,
    private val regex: Regex,
    private val groupCount: Int,
    private val groupNames: Map<String, Int>,
) {
    public val global: Boolean get() = 'g' in flags

    /** `RegExp.prototype.test` / `String.prototype.match` truthiness. */
    public fun test(input: String): Boolean = regex.containsMatchIn(input)

    /**
     * `input.replace(this, replacement)` with JS replacement patterns (`$$`, `$&`, `` $` ``, `$'`, `$n`, `$<name>`).
     */
    public fun replace(input: String, replacement: String): String {
        val matches = if (global) regex.findAll(input).toList() else listOfNotNull(regex.find(input))
        if (matches.isEmpty()) return input
        val out = StringBuilder()
        var last = 0
        for (m in matches) {
            out.append(input, last, m.range.first)
            substitute(out, input, m, replacement)
            last = m.range.last + 1
        }
        out.append(input, last, input.length)
        return out.toString()
    }

    private fun group(m: MatchResult, n: Int): String = m.groups[n]?.value ?: ""

    private fun substitute(out: StringBuilder, input: String, m: MatchResult, replacement: String) {
        var i = 0
        while (i < replacement.length) {
            val c = replacement[i]
            if (c != '$' || i + 1 >= replacement.length) {
                out.append(c)
                i++
                continue
            }
            val next = replacement[i + 1]
            when {
                next == '$' -> {
                    out.append('$')
                    i += 2
                }

                next == '&' -> {
                    out.append(m.value)
                    i += 2
                }

                next == '`' -> {
                    out.append(input, 0, m.range.first)
                    i += 2
                }

                next == '\'' -> {
                    out.append(input, m.range.last + 1, input.length)
                    i += 2
                }

                next in '0'..'9' -> {
                    val one = next - '0'
                    val two = replacement.getOrNull(i + 2)?.takeIf { it in '0'..'9' }?.let { one * 10 + (it - '0') }
                    when {
                        two != null && two in 1..groupCount -> {
                            out.append(group(m, two))
                            i += 3
                        }

                        one in 1..groupCount -> {
                            out.append(group(m, one))
                            i += 2
                        }

                        else -> {
                            out.append('$')
                            i++
                        }
                    }
                }

                next == '<' && groupNames.isNotEmpty() -> {
                    val end = replacement.indexOf('>', i + 2)
                    if (end < 0) {
                        out.append('$')
                        i++
                    } else {
                        groupNames[replacement.substring(i + 2, end)]?.let { out.append(group(m, it)) }
                        i = end + 1
                    }
                }

                else -> {
                    out.append('$')
                    i++
                }
            }
        }
    }

    /** JS `String(re)`: like V8, an empty pattern is `(?:)` and unescaped `/` and line terminators are escaped. */
    override fun toString(): String = "/${escapedSource()}/$flags"

    private fun escapedSource(): String {
        if (source.isEmpty()) return "(?:)"
        val out = StringBuilder()
        var inClass = false
        var i = 0
        while (i < source.length) {
            val c = source[i]
            when {
                c == '\\' && i + 1 < source.length -> {
                    out.append(c).append(source[i + 1])
                    i++
                }

                c == '/' && !inClass -> out.append("\\/")

                c == '\n' -> out.append("\\n")

                c == '\r' -> out.append("\\r")

                c == '\u2028' -> out.append("\\u2028")

                c == '\u2029' -> out.append("\\u2029")

                else -> {
                    if (c == '[') {
                        inClass = true
                    } else if (c == ']') {
                        inClass = false
                    }
                    out.append(c)
                }
            }
            i++
        }
        return out.toString()
    }

    public companion object {
        /** `new RegExp(source, flags)`; throws [JsSyntaxError] like V8 for invalid patterns or flags. */
        public fun compile(source: String, flags: String = ""): JsRegExp {
            if (flags.any { it != 'g' && it != 'i' } || flags.toSet().size != flags.length) {
                throw JsSyntaxError("Invalid flags supplied to RegExp constructor '$flags'")
            }
            val translated = JsPatternTranslator(source, flags).translate()
            val options = if ('i' in flags) setOf(RegexOption.IGNORE_CASE) else emptySet()
            val regex = try {
                Regex(translated.pattern, options)
            } catch (e: Exception) {
                throw JsSyntaxError(
                    "Invalid regular expression: /$source/$flags: ${e.message?.lineSequence()?.firstOrNull()}",
                    e
                )
            }
            return JsRegExp(source, flags, regex, translated.groupCount, translated.groupNames)
        }

        /** Escapes [text] like the change node does (`/[-[\]{}()*+?.,\\^$|#\s]/g` → `\$&`). */
        public fun escapeLiteral(text: String): String = buildString {
            text.forEach { c ->
                if (c in "-[]{}()*+?.,\\^$|#" || isJsWhitespace(c)) append('\\')
                append(c)
            }
        }

        internal const val SPACE_CHARS =
            "\\u0009\\u000A\\u000B\\u000C\\u000D\\u0020\\u00A0\\u1680\\u2000-\\u200A" +
                "\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

        internal fun isJsWhitespace(c: Char): Boolean =
            c in "\t\n\u000B\u000C\r \u00A0\u1680\u2028\u2029\u202F\u205F\u3000\uFEFF" ||
                c in '\u2000'..'\u200A'
    }
}

private class TranslatedPattern(val pattern: String, val groupCount: Int, val groupNames: Map<String, Int>)

/** Translates a JS (non-unicode, Annex B) pattern, see [JsRegExp]. */
private class JsPatternTranslator(private val src: String, private val flags: String) {
    private val out = StringBuilder()
    private var i = 0
    private val groupNames = mutableMapOf<String, Int>()
    private var groupCount = 0
    private var hasNamedGroups = false

    private fun fail(reason: String): Nothing = throw JsSyntaxError("Invalid regular expression: /$src/$flags: $reason")

    fun translate(): TranslatedPattern {
        prescan()
        val closers = ArrayDeque<String>()
        var quantifiable = false
        var captureIndex = 0
        while (i < src.length) {
            val c = src[i]
            when (c) {
                '\\' -> quantifiable = escape()

                '(' -> {
                    when {
                        src.startsWith("(?:", i) -> {
                            out.append("(?:")
                            i += 3
                            closers.addLast(")")
                        }

                        src.startsWith("(?=", i) || src.startsWith("(?!", i) -> {
                            out.append("(?:").append(src, i, i + 3)
                            i += 3
                            closers.addLast("))")
                        }

                        src.startsWith("(?<=", i) || src.startsWith("(?<!", i) -> {
                            out.append("(?:").append(src, i, i + 4)
                            i += 4
                            closers.addLast("))")
                        }

                        src.startsWith("(?<", i) -> {
                            val end = src.indexOf('>', i + 3)
                            val name = if (end < 0) "" else src.substring(i + 3, end)
                            if (!isGroupName(name)) fail("Invalid capture group name")
                            captureIndex++
                            out.append('(')
                            i = end + 1
                            closers.addLast(")")
                        }

                        src.startsWith("(?", i) -> fail("Invalid group")

                        else -> {
                            captureIndex++
                            out.append('(')
                            i++
                            closers.addLast(")")
                        }
                    }
                    quantifiable = false
                    continue
                }

                ')' -> {
                    if (closers.isEmpty()) fail("Unmatched ')'")
                    out.append(closers.removeLast())
                    i++
                    quantifiable = true
                }

                '[' -> {
                    characterClass()
                    quantifiable = true
                }

                '*', '+', '?' -> {
                    if (!quantifiable) fail("Nothing to repeat")
                    out.append(c)
                    i++
                    lazy()
                    quantifiable = false
                }

                '{' -> {
                    val q = QUANTIFIER.matchAt(src, i)
                    if (q == null) {
                        literal(c)
                        i++
                        quantifiable = true
                    } else {
                        if (!quantifiable) fail("Nothing to repeat")
                        val min = q.groupValues[1].toDouble()
                        val max = q.groupValues[3].takeIf { it.isNotEmpty() }?.toDouble()
                        if (max != null && max < min) fail("numbers out of order in {} quantifier")
                        out.append(q.value)
                        i += q.value.length
                        lazy()
                        quantifiable = false
                    }
                }

                '|' -> {
                    out.append('|')
                    i++
                    quantifiable = false
                }

                '^' -> {
                    out.append('^')
                    i++
                    quantifiable = false
                }

                '$' -> {
                    out.append("(?![\\s\\S])")
                    i++
                    quantifiable = false
                }

                '.' -> {
                    out.append("[^\\n\\r\\u2028\\u2029]")
                    i++
                    quantifiable = true
                }

                else -> {
                    literal(c)
                    i++
                    quantifiable = true
                }
            }
        }
        if (closers.isNotEmpty()) fail("Unterminated group")
        return TranslatedPattern(out.toString(), groupCount, groupNames)
    }

    /** Counts capture groups and collects group names (JS allows forward references). */
    private fun prescan() {
        var p = 0
        var inClass = false
        while (p < src.length) {
            val c = src[p]
            when {
                c == '\\' -> p++

                inClass -> if (c == ']') inClass = false

                c == '[' -> inClass = true

                c == '(' -> when {
                    !src.startsWith("(?", p) -> groupCount++

                    src.startsWith("(?<", p) && !src.startsWith("(?<=", p) && !src.startsWith("(?<!", p) -> {
                        groupCount++
                        hasNamedGroups = true
                        val end = src.indexOf('>', p + 3)
                        if (end > 0) {
                            val name = src.substring(p + 3, end)
                            if (isGroupName(name) && groupNames.put(name, groupCount) != null) {
                                fail("Duplicate capture group name")
                            }
                        }
                    }
                }
            }
            p++
        }
    }

    private fun isGroupName(name: String) = name.isNotEmpty() &&
        (name[0].isLetter() || name[0] == '_' || name[0] == '$') &&
        name.all { it.isLetterOrDigit() || it == '_' || it == '$' }

    private fun lazy() {
        if (i < src.length && src[i] == '?') {
            out.append('?')
            i++
        }
    }

    private fun literal(c: Char) {
        out.append(if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9') c.toString() else hex(c))
    }

    /** An escape outside a class; returns whether the result can be quantified. */
    private fun escape(): Boolean {
        if (i + 1 >= src.length) fail("\\ at end of pattern")
        val e = src[i + 1]
        i += 2
        when (e) {
            'd', 'D', 'w', 'W' -> out.append('\\').append(e)

            's' -> out.append("[").append(JsRegExp.SPACE_CHARS).append("]")

            'S' -> out.append("[^").append(JsRegExp.SPACE_CHARS).append("]")

            'b' -> {
                out.append("(?:(?<=\\w)(?!\\w)|(?<!\\w)(?=\\w))")
                return false
            }

            'B' -> {
                out.append("(?:(?<=\\w)(?=\\w)|(?<!\\w)(?!\\w))")
                return false
            }

            'k' -> if (hasNamedGroups) {
                val end = if (i < src.length && src[i] == '<') src.indexOf('>', i) else -1
                val index = if (end < 0) {
                    null
                } else {
                    groupNames[src.substring(i + 1, end)]
                        ?: fail("Invalid named capture referenced")
                }
                out.append("(?:\\").append(index).append(')')
                i = end + 1
            } else {
                literal('k')
            }

            in '1'..'9' -> {
                var end = i
                while (end < src.length && src[end] in '0'..'9') end++
                val n = src.substring(i - 1, end).toDouble()
                if (n <= groupCount) {
                    out.append("(?:\\").append(n.toInt()).append(')')
                    i = end
                } else if (e >= '8') {
                    literal(e)
                } else {
                    i--
                    literal(octal().toChar())
                }
            }

            else -> {
                i -= 1
                literal(characterEscape(inClass = false) ?: '\\')
            }
        }
        return true
    }

    /**
     * Character escapes shared by class and non-class context; [i] points at the char after `\`.
     * Returns null for a `\c` that is not a control escape (the backslash is then literal and `c` is reread).
     */
    private fun characterEscape(inClass: Boolean): Char? {
        val e = src[i]
        i++
        return when (e) {
            'f' -> '\u000C'

            'n' -> '\n'

            'r' -> '\r'

            't' -> '\t'

            'v' -> '\u000B'

            'c' -> {
                val n = src.getOrNull(i)
                if (n != null && (n in 'a'..'z' || n in 'A'..'Z' || (inClass && (n in '0'..'9' || n == '_')))) {
                    i++
                    (n.code % 32).toChar()
                } else {
                    i--
                    null
                }
            }

            '0' -> if (src.getOrNull(i)?.let { it in '0'..'9' } == true) {
                i--
                octal().toChar()
            } else {
                '\u0000'
            }

            in '1'..'7' -> {
                i--
                octal().toChar()
            }

            'x' -> hexEscape(2) ?: 'x'

            'u' -> hexEscape(4) ?: 'u'

            else -> e
        }
    }

    /** Legacy octal escape (Annex B) starting at [i]: up to three octal digits with a value ≤ 0o377. */
    private fun octal(): Int {
        var value = src[i] - '0'
        i++
        if (i < src.length && src[i] in '0'..'7') {
            value = value * 8 + (src[i] - '0')
            i++
            if (value < 32 && i < src.length && src[i] in '0'..'7') {
                value = value * 8 + (src[i] - '0')
                i++
            }
        }
        return value
    }

    private fun hexEscape(digits: Int): Char? {
        if (i + digits > src.length) return null
        val text = src.substring(i, i + digits)
        if (!text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        i += digits
        return text.toInt(16).toChar()
    }

    private sealed class ClassAtom {
        class Single(val c: Char) : ClassAtom()
        class Set(val text: String) : ClassAtom()
    }

    private fun characterClass() {
        i++
        val negate = i < src.length && src[i] == '^'
        if (negate) i++
        if (i < src.length && src[i] == ']') {
            i++
            out.append(if (negate) "[\\s\\S]" else "(?!)")
            return
        }
        val body = StringBuilder()
        while (true) {
            if (i >= src.length) fail("Unterminated character class")
            if (src[i] == ']') {
                i++
                break
            }
            val first = classAtom()
            if (i + 1 < src.length && src[i] == '-' && src[i + 1] != ']') {
                i++
                val second = classAtom()
                if (first is ClassAtom.Single && second is ClassAtom.Single) {
                    if (first.c > second.c) fail("Range out of order in character class")
                    body.append(classChar(first.c)).append('-').append(classChar(second.c))
                } else {
                    body.append(atomText(first)).append(hex('-')).append(atomText(second))
                }
            } else {
                body.append(atomText(first))
            }
        }
        out.append('[').append(if (negate) "^" else "").append(body).append(']')
    }

    private fun atomText(atom: ClassAtom) = when (atom) {
        is ClassAtom.Single -> classChar(atom.c)
        is ClassAtom.Set -> atom.text
    }

    private fun classAtom(): ClassAtom {
        val c = src[i]
        if (c != '\\') {
            i++
            return ClassAtom.Single(c)
        }
        if (i + 1 >= src.length) fail("\\ at end of pattern")
        i++
        return when (val e = src[i]) {
            'd', 'D', 'w', 'W', 'S' -> {
                i++
                ClassAtom.Set("\\$e")
            }

            's' -> {
                i++
                ClassAtom.Set(JsRegExp.SPACE_CHARS)
            }

            'b' -> {
                i++
                ClassAtom.Single('\b')
            }

            '8', '9' -> {
                i++
                ClassAtom.Single(e)
            }

            else -> ClassAtom.Single(characterEscape(inClass = true) ?: '\\')
        }
    }

    private fun classChar(c: Char) = if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9') c.toString() else hex(c)

    private fun hex(c: Char) = "\\u" + c.code.toString(16).uppercase().padStart(4, '0')

    private companion object {
        val QUANTIFIER = Regex("""\{(\d+)(,(\d*))?\}""")
    }
}
