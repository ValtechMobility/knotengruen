// detekt: port of tough-cookie 5.1.2 parseDate (control flow mirrors the upstream code); the numbers are RFC 6265
// date limits and calendar arithmetic
@file:Suppress(
    "MagicNumber",
    "NestedBlockDepth",
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "LoopWithTooManyJumpStatements"
)

package io.github.valtechmobility.knotengruen.nodes.network.http

internal object CookieDate {
    /**
     * Port of tough-cookie 5.1.2 `parseDate` (RFC 6265 §5.1.1 cookie date) as epoch millis; null if unparseable.
     * Like `Date.UTC`, an impossible day (e.g. 31 Feb) rolls over into the next month.
     */
    fun parse(cookieDate: String): Long? {
        if (cookieDate.isEmpty()) return null
        var time: IntArray? = null
        var dayOfMonth: Int? = null
        var month: Int? = null
        var year: Int? = null
        for (raw in cookieDate.split(DATE_DELIM)) {
            val token = raw.trim()
            if (token.isEmpty()) continue
            if (time == null) {
                time = parseTime(token)
                if (time != null) continue
            }
            if (dayOfMonth == null) {
                dayOfMonth = parseDigits(token, 1, 2, trailingOk = true)
                if (dayOfMonth != null) continue
            }
            if (month == null) {
                month = MONTHS.indexOf(token.take(3).lowercase()).takeIf { it >= 0 }
                if (month != null) continue
            }
            if (year == null) {
                year = parseDigits(token, 2, 4, trailingOk = true)?.let { y ->
                    when (y) {
                        in 70..99 -> y + 1900
                        in 0..69 -> y + 2000
                        else -> y
                    }
                }
            }
        }
        if (time == null || dayOfMonth == null || month == null || year == null) return null
        if (dayOfMonth !in 1..31 || year < 1601 || time[0] > 23 || time[1] > 59 || time[2] > 59) return null
        val days = daysFromCivil(year, month + 1, 1) + dayOfMonth - 1
        return ((days * 24 + time[0]) * 60 + time[1]) * 60_000L + time[2] * 1000L
    }

    /** `[\x09\x20-\x2F\x3B-\x40\x5B-\x60\x7B-\x7E]` */
    private val DATE_DELIM = Regex("[\\x09\\x20-\\x2F\\x3B-\\x40\\x5B-\\x60\\x7B-\\x7E]")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun parseDigits(token: String, minDigits: Int, maxDigits: Int, trailingOk: Boolean): Int? {
        val count = token.indexOfFirst { it !in '0'..'9' }.let { if (it < 0) token.length else it }
        if (count < minDigits || count > maxDigits) return null
        if (!trailingOk && count != token.length) return null
        return token.substring(0, count).toInt()
    }

    private fun parseTime(token: String): IntArray? {
        val parts = token.split(':')
        if (parts.size != 3) return null
        return IntArray(3) { i -> parseDigits(parts[i], 1, 2, trailingOk = i == 2) ?: return null }
    }

    /** Days since 1970-01-01 of a proleptic Gregorian date (H. Hinnant's `days_from_civil`). */
    private fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097 + doe - 719_468
    }
}
