// Kotlin/JS 2.0 rejects names with spaces (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** [KnotengruenTimeZone]: ids, offsets and DST transitions on every platform. */
class KnotengruenTimeZoneTest {
    @Test
    fun `UTC has offset zero`() {
        KnotengruenTimeZone.UTC.id shouldBe "UTC"
        KnotengruenTimeZone.UTC.offsetMillisAt(0) shouldBe 0L
        KnotengruenTimeZone.UTC.offsetMillisAt(1_792_843_200_000) shouldBe 0L
    }

    @Test
    fun `fixed offset ids`() {
        val cases = mapOf(
            "Z" to 0L,
            "UTC" to 0L,
            "GMT" to 0L,
            "+02:00" to 7_200_000L,
            "-05:30" to -19_800_000L,
            "+0130" to 5_400_000L,
            "+1" to 3_600_000L,
            "UTC+01:00" to 3_600_000L,
            "GMT-3" to -10_800_000L,
            "UT+05" to 18_000_000L,
            "+18:00" to 64_800_000L,
            "+01:02:03" to 3_723_000L
        )
        cases.forEach { (id, offset) -> (id to KnotengruenTimeZone.of(id).offsetMillisAt(0)) shouldBe (id to offset) }
    }

    @Test
    fun `invalid ids are rejected`() {
        listOf("Not/AZone", "", "+19:00", "+1:30", "+01:60", "UTC+", "+abc", "-", "GMT+01:00:00:00").forEach { id ->
            val e = assertFailsWith<IllegalArgumentException>(id) { KnotengruenTimeZone.of(id) }
            e.message!! shouldContain "unknown time zone id"
        }
    }

    @Test
    fun `named zones follow their DST rules`() {
        val berlin = KnotengruenTimeZone.of("Europe/Berlin")
        berlin.offsetMillisAt(1_774_745_999_999) shouldBe 3_600_000L // 2026-03-29 00:59:59.999Z, CET
        berlin.offsetMillisAt(1_774_746_000_000) shouldBe 7_200_000L // 01:00Z, CEST
        val newYork = KnotengruenTimeZone.of("America/New_York")
        newYork.offsetMillisAt(1_792_843_200_000) shouldBe -14_400_000L // 2026-10-24, EDT
        newYork.offsetMillisAt(1_798_000_000_000) shouldBe -18_000_000L // 2026-12-23, EST
    }

    @Test
    fun `prefixed offset ids are named like JS names offset zones`() {
        // JVM: java.util.TimeZone names offsets "GMT+01:00"; Node.js: Intl may not know them (no name then)
        val text = formatJsDateString(0.0, KnotengruenTimeZone.of("UTC+01:00"))
        text.startsWith("Thu Jan 01 1970 01:00:00 GMT+0100") shouldBe true
        text.contains("Greenwich") shouldBe false
    }

    @Test
    fun `zones are equal by id`() {
        KnotengruenTimeZone.of("Europe/Berlin") shouldBe KnotengruenTimeZone.of("Europe/Berlin")
        KnotengruenTimeZone.of("Europe/Berlin").hashCode() shouldBe "Europe/Berlin".hashCode()
        KnotengruenTimeZone.of("Europe/Berlin") shouldNotBe KnotengruenTimeZone.of("Europe/Paris")
        KnotengruenTimeZone.of("+02:00").toString() shouldBe "+02:00"
    }

    @Test
    fun `the system zone is the local time of the platform`() {
        val system = KnotengruenTimeZone.systemDefault()
        system.id.isNotEmpty() shouldBe true
        system shouldBe KnotengruenTimeZone.systemDefault()
        // the same rules through the id (Intl on Node.js, java.time on Android/JVM)
        val byId = KnotengruenTimeZone.of(system.id)
        listOf(0L, 1_774_746_000_000, 1_792_890_000_000, -2_000_000_000_000, 4_000_000_000_000).forEach { t ->
            (t to byId.offsetMillisAt(t)) shouldBe (t to system.offsetMillisAt(t))
        }
    }

    @Test
    fun `the system clock is the current time`() {
        val before = KnotengruenClock.System.nowMillis()
        (before > 1_700_000_000_000) shouldBe true
        (KnotengruenClock.System.nowMillis() >= before) shouldBe true
    }
}
