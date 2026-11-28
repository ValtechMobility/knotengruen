// detekt: calendar limits (months, hours, minutes, …) are the clearest as literals
@file:Suppress("MagicNumber")

package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.JsDateFields

/**
 * A partial local date-time of a `datetime_switch` bound (R-EXTRA-8); null parts were not given.
 * A value with a [year] is fully determined (nothing comes from "now").
 */
internal data class PartialDateTime(
    val year: Int?,
    val month: Int?,
    val day: Int?,
    val hour: Int?,
    val minute: Int?,
    val second: Int?,
) {
    val parts: List<Int?> get() = listOf(year, month, day, hour, minute, second)
    val hasYear: Boolean get() = year != null
}

/** Parsing and matching of `datetime_switch` "between" bounds (R-EXTRA-8..11). Pure; local times only. */
internal object DateTimeRange {
    // [date][T time] | [T]time: date [YYYY]-[MM]-[DD], time [HH]:[mm][:[ss]]; a time after a date needs the T
    // (lookahead); ASCII digits only ([0-9], not \d)
    private val GRAMMAR = Regex(
        "^(?:([0-9]{4})?-([0-9]{2})?-([0-9]{2})?(?=T|$))?(?:T?([0-9]{2})?:([0-9]{2})?(?::([0-9]{2})?)?)?$"
    )

    // inclusive limits of year, month, day, hour, minute, second
    private val MIN = listOf(0, 1, 1, 0, 0, 0)
    private val MAX = listOf(9999, 12, 31, 23, 59, 59)

    /**
     * Parses a bound: null for the empty string (open bound), otherwise the given parts.
     * @throws IllegalArgumentException for a value outside the grammar or with a part out of range
     */
    fun parse(value: String): PartialDateTime? {
        if (value.isEmpty()) return null
        val groups = GRAMMAR.matchEntire(value)?.groupValues ?: invalid(value)
        val parts = (1..6).map { i -> groups[i].takeIf { it.isNotEmpty() }?.toInt() }
        if (parts.all { it == null }) invalid(value)
        parts.forEachIndexed { i, part -> if (part != null && part !in MIN[i]..MAX[i]) invalid(value) }
        return PartialDateTime(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5])
    }

    private fun invalid(value: String): Nothing = throw IllegalArgumentException("invalid date/time \"$value\"")

    /**
     * Whether [now] lies between [start] (inclusive) and the last second of [end]; null bounds are open.
     * Without a year in either bound a start after the end wraps (R-EXTRA-10); with a year it never matches.
     */
    fun matches(now: JsDateFields, start: PartialDateTime?, end: PartialDateTime?): Boolean {
        // second precision: now >= start is unaffected (start has no fraction) and
        // now < end + 1 s  <=>  now truncated to seconds <= end
        val current = key(partsOf(now))
        val from = start?.let { key(resolve(it, now, isEnd = false)) }
        val to = end?.let { key(resolve(it, now, isEnd = true)) }
        return when {
            from == null -> to == null || current <= to
            to == null -> current >= from
            from <= to -> current in from..to
            start?.hasYear == true || end?.hasYear == true -> false
            else -> current >= from || current <= to
        }
    }

    /** True if both bounds have a year and the start lies after the end (such a rule never matches). */
    fun startAfterEnd(start: PartialDateTime?, end: PartialDateTime?): Boolean {
        if (start == null || end == null || !start.hasYear || !end.hasYear) return false
        // values with a year take nothing from "now"
        val any = JsDateFields(2000, 1, 1, 0, 0, 0, 0, 6)
        return key(resolve(start, any, isEnd = false)) > key(resolve(end, any, isEnd = true))
    }

    private fun partsOf(t: JsDateFields): List<Int> = listOf(t.year, t.month, t.day, t.hour, t.minute, t.second)

    /**
     * R-EXTRA-9: parts before the first given one come from [now]; the other missing parts take the lowest
     * (start) or highest (end) value; the day is clamped to the length of the resolved month.
     */
    private fun resolve(value: PartialDateTime, now: JsDateFields, isEnd: Boolean): List<Int> {
        val nowParts = partsOf(now)
        val given = value.parts
        val first = given.indexOfFirst { it != null }
        val resolved = MutableList(given.size) { i ->
            given[i] ?: when {
                i < first -> nowParts[i]
                isEnd -> MAX[i]
                else -> MIN[i]
            }
        }
        resolved[2] = minOf(resolved[2], monthLength(resolved[0], resolved[1]))
        return resolved
    }

    private fun monthLength(year: Int, month: Int): Int = when (month) {
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    /** Order-preserving number of a date-time with second precision (each part after the year is below 100). */
    private fun key(parts: List<Int>): Long = parts.fold(0L) { acc, part -> acc * 100 + part }
}
