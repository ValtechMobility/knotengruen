// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import io.github.valtechmobility.knotengruen.testkit.usesAnyType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Runs every conformance case that uses split/join/sort/batch against its reference golden. Cases needing other
 * modules' types or JSONata (deferred) are SKIP; any other SKIP, a FAIL or a missing golden fails (049).
 */
class ConformanceTest {
    private val ownTypes = setOf("split", "join", "sort", "batch")

    @Test
    fun `the own-type list matches SequenceNodes`() {
        assertEquals(ownTypes, SequenceNodes.types.map { it.type }.toSet())
    }

    @Test
    fun `sequence conformance cases match the reference`() = runTest {
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases).filter { it.usesAnyType(ownTypes) }
        val policy = SkipPolicy.perModule(ownTypes, requirements = SkipPolicy.HTTP_CASES_ELSEWHERE)
        ConformanceRunner.runGate(this, SequenceNodes.types, files, policy, mode = MatchMode.LIBRARY_ERRORS).assertOk()
    }
}
