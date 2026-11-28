package io.github.valtechmobility.knotengruen.core.model

/**
 * A time zone for local wall-clock times (JS `Date` local time, inject crontabs, `datetime_switch`, `date` formats):
 * an id and the zone's UTC offset at any instant.
 *
 * Our own type rather than `kotlinx.datetime.TimeZone`: kotlinx-datetime 0.7 moved `Instant` to
 * `kotlin.time` and changed the zone APIs taking an instant, so the artifacts would not work with both 0.6 and 0.7 on
 * the classpath; Knotengruen does not depend on kotlinx-datetime at all. The rules come from the platform:
 * `java.time.ZoneId` on Android/JVM (minSdk 26), JS `Date` (the process zone) and `Intl.DateTimeFormat` (named zones)
 * on Kotlin/JS.
 *
 * Instances are immutable and thread-safe; two zones are equal if their [id]s are.
 */
public class KnotengruenTimeZone internal constructor(
    /** The zone id as given to [of], e.g. `Europe/Berlin`, `UTC` or `+01:00`; the platform's id for [systemDefault]. */
    public val id: String,
    private val rules: TimeZoneRules,
) {
    /** The offset from UTC in milliseconds (east positive, e.g. 7 200 000 for CEST) at [epochMillis]. */
    public fun offsetMillisAt(epochMillis: Long): Long = rules.offsetMillisAt(epochMillis)

    /**
     * Long English name of the zone at [epochMillis] as JS `Date.prototype.toString()` shows it (e.g. "Central European
     * Summer Time"), or null if the platform has none.
     */
    internal fun longName(epochMillis: Long): String? = rules.longName(epochMillis)

    override fun equals(other: Any?): Boolean = other is KnotengruenTimeZone && other.id == id

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = id

    public companion object {
        /** Coordinated Universal Time (id `UTC`). */
        public val UTC: KnotengruenTimeZone by lazy { of("UTC") }

        /**
         * The zone [id]: an IANA region id (`Europe/Berlin`), `UTC`/`GMT`/`UT`/`Z`, or a fixed offset (`+01:00`,
         * `-0530`, `UTC+1`, `GMT-03:00`; ±18:00 at most) — the ids `java.time.ZoneId.of` accepts. On Node.js `Intl`
         * decides about region ids and may also accept other spellings (e.g. lower case); portable code uses the
         * canonical ids.
         * @throws IllegalArgumentException if the platform knows no zone [id].
         */
        public fun of(id: String): KnotengruenTimeZone =
            platformTimeZone(id) ?: throw IllegalArgumentException("unknown time zone id: \"$id\"")

        /**
         * The process's current time zone (JVM `ZoneId.systemDefault()`, JS `Date`'s local time zone). Looked up on
         * every call, so a host changing the default zone affects later calls.
         */
        public fun systemDefault(): KnotengruenTimeZone = platformSystemTimeZone()
    }
}

/** The platform's rules of one zone. */
internal interface TimeZoneRules {
    fun offsetMillisAt(epochMillis: Long): Long

    fun longName(epochMillis: Long): String?
}

/** The zone [id], or null if the platform does not know it. */
internal expect fun platformTimeZone(id: String): KnotengruenTimeZone?

/** The process's current time zone. */
internal expect fun platformSystemTimeZone(): KnotengruenTimeZone

/** Milliseconds since the epoch from the system clock. */
internal expect fun platformCurrentTimeMillis(): Long

private const val MAX_OFFSET_SECONDS = 18 * 3600
private const val SECONDS_PER_HOUR = 3600
private const val SECONDS_PER_MINUTE = 60
private const val MAX_MINUTE_OR_SECOND = 59
private const val MAX_OFFSET_PARTS = 3
private const val HHMM_LENGTH = 4
private const val HHMMSS_LENGTH = 6

/**
 * The fixed offset in seconds of a `java.time.ZoneId.of`-style offset id — `Z`; `UTC`, `GMT`, `UT` alone or followed
 * by an offset; or a bare offset `±h`, `±hh`, `±hh:mm`, `±hhmm`, `±hh:mm:ss`, `±hhmmss` (at most ±18:00) — or null if
 * [id] is none (e.g. a region id or an invalid offset). Used on Kotlin/JS, where `Intl` knows no offset ids.
 */
internal fun parseFixedOffsetSeconds(id: String): Int? {
    if (id == "Z") return 0
    val prefix = listOf("UTC", "GMT", "UT").firstOrNull { id.startsWith(it) }
    val offset = if (prefix == null) id else id.removePrefix(prefix)
    if (prefix != null && offset.isEmpty()) return 0
    return parseOffset(offset)
}

private fun parseOffset(text: String): Int? {
    if (text.length < 2 || (text[0] != '+' && text[0] != '-')) return null
    val parts = offsetParts(text.substring(1)) ?: return null
    if (parts.any { part -> part.isEmpty() || part.any { it !in '0'..'9' } }) return null
    val (hours, minutes, seconds) = List(MAX_OFFSET_PARTS) { parts.getOrNull(it)?.toInt() ?: 0 }
    val total = hours * SECONDS_PER_HOUR + minutes * SECONDS_PER_MINUTE + seconds
    val valid = minutes <= MAX_MINUTE_OR_SECOND && seconds <= MAX_MINUTE_OR_SECOND && total <= MAX_OFFSET_SECONDS
    return when {
        !valid -> null
        text[0] == '-' -> -total
        else -> total
    }
}

/** `h`, `hh`, `hh:mm`, `hh:mm:ss`, `hhmm`, `hhmmss` split into hours, minutes, seconds; null for other shapes. */
private fun offsetParts(digits: String): List<String>? = when {
    digits.length <= 2 -> listOf(digits)
    ':' in digits -> digits.split(':').takeIf { p -> p.size <= MAX_OFFSET_PARTS && p.all { it.length == 2 } }
    digits.length == HHMM_LENGTH || digits.length == HHMMSS_LENGTH -> digits.chunked(2)
    else -> null
}
