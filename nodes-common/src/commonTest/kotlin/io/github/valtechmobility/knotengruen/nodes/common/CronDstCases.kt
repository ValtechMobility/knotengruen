package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.kotest.matchers.shouldBe

/**
 * DST cases like cronosjs 1.7.1 with Node-RED's defaults (`skipRepeatedHour`, `missingHour: "insert"`): cron, start
 * (epoch ms), expected `CronosExpression.parse(cron).nextDate(...)` four times in TZ=Europe/Berlin (Node.js 22).
 * Used by `CronDstTest` (named zone, all platforms) and `CronDstJsTest` (Node.js, system zone).
 */
internal object CronDstCases {
    private val cases = listOf(
        Triple("30 2 * * *", 1774699200000, "1774746000000,1774830600000,1774917000000,1775003400000"),
        Triple("30 2 * * *", 1792843200000, "1792888200000,1792978200000,1793064600000,1793151000000"),
        Triple("0 2 * * *", 1774699200000, "1774746000000,1774828800000,1774915200000,1775001600000"),
        Triple("*/20 * * * *", 1774744200000, "1774744800000,1774746000000,1774747200000,1774748400000"),
        Triple("*/20 * * * *", 1792887000000, "1792887600000,1792888800000,1792893600000,1792894800000"),
        Triple("0 * * * *", 1792887000000, "1792893600000,1792897200000,1792900800000,1792904400000"),
        Triple("15 3 * * *", 1792843200000, "1792894500000,1792980900000,1793067300000,1793153700000"),
        Triple("0 0 2 * * *", 1774745999000, "1774746000000,1774828800000,1774915200000,1775001600000")
    )

    private fun next4(cron: String, from: Long, zone: KnotengruenTimeZone): String {
        val expr = CronExpression.parse(cron)
        var t = from.toDouble()
        return List(4) { expr.nextDate(t, zone)!!.also { t = it }.toLong() }.joinToString(",")
    }

    /** Asserts every case in [zone], which must be Europe/Berlin. */
    fun assertAll(zone: KnotengruenTimeZone) {
        cases.forEach { (cron, from, expected) -> (cron to next4(cron, from, zone)) shouldBe (cron to expected) }
    }
}
