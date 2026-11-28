// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import io.kotest.matchers.collections.shouldNotBeEmpty
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes

/**
 * Runs the contrib conformance cases (`conformance/cases/contrib`, goldens from the real npm packages in the
 * reference runtime) with the contrib and common node types, in virtual time (`Date.now()` follows the scheduler).
 * They need no other module, so no SKIP is acceptable.
 */
class ConformanceTest {
    @Test
    fun `contrib conformance cases pass`() = runTest(timeout = 2.minutes) {
        val files = ConformanceRunner.loadCases(RepoPaths.resolve("conformance/cases/contrib"))
        files.shouldNotBeEmpty()
        val types = ContribNodes().types + CommonNodes.types
        ConformanceRunner.runGate(
            this,
            types,
            files,
            SkipPolicy.complete(),
            mode = MatchMode.LIBRARY_ERRORS,
            messages = ContribNodes().messages
        ).assertOk()
    }

    @Test
    fun `contrib conformance cases pass with the counter state in node context`() = runTest(timeout = 2.minutes) {
        val files = ConformanceRunner.loadCases(RepoPaths.resolve("conformance/cases/contrib"))
        val types = ContribNodes(counterStateInContext = true).types + CommonNodes.types
        ConformanceRunner.runGate(
            this,
            types,
            files,
            SkipPolicy.complete(),
            mode = MatchMode.LIBRARY_ERRORS,
            messages = ContribNodes().messages
        ).assertOk()
    }
}
