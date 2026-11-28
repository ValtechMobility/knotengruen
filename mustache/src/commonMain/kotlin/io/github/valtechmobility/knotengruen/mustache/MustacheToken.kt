package io.github.valtechmobility.knotengruen.mustache

/**
 * A parsed mustache.js token (`[type, value, start, end, ...]` in mustache.js 4.2.0).
 *
 * [start]/[end] are the UTF-16 offsets of the tag (or text run) in the template. Sections and inverted
 * sections carry their nested [children] and [sectionEnd] (offset of the closing tag); partials carry
 * [indentation], [tagIndex] and [lineHasNonSpace] for standalone indentation.
 */
public class MustacheToken internal constructor(
    public val kind: Kind,
    value: String,
    public val start: Int,
    end: Int,
    public val indentation: String = "",
    public val tagIndex: Int = 0,
    public val lineHasNonSpace: Boolean = false,
) {
    public enum class Kind(public val symbol: String) {
        TEXT("text"),
        NAME("name"),
        UNESCAPED("&"),
        SECTION("#"),
        INVERTED("^"),
        SECTION_END("/"),
        PARTIAL(">"),
        COMMENT("!"),
        SET_DELIMITERS("="),
    }

    public var value: String = value
        internal set
    public var end: Int = end
        internal set
    public var children: List<MustacheToken> = emptyList()
        internal set
    public var sectionEnd: Int = -1
        internal set

    override fun toString(): String = "[${kind.symbol}, $value, $start, $end]"
}
