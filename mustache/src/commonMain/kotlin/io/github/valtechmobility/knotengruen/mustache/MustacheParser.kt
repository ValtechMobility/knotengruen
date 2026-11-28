package io.github.valtechmobility.knotengruen.mustache

/*
 * Port of `parseTemplate`, `squashTokens`, `nestTokens` and `Scanner` from mustache.js 4.2.0
 * (MIT, Copyright (c) 2009 Chris Wanstrath (Ruby), Copyright (c) 2010-2014 Jan Lehnardt (JavaScript),
 * Copyright (c) 2010-2015 The mustache.js community), written from its source in Kotlin.
 *
 * The scanner's regular expressions only ever match a literal tag optionally surrounded by JS
 * whitespace (`\s`), so they are implemented with plain string searches here.
 */

internal val DEFAULT_TAGS = listOf("{{", "}}")

/** JS `\s`. */
internal fun isJsWhitespace(c: Char): Boolean = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', ' ', '\u00A0', '\u1680', '\u2028', '\u2029', '\u202F', '\u205F',
    '\u3000', '\uFEFF',
    -> true

    else -> c in '\u2000'..'\u200A'
}

private class Scanner(val string: String) {
    var pos = 0

    fun eos() = pos >= string.length

    private fun skipWhitespace(from: Int): Int {
        var i = from
        while (i < string.length && isJsWhitespace(string[i])) i++
        return i
    }

    /** `scan(/\s*` + literal + `/)`: matches only at [pos]; returns the match or "". */
    fun scanWsLiteral(literal: String): String {
        val i = skipWhitespace(pos)
        if (!string.startsWith(literal, i)) return ""
        return advanceTo(i + literal.length)
    }

    /** `scan(/` + literal + `\s*` + `/)`. */
    fun scanLiteralWs(literal: String): String {
        if (!string.startsWith(literal, pos)) return ""
        return advanceTo(skipWhitespace(pos + literal.length))
    }

    /** `scan(/\s*` + `/)`. */
    fun scanWhitespace(): String = advanceTo(skipWhitespace(pos))

    /** `scan(/#|\^|\/|>|\{|&|=|!/)`. */
    fun scanTagType(): String {
        if (eos() || string[pos] !in "#^/>{&=!") return ""
        return advanceTo(pos + 1)
    }

    /** `scanUntil(/` + literal + `/)`. */
    fun scanUntilLiteral(literal: String): String {
        val index = string.indexOf(literal, pos)
        return advanceTo(if (index < 0) string.length else index)
    }

    /** `scanUntil(/\s*` + literal + `/)`: stops before the whitespace run preceding the next [literal]. */
    fun scanUntilWsLiteral(literal: String): String {
        val index = string.indexOf(literal, pos)
        if (index < 0) return advanceTo(string.length)
        var start = index
        while (start > pos && isJsWhitespace(string[start - 1])) start--
        return advanceTo(start)
    }

    private fun advanceTo(newPos: Int): String = string.substring(pos, newPos).also { pos = newPos }
}

/** JS `string.split(/\s+/, 2)`. */
private fun splitTags(value: String): List<String> {
    val parts = mutableListOf<String>()
    var i = 0
    var partStart = 0
    while (i < value.length && parts.size < 2) {
        if (isJsWhitespace(value[i])) {
            var j = i
            while (j < value.length && isJsWhitespace(value[j])) j++
            parts += value.substring(partStart, i)
            partStart = j
            i = j
        } else {
            i++
        }
    }
    if (parts.size < 2) parts += value.substring(partStart)
    return parts
}

private class Tags(val open: String, val close: String) {
    val closeCurly = "}$close"
}

private fun compileTags(tags: List<String>): Tags {
    if (tags.size != 2) throw MustacheException("Invalid tags: " + tags.joinToString(","))
    return Tags(tags[0], tags[1])
}

private fun kindOf(type: String): MustacheToken.Kind = when (type) {
    "#" -> MustacheToken.Kind.SECTION
    "^" -> MustacheToken.Kind.INVERTED
    "/" -> MustacheToken.Kind.SECTION_END
    ">" -> MustacheToken.Kind.PARTIAL
    "&" -> MustacheToken.Kind.UNESCAPED
    "=" -> MustacheToken.Kind.SET_DELIMITERS
    "!" -> MustacheToken.Kind.COMMENT
    else -> MustacheToken.Kind.NAME
}

@Suppress("CyclomaticComplexMethod", "LongMethod")
internal fun parseTemplate(template: String, initialTags: List<String> = DEFAULT_TAGS): List<MustacheToken> {
    if (template.isEmpty()) return emptyList()
    var lineHasNonSpace = false
    val sections = ArrayList<MustacheToken>()
    val tokens = ArrayList<MustacheToken?>()
    var spaces = ArrayList<Int>()
    var hasTag = false
    var nonSpace = false
    val indentation = StringBuilder()
    var tagIndex = 0

    fun stripSpace() {
        if (hasTag && !nonSpace) {
            while (spaces.isNotEmpty()) tokens[spaces.removeAt(spaces.lastIndex)] = null
        } else {
            spaces = ArrayList()
        }
        hasTag = false
        nonSpace = false
    }

    var tags = compileTags(initialTags)
    val scanner = Scanner(template)

    while (!scanner.eos()) {
        var start = scanner.pos
        val text = scanner.scanUntilLiteral(tags.open)
        for (chr in text) {
            if (isJsWhitespace(chr)) {
                spaces.add(tokens.size)
                indentation.append(chr)
            } else {
                nonSpace = true
                lineHasNonSpace = true
                indentation.append(' ')
            }
            tokens.add(MustacheToken(MustacheToken.Kind.TEXT, chr.toString(), start, start + 1))
            start += 1
            if (chr == '\n') {
                stripSpace()
                indentation.clear()
                tagIndex = 0
                lineHasNonSpace = false
            }
        }

        if (scanner.scanLiteralWs(tags.open).isEmpty()) break
        hasTag = true

        var type = scanner.scanTagType().ifEmpty { "name" }
        scanner.scanWhitespace()

        val value: String
        when (type) {
            "=" -> {
                value = scanner.scanUntilWsLiteral("=")
                scanner.scanWsLiteral("=")
                scanner.scanUntilWsLiteral(tags.close)
            }

            "{" -> {
                value = scanner.scanUntilWsLiteral(tags.closeCurly)
                scanner.scanWsLiteral("}")
                scanner.scanUntilWsLiteral(tags.close)
                type = "&"
            }

            else -> value = scanner.scanUntilWsLiteral(tags.close)
        }

        if (scanner.scanWsLiteral(tags.close).isEmpty()) throw MustacheException("Unclosed tag at ${scanner.pos}")

        val kind = kindOf(type)
        val token = if (kind == MustacheToken.Kind.PARTIAL) {
            MustacheToken(kind, value, start, scanner.pos, indentation.toString(), tagIndex, lineHasNonSpace)
        } else {
            MustacheToken(kind, value, start, scanner.pos)
        }
        tagIndex++
        tokens.add(token)

        when (kind) {
            MustacheToken.Kind.SECTION, MustacheToken.Kind.INVERTED -> sections.add(token)

            MustacheToken.Kind.SECTION_END -> {
                val openSection = sections.removeLastOrNull()
                    ?: throw MustacheException("Unopened section \"$value\" at $start")
                if (openSection.value != value) {
                    throw MustacheException("Unclosed section \"${openSection.value}\" at $start")
                }
            }

            MustacheToken.Kind.NAME, MustacheToken.Kind.UNESCAPED -> nonSpace = true

            MustacheToken.Kind.SET_DELIMITERS -> tags = compileTags(splitTags(value))

            else -> Unit
        }
    }

    stripSpace()

    sections.removeLastOrNull()?.let { throw MustacheException("Unclosed section \"${it.value}\" at ${scanner.pos}") }

    return nestTokens(squashTokens(tokens))
}

private fun squashTokens(tokens: List<MustacheToken?>): List<MustacheToken> {
    val squashed = ArrayList<MustacheToken>()
    var last: MustacheToken? = null
    for (token in tokens) {
        if (token == null) continue
        if (token.kind == MustacheToken.Kind.TEXT && last?.kind == MustacheToken.Kind.TEXT) {
            last.value += token.value
            last.end = token.end
        } else {
            squashed.add(token)
            last = token
        }
    }
    return squashed
}

private fun nestTokens(tokens: List<MustacheToken>): List<MustacheToken> {
    val nested = ArrayList<MustacheToken>()
    var collector = nested
    val sections = ArrayList<Pair<MustacheToken, ArrayList<MustacheToken>>>()
    for (token in tokens) {
        when (token.kind) {
            MustacheToken.Kind.SECTION, MustacheToken.Kind.INVERTED -> {
                collector.add(token)
                val children = ArrayList<MustacheToken>()
                token.children = children
                sections.add(token to children)
                collector = children
            }

            MustacheToken.Kind.SECTION_END -> {
                val (section, _) = sections.removeAt(sections.lastIndex)
                section.sectionEnd = token.start
                collector = sections.lastOrNull()?.second ?: nested
            }

            else -> collector.add(token)
        }
    }
    return nested
}
