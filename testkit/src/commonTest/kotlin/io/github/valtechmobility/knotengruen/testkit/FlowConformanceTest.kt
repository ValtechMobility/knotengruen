// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.testkit

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * Flow-level conformance cases (`conformance/cases/core/flow`) that need only the pass-through junction stubs; cases
 * with real node types (e.g. `source-name`) run in conformance-tests.
 */
class FlowConformanceTest {
    @Test
    fun `flow cases match the reference goldens`() = runTest {
        val files = ConformanceRunner.loadCases("${RepoPaths.conformanceCases}/core/flow")
            .filter { it.casePath.endsWith("/config-loop-id-equals-type.case.json") }
        files.size shouldBe 1
        val gate = ConformanceRunner.runGate(this, PassThroughStub.types, files, SkipPolicy.complete())
        gate.assertOk()
        gate.count(CaseStatus.PASS) shouldBe files.size
    }
}
