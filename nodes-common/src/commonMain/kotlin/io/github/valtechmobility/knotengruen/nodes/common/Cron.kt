// detekt: port of cronosjs: calendar arithmetic and field ranges; numbers and control flow mirror the upstream code
@file:Suppress("ComplexCondition", "CyclomaticComplexMethod", "MagicNumber")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.jsLocalMillis
import io.github.valtechmobility.knotengruen.core.model.jsUtcFromLocal

/**
 * Port of the cron expressions of `cronosjs` 1.7 (used by the inject node): 5 to 7 fields
 * (`[seconds] minutes hours day-of-month month day-of-week [year]`), `*`, `?`, lists, ranges (cyclic ranges such
 * as `22-2` allowed), steps, month/day names, `L`, `LW`, `nW`, `nL`, `n#k` and the `@yearly`…`@hourly` aliases.
 * Times are local wall-clock times of a [KnotengruenTimeZone]. DST changes are handled like cronosjs' defaults
 * (`skipRepeatedHour: true`, `missingHour: "insert"`): times in a repeated hour fire only in its first occurrence,
 * times in a skipped hour fire once at the end of the gap.
 */
internal class CronExpression private constructor(
    private val seconds: List<Int>,
    private val minutes: List<Int>,
    private val hours: List<Int>,
    private val days: DaysValues,
    private val months: List<Int>,
    private val years: List<FieldItem>,
) {
    /** Next matching instant (epoch ms) strictly after [afterMillis], or null (cronosjs `nextDate`). */
    fun nextDate(afterMillis: Double, timeZone: KnotengruenTimeZone): Double? {
        val from = LocalFields.fromEpoch(afterMillis, timeZone)
        val prevHour = LocalFields.fromEpoch(afterMillis - HOUR_MS, timeZone)
        if (from.localMillis() == prevHour.localMillis()) {
            // inside the repeated hour of a DST change: skip to the hour after it
            return nextYear(from.copy(minute = 59, second = 60))?.toEpoch(timeZone)
        }
        val next = nextYear(from.copy(second = from.second + 1)) ?: return null
        val date = next.toEpoch(timeZone)
        // a local time in a DST gap (it maps to the same instant as one hour later): fire at the gap's end instead
        if (next.copy(hour = next.hour + 1).toEpoch(timeZone) ==
            date
        ) {
            return next.copy(minute = 0, second = 0).toEpoch(timeZone)
        }
        return date
    }

    private fun nextYear(fromDate: LocalFields): LocalFields? {
        // Hardening (NODES1-1): cronosjs loops forever for expressions that never match (e.g. `0 0 31 2 *`). The
        // Gregorian calendar (incl. weekdays) repeats every 400 years, so a year item with step s matches within
        // 400 of its own candidates (400 * s years) or never; never search past the last valid JS date year.
        val lastYear = years.maxOf { item ->
            maxOf(item.from ?: fromDate.year, fromDate.year).toLong() + (CALENDAR_CYCLE_YEARS + 1L) * item.step
        }.coerceAtMost(MAX_VALID_YEAR.toLong()).toInt()
        var year = fromDate.year
        var nextDate: LocalFields? = null
        while (nextDate == null) {
            year = nextYearValue(year)?.takeIf { it <= lastYear } ?: return null
            nextDate = nextMonth(if (year == fromDate.year) fromDate else LocalFields(year))
            year++
        }
        return nextDate
    }

    private fun nextYearValue(fromYear: Int): Int? = years.mapNotNull { item ->
        when {
            item.any -> fromYear

            item.single -> item.from!!.takeIf { it >= fromYear }

            else -> {
                val start = item.from ?: YEAR_FIRST
                if (start > fromYear) {
                    start
                } else {
                    val next = start + ceilDiv(fromYear - start, item.step) * item.step
                    next.takeIf { it <= (item.to ?: MAX_VALID_YEAR) }
                }
            }
        }
    }.minOrNull()

    private fun nextMonth(fromDate: LocalFields): LocalFields? {
        var index = months.indexOfFirst { it >= fromDate.month }
        if (index < 0) return null
        while (index < months.size) {
            val month = months[index]
            nextDay(if (month == fromDate.month) fromDate else LocalFields(fromDate.year, month))?.let { return it }
            index++
        }
        return null
    }

    private fun nextDay(fromDate: LocalFields): LocalFields? {
        val dayList = days.getDays(fromDate.year, fromDate.month)
        var index = dayList.indexOfFirst { it >= fromDate.day }
        if (index < 0) return null
        while (index < dayList.size) {
            val day = dayList[index]
            nextHour(
                if (day ==
                    fromDate.day
                ) {
                    fromDate
                } else {
                    LocalFields(fromDate.year, fromDate.month, day)
                }
            )?.let { return it }
            index++
        }
        return null
    }

    private fun nextHour(fromDate: LocalFields): LocalFields? {
        var index = hours.indexOfFirst { it >= fromDate.hour }
        if (index < 0) return null
        while (index < hours.size) {
            val hour = hours[index]
            nextMinute(
                if (hour ==
                    fromDate.hour
                ) {
                    fromDate
                } else {
                    LocalFields(fromDate.year, fromDate.month, fromDate.day, hour)
                }
            )
                ?.let { return it }
            index++
        }
        return null
    }

    private fun nextMinute(fromDate: LocalFields): LocalFields? {
        var index = minutes.indexOfFirst { it >= fromDate.minute }
        if (index < 0) return null
        while (index < minutes.size) {
            val minute = minutes[index]
            val start = if (minute == fromDate.minute) fromDate else fromDate.copy(minute = minute, second = 0)
            nextSecond(start)?.let { return it }
            index++
        }
        return null
    }

    private fun nextSecond(fromDate: LocalFields): LocalFields? =
        seconds.firstOrNull { it >= fromDate.second }?.let { fromDate.copy(second = it) }

    /** A field item: `*`, `n`, `a-b`, each with an optional `/step`. */
    private class FieldItem(val from: Int?, val to: Int?, val step: Int) {
        val any get() = from == null && step == 1
        val single get() = from != null && from == to

        fun rangeLength(first: Int, last: Int): Int {
            val start = from ?: first
            val end = to ?: last
            return if (end < start) (last - start) + (end - first) + 1 else end - start
        }

        fun values(first: Int, last: Int): List<Int> {
            val start = from ?: first
            return List(rangeLength(first, last) / step + 1) { i ->
                first +
                    ((start - first + step * i) % (last - first + 1))
            }
        }
    }

    /** Port of cronosjs `DaysFieldValues`. */
    private class DaysValues(
        val lastDay: Boolean,
        val lastWeekday: Boolean,
        val days: List<Int>,
        val nearestWeekday: List<Int>,
        val daysOfWeek: List<Int>,
        val lastDaysOfWeek: List<Int>,
        val nthDaysOfWeek: List<Pair<Int, Int>>,
    ) {
        fun getDays(year: Int, month: Int): List<Int> {
            val result = LinkedHashSet(days)
            val lastDateOfMonth = daysInMonth(year, month)
            val firstDayOfWeek = dayOfWeek(year, month, 1)
            fun nearestWeekday(d: Int): Int {
                val day = minOf(d, lastDateOfMonth)
                val dow = (day + firstDayOfWeek - 1) % 7
                val weekday = day + if (dow == 0) {
                    1
                } else if (dow == 6) {
                    -1
                } else {
                    0
                }
                return weekday + if (weekday < 1) {
                    3
                } else if (weekday > lastDateOfMonth) {
                    -3
                } else {
                    0
                }
            }
            if (lastDay) result += lastDateOfMonth
            if (lastWeekday) result += nearestWeekday(lastDateOfMonth)
            nearestWeekday.forEach { result += nearestWeekday(it) }
            if (daysOfWeek.isNotEmpty() || lastDaysOfWeek.isNotEmpty() || nthDaysOfWeek.isNotEmpty()) {
                val byWeekday = List(7) { mutableListOf<Int>() }
                for (day in 1 until 36) byWeekday[(day + firstDayOfWeek - 1) % 7] += day
                daysOfWeek.forEach { result += byWeekday[it] }
                lastDaysOfWeek.forEach { dow ->
                    byWeekday[dow].lastOrNull { it <= lastDateOfMonth }?.let { result += it }
                }
                nthDaysOfWeek.forEach { (dow, nth) -> byWeekday[dow].getOrNull(nth - 1)?.let { result += it } }
            }
            return result.filter { it <= lastDateOfMonth }.sorted()
        }
    }

    companion object {
        private const val MAX_VALID_YEAR = 275759
        private const val CALENDAR_CYCLE_YEARS = 400
        private const val HOUR_MS = 3_600_000.0
        private const val YEAR_FIRST = 1970
        private val predefined = mapOf(
            "@yearly" to "0 0 0 1 1 * *",
            "@annually" to "0 0 0 1 1 * *",
            "@monthly" to "0 0 0 1 * * *",
            "@weekly" to "0 0 0 * * 0 *",
            "@daily" to "0 0 0 * * * *",
            "@midnight" to "0 0 0 * * * *",
            "@hourly" to "0 0 * * * * *"
        )
        private val monthNames =
            listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        private val dayNames = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
        private val itemRegex = Regex("^(?:(\\*)|([0-9]+)|([0-9]+-[0-9]+))(?:/([1-9][0-9]*))?$")

        /** Parses [cron] like cronosjs; throws [IllegalArgumentException] with cronosjs' messages. */
        fun parse(cron: String): CronExpression {
            var expr = cron.trim().lowercase()
            predefined[expr]?.let { expr = it }
            val fields = expr.split(Regex("\\s+")).toMutableList()
            if (fields.size < 5 || fields.size > 7) {
                throw IllegalArgumentException("Expression must have at least 5 fields, and no more than 7 fields")
            }
            if (fields.size == 5) fields.add(0, "0")
            if (fields.size == 6) fields += "*"
            val months = fields[4].replace(Regex(monthNames.joinToString("|"))) {
                (monthNames.indexOf(it.value) + 1).toString()
            }
            return CronExpression(
                values(fields[0], 0, 59),
                values(fields[1], 0, 59),
                values(fields[2], 0, 23),
                parseDays(fields[3], fields[5]),
                values(months, 1, 12),
                fields[6].split(',').map { parseItem(it, 0, MAX_VALID_YEAR) }
            )
        }

        private fun values(field: String, first: Int, last: Int): List<Int> =
            valuesOf(field.split(',').map { parseItem(it, first, last, allowCyclic = true) }, first, last)

        private fun valuesOf(items: List<FieldItem>, first: Int, last: Int): List<Int> =
            items.flatMap { it.values(first, last) }.distinct().sorted()

        private fun parseItem(
            item: String,
            first: Int,
            last: Int,
            allowCyclic: Boolean = false,
            transform: (Int) -> Int = {
                it
            },
        ): FieldItem {
            val m = itemRegex.find(item) ?: throw IllegalArgumentException("Field item invalid format")
            val step = m.groupValues[4].takeIf { it.isNotEmpty() }?.toInt() ?: 1
            val startFrom = m.groupValues[2]
            val range = m.groupValues[3]
            return when {
                startFrom.isNotEmpty() -> {
                    val start = transform(startFrom.toInt())
                    if (start < first ||
                        start > last
                    ) {
                        throw IllegalArgumentException("Field item out of valid value range")
                    }
                    FieldItem(start, if (m.groupValues[4].isNotEmpty()) null else start, step)
                }

                range.isNotEmpty() -> {
                    val (a, b) = range.split('-').map { transform(it.toInt()) }
                    if (a < first || a > last || b < first || b > last || (b < a && !allowCyclic)) {
                        throw IllegalArgumentException(
                            "Field item range invalid, either value out of valid range or start greater than end in n" +
                                "on wraparound field"
                        )
                    }
                    FieldItem(a, b, step)
                }

                else -> FieldItem(null, null, step)
            }
        }

        private fun parseDays(domField: String, dowField: String): DaysValues {
            var lastDay = false
            var lastWeekday = false
            val dayItems = mutableListOf<FieldItem>()
            val nearestItems = mutableListOf<FieldItem>()
            for (raw in domField.split(',')) {
                val item = if (raw == "?") "*" else raw
                when {
                    item == "l" -> lastDay = true
                    item == "lw" -> lastWeekday = true
                    item.endsWith("w") -> nearestItems += parseItem(item.dropLast(1), 1, 31)
                    else -> dayItems += parseItem(item, 1, 31)
                }
            }
            val dow = dowField.replace(Regex(dayNames.joinToString("|"))) { dayNames.indexOf(it.value).toString() }
            val parseDow = { s: String -> parseItem(s, 0, 6, allowCyclic = true) { if (it == 7) 0 else it } }
            val dowItems = mutableListOf<FieldItem>()
            val lastDowItems = mutableListOf<FieldItem>()
            val nthItems = mutableListOf<Pair<FieldItem, Int>>()
            for (raw in dow.split(',')) {
                val item = if (raw == "?") "*" else raw
                val nthIndex = item.lastIndexOf('#')
                when {
                    item.endsWith("l") -> lastDowItems += parseDow(item.dropLast(1))

                    nthIndex != -1 -> {
                        val nth = item.substring(nthIndex + 1)
                        if (!Regex(
                                "^[1-5]$"
                            ).matches(nth)
                        ) {
                            throw IllegalArgumentException("Field item nth of month (#) invalid")
                        }
                        nthItems += parseDow(item.substring(0, nthIndex)) to nth.toInt()
                    }

                    else -> dowItems += parseDow(item)
                }
            }
            val allDays =
                !lastDay && !lastWeekday && nearestItems.isEmpty() && lastDowItems.isEmpty() && nthItems.isEmpty() &&
                    dayItems.size == 1 && dayItems[0].any && dowItems.size == 1 && dowItems[0].any
            val nth = mutableListOf<Pair<Int, Int>>()
            nthItems.forEach { (item, n) -> item.values(0, 6).forEach { d -> if (d to n !in nth) nth += d to n } }
            return DaysValues(
                lastDay,
                lastWeekday,
                if (allDays) (1..31).toList() else valuesOf(dayItems.filter { !it.any }, 1, 31),
                valuesOf(nearestItems, 1, 31),
                valuesOf(dowItems.filter { !it.any }, 0, 6),
                valuesOf(lastDowItems, 0, 6),
                nth
            )
        }

        private fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b
    }
}

/** Local wall-clock date/time fields (month 1-12); fields may overflow like JS `Date` constructor arguments. */
internal data class LocalFields(
    val year: Int,
    val month: Int = 1,
    val day: Int = 1,
    val hour: Int = 0,
    val minute: Int = 0,
    val second: Int = 0,
) {
    /** Epoch millis of this local time (JS `new Date(y, m - 1, d, h, mi, s)`). */
    fun toEpoch(timeZone: KnotengruenTimeZone): Double = jsUtcFromLocal(localMillis(), timeZone)

    /** This local time on a UTC-based time line (cronosjs `toUTCTimestamp`); fields may overflow. */
    fun localMillis(): Double {
        val totalMonths = year * 12L + (month - 1)
        val y = Math.floorDiv(totalMonths, 12L)
        val m = Math.floorMod(totalMonths, 12L) + 1
        val days = daysFromCivil(y, m.toInt()) + (day - 1)
        return ((days * 24 + hour) * 60 + minute) * 60_000.0 + second * 1000.0
    }

    companion object {
        fun fromEpoch(epochMillis: Double, timeZone: KnotengruenTimeZone): LocalFields {
            val local = jsLocalMillis(kotlin.math.floor(epochMillis / 1000) * 1000, timeZone).toLong()
            val days = Math.floorDiv(local, 86_400_000L)
            val msOfDay = Math.floorMod(local, 86_400_000L)
            val (y, m, d) = civilFromDays(days)
            return LocalFields(
                y,
                m,
                d,
                (msOfDay / 3_600_000).toInt(),
                (msOfDay / 60_000 % 60).toInt(),
                (msOfDay / 1000 % 60).toInt()
            )
        }
    }
}

private object Math {
    fun floorDiv(a: Long, b: Long) = a.floorDiv(b)
    fun floorMod(a: Long, b: Long) = a.mod(b)
}

/** Days since 1970-01-01 of a proleptic Gregorian date (H. Hinnant). */
internal fun daysFromCivil(year: Long, month: Int): Long {
    val y = if (month <= 2) year - 1 else year
    val era = y.floorDiv(400L)
    val yoe = y - era * 400
    val mp = (month + 9) % 12
    val doy = (153 * mp + 2) / 5
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097 + doe - 719468
}

private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
    val z = days + 719468
    val era = z.floorDiv(146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = yoe + era * 400 + if (month <= 2) 1 else 0
    return Triple(year.toInt(), month.toInt(), day.toInt())
}

private fun isLeap(year: Int) = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

internal fun daysInMonth(year: Int, month: Int) = when (month) {
    2 -> if (isLeap(year)) 29 else 28
    4, 6, 9, 11 -> 30
    else -> 31
}

/** 0 = Sunday. */
internal fun dayOfWeek(year: Int, month: Int, day: Int): Int =
    ((daysFromCivil(year.toLong(), month) + day - 1 + 4).mod(7L)).toInt()
