// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** Allowlist entries that protect nothing fail the aggregate run. */
class AllowlistTest {
    private fun allowlist(json: String) = Allowlist(KgJson.parse(json) as KgObject)

    @Test
    fun `stale keys, unknown targets and missing reasons are problems`() {
        val list = allowlist(
            """{"a/ok":{"reason":"r","targets":["jvm","node"]},"a/gone":{"reason":"r"},
               "a/target":{"reason":"r","targets":["android"]},"a/noreason":{"followUp":"x"}}"""
        )
        list.problems(setOf("a/ok", "a/target", "a/noreason")) shouldBe listOf(
            "expected-failures.json: stale key a/gone (matches no case)",
            "expected-failures.json: a/target has unknown target android",
            "expected-failures.json: a/noreason has no reason"
        )
    }

    @Test
    fun `the committed allowlist only names existing cases`() {
        val cases = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
            .map { it.casePath.removePrefix(RepoPaths.conformanceCases + "/").removeSuffix(".case.json") }.toSet()
        Allowlist.load(RepoPaths.resolve("conformance/expected-failures.json")).problems(cases).shouldBeEmpty()
    }
}
