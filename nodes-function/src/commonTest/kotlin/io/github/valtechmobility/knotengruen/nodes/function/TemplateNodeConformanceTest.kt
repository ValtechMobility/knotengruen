// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.testkit.CaseStatus
import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import io.github.valtechmobility.knotengruen.testkit.usesAnyType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** Runs every conformance case that uses the template node against the reference goldens. */
class TemplateNodeConformanceTest {
    @Test
    fun `conformance cases for template pass`() = runTest {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases).filter { it.usesAnyType(setOf("template")) }
        // In Node-RED, mustache output is sent from a Promise continuation (microtask) while plain output is sent
        // synchronously; when a case injects several messages in one tick this reorders the outputs. The runtime
        // (D8) has no microtask queue, so the template node sends without deferring (right for wire deliveries).
        val policy = SkipPolicy.perModule(
            FUNCTION_TYPES,
            exclusions = mapOf(
                "corpus/gaps/template/formats" to "output order depends on JS microtask scheduling (D8; " +
                    "allowlisted in conformance/expected-failures.json)"
            )
        )
        val gate = ConformanceRunner.runGate(this, FunctionNodes.types, files, policy, mode = MatchMode.LIBRARY_ERRORS)
        gate.assertOk()
        assertTrue(gate.count(CaseStatus.PASS) >= 5)
    }
}
