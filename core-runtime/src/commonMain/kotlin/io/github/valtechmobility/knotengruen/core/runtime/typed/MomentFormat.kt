// detekt: port of moment's format tokens: calendar arithmetic constants;
// numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements", "MagicNumber")

package io.github.valtechmobility.knotengruen.core.runtime.typed

import kotlin.math.abs
import kotlin.math.floor

/**
 * Port of moment.js 2.31 `format()` with the `en` locale, as used by the typed input `date` with a format string
 * (Node-RED `moment().format(value)`, local time zone). All moment format tokens are supported, including
 * `[escaped]` text, `\X` escapes and the localized `LT LTS L LL LLL LLLL l ll lll llll` formats.
 *
 * Limitations: `z`/`zz` give an empty string (as moment does for local times without a moment-timezone zone);
 * era tokens (`N`, `y`) assume AD dates.
 */
internal object MomentFormat {
    private val weekdays = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private val months = listOf(
        "January", "February", "March", "April", "May", "June",
        "July", "August", "September", "October", "November", "December"
    )
    private val longDateFormats = mapOf(
        "LT" to "h:mm A", "LTS" to "h:mm:ss A", "L" to "MM/DD/YYYY", "LL" to "MMMM D, YYYY",
        "LLL" to "MMMM D, YYYY h:mm A", "LLLL" to "dddd, MMMM D, YYYY h:mm A",
        "l" to "M/D/YYYY", "ll" to "MMM D, YYYY", "lll" to "MMM D, YYYY h:mm A", "llll" to "ddd, MMM D, YYYY h:mm A"
    )
    private val localFormattingTokens = Regex("""(\[[^\[]*\])|(\\)?(LTS|LT|LL?L?L?|l{1,4})""")

    /** Formats the instant [epochMillis] at local offset [offsetMinutes] with the moment [format]. */
    public fun format(epochMillis: Double, offsetMinutes: Int, format: String): String {
        val t = LocalFields(epochMillis, offsetMinutes)
        val out = StringBuilder()
        for (token in tokenize(expand(format))) {
            val fn = tokenFunction(token)
            out.append(if (fn != null) fn(t) else removeFormattingTokens(token))
        }
        return out.toString()
    }

    private fun expand(format: String): String {
        var result = format
        var i = 5
        while (i >= 0 && localFormattingTokens.containsMatchIn(result)) {
            result = localFormattingTokens.replace(result) { longDateFormats[it.value] ?: it.value }
            i--
        }
        return result
    }

    private fun removeFormattingTokens(input: String): String =
        if (input.length >= 2 && input.contains('[') && input.indexOf('[') < input.length - 1) {
            input.removePrefix("[").removeSuffix("]")
        } else {
            input.replace("\\", "")
        }

    private fun isLineTerminator(c: Char) = c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029'

    /** Splits like moment's `formattingTokens` regex (`format.match(...)`); line terminators match nothing. */
    internal fun tokenize(format: String): List<String> {
        val tokens = mutableListOf<String>()
        var i = 0
        while (i < format.length) {
            val c = format[i]
            if (c == '[') {
                val close = format.indexOf(']', i + 1)
                val nextOpen = format.indexOf('[', i + 1)
                if (close >= 0 && (nextOpen < 0 || nextOpen > close)) {
                    tokens += format.substring(i, close + 1)
                    i = close + 1
                    continue
                }
            }
            if (c == '\\' && i + 1 < format.length && format[i + 1] == 'e') {
                tokens += "\\e"
                i += 2
                continue
            }
            if (c == '\\' && i + 1 < format.length) {
                val len = matchToken(format, i + 1)
                if (len > 0) {
                    tokens += format.substring(i, i + 1 + len)
                    i += 1 + len
                    continue
                }
            }
            val len = matchToken(format, i)
            if (len > 0) {
                tokens += format.substring(i, i + len)
                i += len
            } else {
                i++
            }
        }
        return tokens
    }

    private fun run(s: String, p: Int, c: Char, max: Int): Int {
        var n = 0
        while (n < max && p + n < s.length && s[p + n] == c) n++
        return n
    }

    /** Length of the token alternative matching at [p] (0 if only a line terminator is there). */
    private fun matchToken(s: String, p: Int): Int {
        fun at(text: String) = s.startsWith(text, p)
        val c = s[p]
        return when {
            at("eHHmm") -> 5

            at("Hmmss") || at("hmmss") -> 5

            at("Hmm") || at("hmm") -> 3

            at("Mo") -> 2

            c == 'M' -> run(s, p, 'M', 4)

            at("Do") -> 2

            at("DDDo") -> 4

            c == 'D' -> run(s, p, 'D', 4)

            at("dd") -> run(s, p, 'd', 4)

            at("do") -> 2

            c == 'w' || c == 'W' -> if (p + 1 < s.length && s[p + 1] in charArrayOf('o', '|', c)) 2 else 1

            at("Qo") -> 2

            c == 'N' -> run(s, p, 'N', 5)

            c == 'Y' -> when (val n = run(s, p, 'Y', 6)) {
                6, 5, 4 -> n
                3, 2 -> 2
                else -> 1
            }

            at("yy") -> run(s, p, 'y', 4)

            at("yo") -> 2

            c == 'g' || c == 'G' -> when (val n = run(s, p, c, 5)) {
                5, 4 -> n
                3, 2 -> 2
                else -> 1
            }

            c == 'h' || c == 'H' || c == 'k' || c == 'm' || c == 's' || c == 'z' || c == 'Z' -> run(s, p, c, 2)

            c == 'S' -> run(s, p, 'S', 9)

            isLineTerminator(c) -> 0

            else -> 1
        }
    }

    private class LocalFields(val epochMillis: Double, val offset: Int) {
        val local: Long = floor(epochMillis).toLong() + offset * 60_000L
        val days: Long = local.floorDiv(86_400_000L)
        val msOfDay: Long = local.mod(86_400_000L)
        val year: Int
        val month: Int // 0-11
        val date: Int
        init {
            val (y, m, d) = civilFromDays(days)
            year = y
            month = m
            date = d
        }
        val day: Int = (days + 4).mod(7L).toInt() // 1970-01-01 was a Thursday
        val dayOfYear: Int = (days - daysFromCivil(year, 0, 1)).toInt() + 1
        val hours: Int = (msOfDay / 3_600_000).toInt()
        val minutes: Int = (msOfDay / 60_000 % 60).toInt()
        val seconds: Int = (msOfDay / 1000 % 60).toInt()
        val millis: Int = (msOfDay % 1000).toInt()
    }

    private fun tokenFunction(token: String): ((LocalFields) -> String)? {
        fun num(f: (LocalFields) -> Number): (LocalFields) -> String = { f(it).toString() }
        fun pad(width: Int, forceSign: Boolean = false, f: (LocalFields) -> Long): (LocalFields) -> String =
            { zeroFill(f(it), width, forceSign) }
        fun ord(f: (LocalFields) -> Int): (LocalFields) -> String = { ordinal(f(it)) }
        val weekOf: (LocalFields) -> Pair<Int, Int> = { weekOfYear(it, 0, 6) }
        val isoWeekOf: (LocalFields) -> Pair<Int, Int> = { weekOfYear(it, 1, 4) }
        return when (token) {
            "M" -> num { it.month + 1 }

            "MM" -> pad(2) { it.month + 1L }

            "Mo" -> ord { it.month + 1 }

            "MMM" -> { t -> months[t.month].take(3) }

            "MMMM" -> { t -> months[t.month] }

            "Y" -> { t -> if (t.year <= 9999) zeroFill(t.year.toLong(), 4, false) else "+${t.year}" }

            "YY" -> pad(2) { (it.year % 100).toLong() }

            "YYYY" -> pad(4) { it.year.toLong() }

            "YYYYY" -> pad(5) { it.year.toLong() }

            "YYYYYY" -> pad(6, true) { it.year.toLong() }

            "y" -> num { it.year }

            "yy", "yyy", "yyyy" -> pad(token.length) { it.year.toLong() }

            "yo" -> ord { it.year }

            "N", "NN", "NNN", "NNNNN" -> { _ -> "AD" }

            "NNNN" -> { _ -> "Anno Domini" }

            "Q" -> num { it.month / 3 + 1 }

            "Qo" -> ord { it.month / 3 + 1 }

            "D" -> num { it.date }

            "DD" -> pad(2) { it.date.toLong() }

            "Do" -> ord { it.date }

            "DDD" -> num { it.dayOfYear }

            "DDDD" -> pad(3) { it.dayOfYear.toLong() }

            "DDDo" -> ord { it.dayOfYear }

            "d", "e" -> num { it.day }

            "do" -> ord { it.day }

            "dd" -> { t -> weekdays[t.day].take(2) }

            "ddd" -> { t -> weekdays[t.day].take(3) }

            "dddd" -> { t -> weekdays[t.day] }

            "E" -> num { if (it.day == 0) 7 else it.day }

            "eHHmm" -> { t ->
                "${t.day}${zeroFill(t.hours.toLong(), 2, false)}${zeroFill(t.minutes.toLong(), 2, false)}"
            }

            "w" -> num { weekOf(it).first }

            "ww" -> pad(2) { weekOf(it).first.toLong() }

            "wo" -> ord { weekOf(it).first }

            "W" -> num { isoWeekOf(it).first }

            "WW" -> pad(2) { isoWeekOf(it).first.toLong() }

            "Wo" -> ord { isoWeekOf(it).first }

            "gg" -> pad(2) { (weekOf(it).second % 100).toLong() }

            "gggg", "ggggg" -> pad(token.length) { weekOf(it).second.toLong() }

            "GG" -> pad(2) { (isoWeekOf(it).second % 100).toLong() }

            "GGGG", "GGGGG" -> pad(token.length) { isoWeekOf(it).second.toLong() }

            "H" -> num { it.hours }

            "HH" -> pad(2) { it.hours.toLong() }

            "h" -> num { h12(it) }

            "hh" -> pad(2) { h12(it).toLong() }

            "k" -> num { if (it.hours == 0) 24 else it.hours }

            "kk" -> pad(2) { if (it.hours == 0) 24L else it.hours.toLong() }

            "hmm" -> { t -> "${h12(t)}${zeroFill(t.minutes.toLong(), 2, false)}" }

            "hmmss" -> { t ->
                "${h12(t)}${zeroFill(t.minutes.toLong(), 2, false)}${zeroFill(t.seconds.toLong(), 2, false)}"
            }

            "Hmm" -> { t -> "${t.hours}${zeroFill(t.minutes.toLong(), 2, false)}" }

            "Hmmss" -> { t ->
                "${t.hours}${zeroFill(t.minutes.toLong(), 2, false)}${zeroFill(t.seconds.toLong(), 2, false)}"
            }

            "a" -> { t -> if (t.hours > 11) "pm" else "am" }

            "A" -> { t -> if (t.hours > 11) "PM" else "AM" }

            "m" -> num { it.minutes }

            "mm" -> pad(2) { it.minutes.toLong() }

            "s" -> num { it.seconds }

            "ss" -> pad(2) { it.seconds.toLong() }

            "S" -> num { it.millis / 100 }

            "SS" -> pad(2) { it.millis / 10L }

            "SSS" -> pad(3) { it.millis.toLong() }

            "SSSS", "SSSSS", "SSSSSS", "SSSSSSS", "SSSSSSSS", "SSSSSSSSS" -> pad(token.length) {
                var v = it.millis.toLong()
                repeat(token.length - 3) { v *= 10 }
                v
            }

            "z", "zz" -> { _ -> "" }

            "Z" -> { t -> offsetText(t.offset, ":") }

            "ZZ" -> { t -> offsetText(t.offset, "") }

            "X" -> { t -> floor(t.epochMillis / 1000).toLong().toString() }

            "x" -> { t -> floor(t.epochMillis).toLong().toString() }

            else -> null
        }
    }

    private fun h12(t: LocalFields) = if (t.hours % 12 == 0) 12 else t.hours % 12

    private fun offsetText(offset: Int, separator: String): String {
        val sign = if (offset < 0) "-" else "+"
        val a = abs(offset)
        return sign + zeroFill(a / 60L, 2, false) + separator + zeroFill(a % 60L, 2, false)
    }

    /** moment `zeroFill(number, targetLength, forceSign)`. */
    private fun zeroFill(number: Long, width: Int, forceSign: Boolean): String {
        val digits = abs(number).toString()
        val sign = if (number >= 0) (if (forceSign) "+" else "") else "-"
        return sign + digits.padStart(width, '0')
    }

    /** The `en` locale ordinal (`1st`, `2nd`, `11th`, ...). */
    private fun ordinal(n: Int): String {
        val b = n % 10
        val suffix = when {
            (n % 100) / 10 == 1 -> "th"
            b == 1 -> "st"
            b == 2 -> "nd"
            b == 3 -> "rd"
            else -> "th"
        }
        return "$n$suffix"
    }

    // ---- weeks (moment `weekOfYear`) ----------------------------------------------------------------------------

    private fun firstWeekOffset(year: Int, dow: Int, doy: Int): Int {
        val fwd = 7 + dow - doy
        val fwdDay = (daysFromCivil(year, 0, fwd) + 4).mod(7L).toInt()
        val fwdlw = (7 + fwdDay - dow) % 7
        return -fwdlw + fwd - 1
    }

    private fun daysInYear(year: Int) = if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 366 else 365

    private fun weeksInYear(year: Int, dow: Int, doy: Int): Int =
        (daysInYear(year) - firstWeekOffset(year, dow, doy) + firstWeekOffset(year + 1, dow, doy)) / 7

    /** (week, week year) for the week starting on [dow] where the week containing Jan [doy]... is week 1. */
    private fun weekOfYear(t: LocalFields, dow: Int, doy: Int): Pair<Int, Int> {
        val week = floor((t.dayOfYear - firstWeekOffset(t.year, dow, doy) - 1) / 7.0).toInt() + 1
        return when {
            week < 1 -> (week + weeksInYear(t.year - 1, dow, doy)) to t.year - 1
            week > weeksInYear(t.year, dow, doy) -> (week - weeksInYear(t.year, dow, doy)) to t.year + 1
            else -> week to t.year
        }
    }

    // ---- civil calendar (H. Hinnant) ------------------------------------------------------------------------------

    private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
        val z = days + 719468
        val era = z.floorDiv(146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return Triple(y.toInt(), (m - 1).toInt(), d.toInt())
    }

    /** Days since the epoch of [year]-[month0]+1-[day]; [day] may exceed the month length (JS `Date.UTC` rollover). */
    private fun daysFromCivil(year: Int, month0: Int, day: Int): Long {
        val m = month0 + 1
        val y = (if (m <= 2) year - 1 else year).toLong()
        val era = y.floorDiv(400L)
        val yoe = y - era * 400
        val mp = if (m > 2) m - 3 else m + 9
        val doy = (153 * mp + 2) / 5
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468 + (day - 1)
    }
}
