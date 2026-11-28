// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * Runs all conformance cases with the common node types. Cases that need node types of other modules are SKIP; any
 * other SKIP (one of [OWN_TYPES] not registering, an unlisted unsupported feature) or a missing golden fails (049).
 */
class ConformanceTest {
    @Test
    fun `the own-type list matches CommonNodes`() {
        assertEquals(OWN_TYPES, CommonNodes.types.map { it.type }.toSet())
    }

    @Test
    fun `conformance cases pass for the common nodes`() = runTest(timeout = 5.minutes) {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
        val policy = SkipPolicy.perModule(OWN_TYPES, requirements = SkipPolicy.HTTP_CASES_ELSEWHERE)
        ConformanceRunner.runGate(this, CommonNodes.types, files, policy, mode = MatchMode.LIBRARY_ERRORS).assertOk()
    }

    private companion object {
        /** The types this module registers (CommonNodes), spelled out so a type that stops registering fails. */
        val OWN_TYPES = setOf(
            "inject", "debug", "complete", "catch", "status", "link in", "link out", "link call", "comment",
            "junction", "global-config", "unknown"
        )
    }
}
