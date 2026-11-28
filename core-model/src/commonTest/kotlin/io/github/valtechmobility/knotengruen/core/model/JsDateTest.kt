// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Expected values from Node.js 22 (`String(new Date(ms))`, `new Date(y, m, d, h, mi)`) with the given TZ. */
class JsDateTest {
    private val plus2 = KnotengruenTimeZone.of("+02:00")

    @Test
    fun `String(date) uses the JS long format`() {
        formatJsDateString(1792843200000.0, KnotengruenTimeZone.UTC) shouldBe
            "Sat Oct 24 2026 12:00:00 GMT+0000 (Coordinated Universal Time)"
        formatJsDateString(-62198755200000.0, KnotengruenTimeZone.UTC) shouldStartWith
            "Fri Jan 01 -0001 00:00:00 GMT+0000"
        formatJsDateString(0.5, plus2) shouldStartWith "Thu Jan 01 1970 02:00:00 GMT+0200"
        formatJsDateString(Double.NaN) shouldBe "Invalid Date"
        formatJsDateString(8.64e15 + 1) shouldBe "Invalid Date"
    }

    @Test
    fun `fixed offsets convert both ways`() {
        jsUtcOffsetMinutes(0.0, plus2) shouldBe 120
        jsLocalMillis(0.0, plus2) shouldBe 7_200_000.0
        jsUtcFromLocal(7_200_000.0, plus2) shouldBe 0.0
    }

    @Test
    fun `String(date) of a KgDate is the long local format`() {
        KgDate(0.0).toJsString() shouldBe formatJsDateString(0.0)
        Regex(
            """^\w{3} \w{3} \d{2} \d{4} \d{2}:\d{2}:\d{2} GMT[+-]\d{4}"""
        ).containsMatchIn(KgDate(0.0).toJsString()) shouldBe
            true
        KgArray(mutableListOf(KgDate(Double.NaN))).toJsString() shouldBe "Invalid Date"
    }

    @Test
    fun `date fields are the JS getters`() {
        val utc = KnotengruenTimeZone.UTC
        // new Date(1792843200123): Sat Oct 24 2026 12:00:00.123 UTC
        jsDateFields(1792843200123.9, utc) shouldBe JsDateFields(2026, 10, 24, 12, 0, 0, 123, 6)
        jsDateFields(0.0, utc) shouldBe JsDateFields(1970, 1, 1, 0, 0, 0, 0, 4)
        jsDateFields(-1.0, utc) shouldBe JsDateFields(1969, 12, 31, 23, 59, 59, 999, 3)
        jsDateFields(951782400000.0, utc) shouldBe JsDateFields(2000, 2, 29, 0, 0, 0, 0, 2) // leap day
        jsDateFields(-62198755200000.0, utc) shouldBe JsDateFields(-1, 1, 1, 0, 0, 0, 0, 5)
        jsDateFields(-8.64e15, utc) shouldBe JsDateFields(-271821, 4, 20, 0, 0, 0, 0, 2)
        jsDateFields(8.64e15, utc) shouldBe JsDateFields(275760, 9, 13, 0, 0, 0, 0, 6)
        jsDateFields(0.0, plus2) shouldBe JsDateFields(1970, 1, 1, 2, 0, 0, 0, 4)
        assertFailsWith<IllegalArgumentException> { jsDateFields(Double.NaN) }
        assertFailsWith<IllegalArgumentException> { jsDateFields(8.64e15 + 1) }
    }

    @Test
    fun `jsDateMillis is the JS Date constructor with local fields`() {
        val utc = KnotengruenTimeZone.UTC
        jsDateMillis(2026, 10, 24, 12, timeZone = utc) shouldBe 1792843200000.0
        jsDateMillis(2026, 10, 24, 12, 0, 0, 123, utc) shouldBe 1792843200123.0
        jsDateMillis(2026, 13, 1, timeZone = utc) shouldBe jsDateMillis(2027, 1, 1, timeZone = utc) // overflow
        jsDateMillis(2026, 0, 1, timeZone = utc) shouldBe jsDateMillis(2025, 12, 1, timeZone = utc)
        jsDateMillis(2026, 3, 1, 0, -1, timeZone = utc) shouldBe jsDateMillis(2026, 2, 28, 23, 59, timeZone = utc)
        jsDateMillis(1970, 1, 1, timeZone = plus2) shouldBe -7_200_000.0
        // new Date(2026, 2, 29, 2, 30) in Europe/Berlin (DST gap) -> 03:30 CEST
        jsDateMillis(2026, 3, 29, 2, 30, timeZone = KnotengruenTimeZone.of("Europe/Berlin")) shouldBe 1774747800000.0
    }

    @Test
    fun `civil days round trip`() {
        daysFromCivil(1970, 1, 1) shouldBe 0L
        daysFromCivil(2000, 2, 29) shouldBe 11_016L
        daysFromCivil(-1, 1, 1) shouldBe -719_893L
    }
}
