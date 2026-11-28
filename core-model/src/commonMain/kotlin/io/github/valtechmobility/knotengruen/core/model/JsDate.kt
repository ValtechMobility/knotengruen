package io.github.valtechmobility.knotengruen.core.model

import kotlin.math.abs
import kotlin.math.floor

/*
 * JS `Date` local-time semantics on top of [KnotengruenTimeZone] (no kotlinx-datetime, D61). Only the zone's
 * offset at an instant is used for time zone rules: it is exact on every platform, including the process zone on
 * Node.js (JS `Date.getTimezoneOffset`).
 */

private const val DAY_MS = 86_400_000.0
private const val MS_PER_MINUTE = 60_000
private const val MINUTES_PER_HOUR = 60
private const val YEAR_DIGITS = 4

/** Largest absolute epoch millis of a valid JS `Date`. */
private const val MAX_JS_DATE_MS = 8.64e15

/** Offset of [timeZone] from UTC in milliseconds at [epochMillis]. */
private fun offsetMillis(epochMillis: Double, timeZone: KnotengruenTimeZone): Double =
    timeZone.offsetMillisAt(floor(epochMillis).toLong()).toDouble()

/**
 * Offset of [timeZone] from UTC in minutes (east positive) at [epochMillis], e.g. 120 for CEST (moment `utcOffset()`).
 */
public fun jsUtcOffsetMinutes(
    epochMillis: Double,
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
): Int = (offsetMillis(epochMillis, timeZone) / MS_PER_MINUTE).toInt()

/**
 * JS LocalTime(t): the local wall-clock time of [epochMillis] in [timeZone], as milliseconds of a UTC-based time line.
 */
public fun jsLocalMillis(
    epochMillis: Double,
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
): Double = epochMillis + offsetMillis(epochMillis, timeZone)

/**
 * JS UTC(t) of local time [localMillis] (e.g. `new Date(y, m, d, h, mi, s)`): inside a DST gap the offset before the
 * transition is used (02:30 becomes 03:30 when clocks jump from 02:00 to 03:00); a repeated local time resolves to
 * the earlier instant. Assumes at most one offset transition within a day of [localMillis].
 */
public fun jsUtcFromLocal(
    localMillis: Double,
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
): Double {
    val before = offsetMillis(localMillis - DAY_MS, timeZone)
    val after = offsetMillis(localMillis + DAY_MS, timeZone)
    val valid = listOf(before, after).distinct().filter { offsetMillis(localMillis - it, timeZone) == it }
    return localMillis - (valid.maxOrNull() ?: before)
}

/**
 * JS `new Date(year, month - 1, day, hour, minute, second, millisecond).getTime()` in [timeZone] ([month] 1-12):
 * fields may overflow like the JS constructor's (month 13 is January of the next year, minute -1 the last minute of
 * the previous hour); local times in DST gaps and repeats resolve as in [jsUtcFromLocal]. Unlike JS, years 0-99 are
 * not moved to 1900-1999.
 */
@Suppress("LongParameterList") // the JS constructor's parameters
public fun jsDateMillis(
    year: Int,
    month: Int,
    day: Int,
    hour: Int = 0,
    minute: Int = 0,
    second: Int = 0,
    millisecond: Int = 0,
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
): Double {
    val totalMonths = year * MONTHS_PER_YEAR + (month - 1)
    val days = daysFromCivil(totalMonths.floorDiv(MONTHS_PER_YEAR), (totalMonths.mod(MONTHS_PER_YEAR) + 1).toInt(), 1) +
        (day - 1)
    val local = days * DAY_MS + hour * MS_PER_HOUR.toDouble() + minute * MS_PER_MINUTE.toDouble() +
        second * MS_PER_SECOND.toDouble() + millisecond
    return jsUtcFromLocal(local, timeZone)
}

private const val MONTHS_PER_YEAR = 12L

/**
 * JS `Date.prototype.toString()` / `String(date)` in [timeZone], e.g.
 * `Sat Oct 17 2026 14:00:00 GMT+0200 (Central European Summer Time)`; "Invalid Date" for NaN or out-of-range values.
 * The zone name comes from the platform (Intl on Node.js, `java.util.TimeZone` on the JVM/Android) and is omitted if
 * the platform has none.
 */
public fun formatJsDateString(
    epochMillis: Double,
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
): String {
    if (epochMillis.isNaN() || abs(epochMillis) > MAX_JS_DATE_MS) return "Invalid Date"
    val ms = floor(epochMillis)
    val offsetMinutes = jsUtcOffsetMinutes(ms, timeZone)
    val local = jsDateFields(ms, timeZone)
    val year = if (local.year >= 0) {
        local.year.toString().padStart(YEAR_DIGITS, '0')
    } else {
        "-" + (-local.year).toString().padStart(YEAR_DIGITS, '0')
    }
    val sign = if (offsetMinutes < 0) "-" else "+"
    val absOffset = abs(offsetMinutes)
    val name = timeZone.longName(ms.toLong())?.let { " ($it)" } ?: ""
    return "${WEEKDAYS[local.dayOfWeek]} ${MONTHS[local.month - 1]} ${two(local.day)} $year " +
        "${two(local.hour)}:${two(local.minute)}:${two(local.second)} " +
        "GMT$sign${two(absOffset / MINUTES_PER_HOUR)}${two(absOffset % MINUTES_PER_HOUR)}$name"
}

/**
 * The local calendar fields of a JS time value (`getFullYear()`, `getMonth() + 1`, `getDate()`, `getHours()`,
 * `getMinutes()`, `getSeconds()`, `getMilliseconds()`, `getDay()`; proleptic Gregorian calendar, year 0 = 1 BC).
 */
public data class JsDateFields(
    val year: Int,
    /** 1 (January) to 12; JS `getMonth()` + 1. */
    val month: Int,
    /** Day of the month, 1 to 31. */
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    val millisecond: Int,
    /** 0 (Sunday) to 6 (Saturday), JS `getDay()`. */
    val dayOfWeek: Int,
)

/**
 * The local date and time of [epochMillis] in [timeZone] (JS `new Date(epochMillis)` getters; fractions of a
 * millisecond are dropped). Use [KnotengruenTimeZone.UTC] for the `getUTC…` getters.
 * @throws IllegalArgumentException if [epochMillis] is not a valid JS time value (NaN or beyond ±8.64e15).
 */
public fun jsDateFields(
    epochMillis: Double,
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
): JsDateFields {
    require(!epochMillis.isNaN() && abs(epochMillis) <= MAX_JS_DATE_MS) { "invalid JS time value: $epochMillis" }
    val local = jsLocalMillis(floor(epochMillis), timeZone).toLong()
    val days = local.floorDiv(DAY_MS.toLong())
    val msOfDay = local.mod(DAY_MS.toLong())
    val (year, month, day) = civilFromDays(days)
    return JsDateFields(
        year = year,
        month = month,
        day = day,
        hour = (msOfDay / MS_PER_HOUR).toInt(),
        minute = (msOfDay / MS_PER_MINUTE % MINUTES_PER_HOUR).toInt(),
        second = (msOfDay / MS_PER_SECOND % SECONDS_PER_MINUTE).toInt(),
        millisecond = (msOfDay % MS_PER_SECOND).toInt(),
        dayOfWeek = (days + THURSDAY).mod(DAYS_PER_WEEK.toLong()).toInt()
    )
}

private const val MS_PER_HOUR = 3_600_000L
private const val MS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60
private const val DAYS_PER_WEEK = 7

/** 1970-01-01 was a Thursday (JS `getDay()` 4). */
private const val THURSDAY = 4

/** Year, month (1-12) and day of [days] since 1970-01-01 (proleptic Gregorian, H. Hinnant's `civil_from_days`). */
@Suppress("MagicNumber") // the algorithm's constants
private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
    val z = days + 719_468
    val era = z.floorDiv(146_097L)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    return Triple(year.toInt(), month.toInt(), day.toInt())
}

/** Days since 1970-01-01 of a proleptic Gregorian date (H. Hinnant's `days_from_civil`; [month] 1-12). */
@Suppress("MagicNumber") // the algorithm's constants
internal fun daysFromCivil(year: Long, month: Int, day: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = y.floorDiv(400L)
    val yoe = y - era * 400
    val mp = (month + 9) % 12
    val doy = (153 * mp + 2) / 5 + day - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146_097 + doe - 719_468
}

private fun two(n: Int) = n.toString().padStart(2, '0')

private val WEEKDAYS = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat") // JS getDay() order
private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
