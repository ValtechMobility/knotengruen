// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** A conformance run skips only for reasons on its explicit [SkipPolicy]. */
class SkipPolicyTest {
    private val golden = KgJson.parse("""{"messages":[],"errors":[]}""") as KgObject

    private fun file(path: String, flow: String, requires: String = "[]") =
        ConformanceFile(path, ConformanceCase.parse(path, """{"flow":$flow,"requires":$requires}"""), golden)

    private val passing = file("cases/own/ok.case.json", """[{"id":"s","type":"own"}]""")
    private val foreign = file("cases/other/x.case.json", """[{"id":"s","type":"own"},{"id":"i","type":"inject"}]""")
    private val ownMissing = file("cases/own/gone.case.json", """[{"id":"s","type":"gone"}]""")
    private val throwsUnsupported = file("cases/own/tls.case.json", """[{"id":"s","type":"tls"}]""")
    private val needsServer = file("cases/net/get.case.json", """[{"id":"s","type":"own"}]""", """["server"]""")
    private val jsonata = file(
        "cases/own/j.case.json",
        """[{"id":"s","type":"own","rules":[{"t":"set","p":"x","pt":"msg","to":"a","tot":"jsonata"}]}]"""
    )

    private val types = listOf(
        NodeType("own", "test/own") { object : KgNode(it) {} }
    )

    @Test
    fun `per-module run - other modules' types are an allowed skip, own types are not`() = runTest {
        val gate = ConformanceRunner.runGate(
            this,
            types,
            listOf(passing, foreign, ownMissing),
            SkipPolicy.perModule(setOf("own", "gone"))
        )
        gate.count(CaseStatus.PASS) shouldBe 1
        gate.count(CaseStatus.SKIP) shouldBe 2
        gate.violations.single() shouldContain "unexpected SKIP cases/own/gone.case.json"
        val error = assertFailsWith<AssertionError> { gate.assertOk() }
        error.message!! shouldContain "SKIP by reason: missing node types: 2"
    }

    @Test
    fun `complete run - any missing type is a violation`() = runTest {
        val gate = ConformanceRunner.runGate(this, types, listOf(passing, foreign), SkipPolicy.complete())
        gate.violations.single() shouldContain "cases/other/x.case.json"
    }

    @Test
    fun `unsupported features skip only when deferred, requirements only when listed`() = runTest {
        val gate = ConformanceRunner.runGate(this, types, listOf(needsServer, jsonata), SkipPolicy.complete())
        gate.reports.map { it.status } shouldBe listOf(CaseStatus.SKIP, CaseStatus.SKIP)
        gate.reports[1].detail!! shouldContain "deferred: jsonata"
        gate.violations.single() shouldContain "requires server" // not a listed requirement
        // a node throwing `unsupported: <feature>` out of the run: allowed only for deferred features
        fun thrown(feature: String) = CaseReport(
            throwsUnsupported,
            CaseStatus.SKIP,
            "unsupported: $feature",
            SkipReason.UNSUPPORTED,
            listOf(feature)
        )
        ConformanceRunner.verify(listOf(thrown("tls-config")), SkipPolicy.complete()).violations.size shouldBe 1
        ConformanceRunner.verify(listOf(thrown("jsonata")), SkipPolicy.complete()).violations.shouldBeEmpty()
        ConformanceRunner.verify(listOf(CaseReport(passing, CaseStatus.SKIP)), SkipPolicy.complete())
            .violations.size shouldBe 1 // a SKIP without reason is never allowed
        val listed = ConformanceRunner.runGate(
            this,
            types,
            listOf(needsServer, jsonata),
            SkipPolicy.complete(requirements = mapOf("server" to "no server in unit tests"))
        )
        listed.violations.shouldBeEmpty()
        listed.assertOk()
    }

    @Test
    fun `exclusions need a reason-bearing key that matches a case`() = runTest {
        val gate = ConformanceRunner.runGate(
            this,
            types,
            listOf(passing, ownMissing),
            SkipPolicy.perModule(
                setOf("own", "gone"),
                exclusions = mapOf("own/gone" to "covered elsewhere", "own/renamed" to "stale")
            )
        )
        gate.reports[1].skipReason shouldBe SkipReason.EXCLUDED
        gate.violations shouldBe listOf("stale exclusion (matches no case): own/renamed")
    }

    @Test
    fun `failures and missing goldens are violations`() = runTest {
        val noGolden = ConformanceFile(passing.casePath, passing.case, null)
        val gate = ConformanceRunner.runGate(this, types, listOf(noGolden), SkipPolicy.complete())
        gate.violations.single() shouldContain "no golden file"
    }
}
