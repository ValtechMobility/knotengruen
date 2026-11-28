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

/**
 * Runs every conformance case that uses delay, trigger or rbe against the reference goldens. The function node types
 * plus stand-ins for `complete`/`catch` are available; cases needing other types (inject, split, subflows…) are
 * SKIP, as are JSONata cases (deferred); any other SKIP fails (049).
 */
class DelayTriggerFilterConformanceTest {
    @Test
    fun `conformance cases for delay, trigger and rbe pass`() = runTest {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
            .filter { it.usesAnyType(setOf("delay", "trigger", "rbe")) }
        val types = FunctionNodes.types + ForwardingNodes.complete + ForwardingNodes.catch
        val policy = SkipPolicy.perModule(FUNCTION_TYPES + setOf("complete", "catch"))
        ConformanceRunner.runGate(this, types, files, policy, mode = MatchMode.LIBRARY_ERRORS).assertOk()
    }

    @Test
    fun `conformance cases for rbe pass with the filter state in node context`() = runTest {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases).filter { it.usesAnyType(setOf("rbe")) }
        val types = FunctionNodes(filterStateInContext = true).types + ForwardingNodes.complete + ForwardingNodes.catch
        val policy = SkipPolicy.perModule(FUNCTION_TYPES + setOf("complete", "catch"))
        ConformanceRunner.runGate(this, types, files, policy, mode = MatchMode.LIBRARY_ERRORS).assertOk()
    }
}
