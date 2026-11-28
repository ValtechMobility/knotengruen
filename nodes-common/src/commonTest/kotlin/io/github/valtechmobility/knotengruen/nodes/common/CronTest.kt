// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Expected instants generated with cronosjs 1.7.1 `nextNDates` in TZ=UTC from 2023-11-13T10:59:00Z. */
class CronTest {
    private val from = 1_699_873_140_000.0 - 3_600_000

    private fun next3(cron: String, offset: Int = 0): String {
        val expr = CronExpression.parse(cron)
        var t = from
        // a fixed zone east of UTC, e.g. "+02:00" for 120
        val zone = KnotengruenTimeZone.of(
            "+" + listOf(offset / 60, offset % 60).joinToString(":") { "$it".padStart(2, '0') }
        )
        return List(3) {
            expr.nextDate(t, zone)!!.also { t = it }.toLong()
        }.joinToString(",")
    }

    @Test
    fun `matches cronosjs`() {
        mapOf(
            "00 12 * * 1" to "1699876800000,1700481600000,1701086400000",
            "* * * * * *" to "1699869541000,1699869542000,1699869543000",
            "*/5 3-4 * * 1,2" to "1699930800000,1699931100000,1699931400000",
            "0 0 L * *" to "1701302400000,1703980800000,1706659200000",
            "0 0 LW * *" to "1701302400000,1703808000000,1706659200000",
            "0 0 15W * *" to "1700006400000,1702598400000,1705276800000",
            "0 0 * * 5L" to "1700784000000,1703808000000,1706227200000",
            "0 0 * * 2#3" to "1700524800000,1702944000000,1705363200000",
            "@weekly" to "1700352000000,1700956800000,1701561600000",
            "0 22-2/2 * * *" to "1699912800000,1699920000000,1699927200000",
            "0 0 29 2 *" to "1709164800000,1835395200000,1961625600000",
            "0 0 0 1 jan mon 2030" to "1893456000000,1893974400000,1894579200000",
            "30 10 * * sun" to "1700389800000,1700994600000,1701599400000",
            "0 0 1-10/3 * *" to "1701388800000,1701648000000,1701907200000",
            "0 0 * * 7" to "1700352000000,1700956800000,1701561600000"
        ).forEach { (cron, expected) -> (cron to next3(cron)) shouldBe (cron to expected) }
    }

    @Test
    fun `uses the local offset`() {
        // 12:00 at UTC+2 is 10:00Z
        next3("00 12 * * 1", 120).split(",").first() shouldBe "1699869600000"
    }

    @Test
    fun `ends after the last year`() {
        CronExpression.parse("0 0 0 1 1 * 2020").nextDate(from, KnotengruenTimeZone.UTC) shouldBe null
    }

    @Test
    fun `never-matching expressions end (NODES1-1)`() {
        val never =
            listOf("0 0 31 2 *", "0 0 30 2 *", "0 0 31 4,6,9,11 *", "0 0 0 30 2 * 2030/7", "0 0 0 31 2 * 1970/1")
        never.forEach { cron ->
            (cron to CronExpression.parse(cron).nextDate(from, KnotengruenTimeZone.UTC)) shouldBe (cron to null)
        }
    }

    @Test
    fun `rejects invalid expressions like cronosjs`() {
        mapOf(
            "* *" to "Expression must have at least 5 fields, and no more than 7 fields",
            "0 0 32 * *" to "Field item out of valid value range",
            "0 0 * * 1#6" to "Field item nth of month (#) invalid",
            "0 0 5-2 * *" to
                "Field item range invalid, either value out of valid range or start greater than end in non wraparound field",
            "x * * * *" to "Field item invalid format"
        ).forEach { (cron, message) ->
            assertFailsWith<IllegalArgumentException> { CronExpression.parse(cron) }.message shouldBe
                message
        }
    }
}
