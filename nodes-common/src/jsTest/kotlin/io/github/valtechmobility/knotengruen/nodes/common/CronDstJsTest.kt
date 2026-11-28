// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import kotlin.test.Test

/**
 * Time zones on Node.js (COMPATIBILITY "Time zones"): the system zone (`TZ` / the OS setting, via JS `Date`) has full
 * DST rules — the zone inject crontabs and date formats use, like Node-RED. Named zones: `CronDstTest` (Intl).
 */
class CronDstJsTest {
    @Test
    fun `the system zone has DST rules, crontabs match cronosjs`() {
        val env: dynamic = js("process.env")
        val previous: dynamic = env.TZ
        env.TZ = "Europe/Berlin"
        try {
            CronDstCases.assertAll(KnotengruenTimeZone.systemDefault())
        } finally {
            if (previous == null) js("delete process.env.TZ") else env.TZ = previous
        }
    }
}
