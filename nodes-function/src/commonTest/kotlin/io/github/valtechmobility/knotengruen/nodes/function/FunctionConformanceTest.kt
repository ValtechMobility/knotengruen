// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import io.github.valtechmobility.knotengruen.testkit.usesAnyType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The types nodes-function registers (FunctionNodes), spelled out so a type that stops registering fails (049). */
internal val FUNCTION_TYPES = setOf("switch", "change", "range", "template", "delay", "trigger", "rbe")

/** Runs every conformance case that uses switch, change or range against the reference goldens. */
class FunctionConformanceTest {
    @Test
    fun `the own-type list matches FunctionNodes`() {
        assertEquals(FUNCTION_TYPES, FunctionNodes.types.map { it.type }.toSet())
    }

    @Test
    fun `conformance cases for switch, change and range pass`() = runTest {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
            .filter { it.usesAnyType(setOf("switch", "change", "range")) }
        // JSONata cases are SKIP (deferred), cases needing other modules' types too; anything else must PASS
        val policy = SkipPolicy.perModule(FUNCTION_TYPES, requirements = SkipPolicy.HTTP_CASES_ELSEWHERE)
        val gate = ConformanceRunner.runGate(this, FunctionNodes.types, files, policy, mode = MatchMode.LIBRARY_ERRORS)
        gate.assertOk()
    }
}
