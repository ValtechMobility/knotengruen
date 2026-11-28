// Kotlin/JS 2.0 rejects names with spaces (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * Named-zone behaviour on every platform (java.time on Android/JVM, Intl on Node.js).
 * Expected values from Node.js 22 with TZ=Europe/Berlin.
 */
class JsDateZoneTest {
    private val berlin = KnotengruenTimeZone.of("Europe/Berlin")

    @Test
    fun `local times in DST gaps and overlaps resolve like new Date(y, m, d, h, mi)`() {
        jsUtcFromLocal(1774751400000.0, berlin) shouldBe 1774747800000.0 // 2026-03-29 02:30 (gap) -> 03:30 CEST
        jsUtcFromLocal(1792895400000.0, berlin) shouldBe 1792888200000.0 // 2026-10-25 02:30 (repeated) -> CEST
    }

    @Test
    fun `String(date) shows the offset and zone name`() {
        formatJsDateString(1792843200000.0, berlin) shouldBe
            "Sat Oct 24 2026 14:00:00 GMT+0200 (Central European Summer Time)"
        formatJsDateString(1774699200000.0, berlin) shouldBe
            "Sat Mar 28 2026 13:00:00 GMT+0100 (Central European Standard Time)"
    }

    @Test
    fun `local fields follow the zone across DST changes`() {
        jsDateFields(1774745999000.0, berlin) shouldBe JsDateFields(2026, 3, 29, 1, 59, 59, 0, 0) // CET
        jsDateFields(1774746000000.0, berlin) shouldBe JsDateFields(2026, 3, 29, 3, 0, 0, 0, 0) // CEST
        jsDateFields(1792889999999.0, berlin) shouldBe JsDateFields(2026, 10, 25, 2, 59, 59, 999, 0) // CEST
        jsDateFields(1792890000000.0, berlin) shouldBe JsDateFields(2026, 10, 25, 2, 0, 0, 0, 0) // CET again
    }

    @Test
    fun `local mean time offsets keep their seconds`() {
        // Berlin before 1893: LMT +0:53:28
        berlin.offsetMillisAt(-3_000_000_000_000L) shouldBe 3_208_000L
    }
}
