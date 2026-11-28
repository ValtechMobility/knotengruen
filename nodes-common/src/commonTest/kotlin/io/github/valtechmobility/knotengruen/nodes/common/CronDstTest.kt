// Kotlin/JS 2.0 rejects names with spaces (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import kotlin.test.Test

/**
 * DST handling like cronosjs 1.7.1 with a named zone ([CronDstCases]) on every platform (java.time on Android/JVM,
 * Intl on Node.js; the process zone on Node.js: `CronDstJsTest`).
 */
class CronDstTest {
    @Test
    fun `missing and repeated hours match cronosjs`() {
        CronDstCases.assertAll(KnotengruenTimeZone.of("Europe/Berlin"))
    }
}
