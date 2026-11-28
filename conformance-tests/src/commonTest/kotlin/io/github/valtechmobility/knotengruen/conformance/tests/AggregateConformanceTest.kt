// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.sequence.SequenceNodes
import io.github.valtechmobility.knotengruen.testkit.CaseReport
import io.github.valtechmobility.knotengruen.testkit.CaseStatus
import io.github.valtechmobility.knotengruen.testkit.ConformanceCase
import io.github.valtechmobility.knotengruen.testkit.ConformanceFile
import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.DeferredFeature
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import io.github.valtechmobility.knotengruen.testkit.SkipReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/** `jvm`, `android-host` or `node`. */
internal expect val TARGET: String

/** Outcome of a case in the aggregate run; [EXPECTED_FAILURE]/[UNEXPECTED_PASS] only for allowlisted cases. */
enum class Outcome { PASS, FAIL, SKIP, EXPECTED_FAILURE, UNEXPECTED_PASS }

class CaseResult(val case: String, val outcome: Outcome, val detail: String?)

/**
 * Runs every conformance case with ALL node modules registered (no stand-ins) and compares it with its golden.
 * `http request` cases talk to `tools/corpus/http-test-server.js`, started by Gradle (see build.gradle.kts).
 * Known deviations are listed in `conformance/expected-failures.json` and reported as expected failures; an
 * allowlisted case that passes fails the test so the allowlist stays accurate. Writes
 * `build/conformance-summary/<target>.json`.
 */
class AggregateConformanceTest {
    private val coreTypes = CommonNodes.types + FunctionNodes.types + SequenceNodes.types + NetworkNodes.types

    @Test
    fun `all conformance cases match the reference`() = runTest(timeout = 10.minutes) {
        // contrib throttle (time mode) reads Date.now(): the runtime clock of NodeTestHelper follows virtual time
        val types = coreTypes + ContribNodes().types
        // contrib texts come from their catalogs (D48); core texts stay keys like in the JS test helper
        val messages = ContribNodes().messages
        val casesDir = RepoPaths.conformanceCases
        val allowlist = Allowlist.load(RepoPaths.resolve("conformance/expected-failures.json"))
        val server = KgJson.parse(
            read(RepoPaths.requiredEnvironment("KNOTENGRUEN_CONFORMANCE_SERVER_FILE"))
        ) as KgObject
        val files = ConformanceRunner.loadCases(casesDir)
        assertTrue(files.isNotEmpty(), "no cases under $casesDir")
        // stale allowlist keys / unknown targets fail the run (DIST-2)
        val allowlistProblems = allowlist.problems(files.map { caseKey(it) }.toSet())

        val results = mutableListOf<Pair<ConformanceFile, CaseReport>>()
        val jsonata = DeferredFeature.JSONATA
        val (deferred, runnable) = files.partition { jsonata.detect(it) }
        deferred.forEach {
            results += it to CaseReport(
                it,
                CaseStatus.SKIP,
                "uses JSONata (deferred, docs/project/DECISIONS.md)",
                SkipReason.UNSUPPORTED,
                listOf(jsonata.name)
            )
        }
        val (http, plain) = runnable.partition { usesHttpRequest(it) }

        // in virtual time
        results += plain.zip(
            ConformanceRunner.runAll(this, types, plain, mode = MatchMode.LIBRARY_ERRORS, messages = messages)
        )

        if (server["available"] == KgBool(true)) {
            val httpPort = (server["http"] as KgNumber).value.toInt()
            val httpsPort = (server["https"] as KgNumber).value.toInt()
            val rewritten = http.map { it.withPorts(httpPort, httpsPort) }
            // steps/timeouts in wall-clock time: the network does not advance virtual time
            val reports = withContext(Dispatchers.Default) {
                warmUp(this@runTest, types, httpPort, httpsPort)
                ConformanceRunner.runAll(
                    this@runTest,
                    types,
                    rewritten,
                    available = setOf("http-test-server", "https-test-server"),
                    mode = MatchMode.LIBRARY_ERRORS,
                    messages = messages
                )
            }
            results += http.zip(reports)
        } else {
            // the gate must not pass without having run the http cases (DIST-2)
            val reason = (server["reason"] as? KgString)?.value ?: "http-test-server unavailable"
            results += http.map { it to CaseReport(it, CaseStatus.FAIL, "http test server unavailable: $reason") }
        }

        // all node modules are registered: SKIP only for deferred features (MODEL-9)
        val skipViolations = ConformanceRunner.skipViolations(results.map { it.second }, SkipPolicy.complete())
        val classified = results.map { (file, report) -> classify(file, report, allowlist) }.sortedBy { it.case }
        writeSummary(classified)
        println(text(classified))
        println(ConformanceRunner.totals(results.map { it.second }))
        val bad = classified.filter { it.outcome == Outcome.FAIL || it.outcome == Outcome.UNEXPECTED_PASS }
            .map { "${it.outcome} ${it.case}: ${it.detail}" } + skipViolations + allowlistProblems
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    /**
     * Engine start-up and the first TLS handshake are slow: keeps them out of the cases' timeouts (the order of the
     * outputs does not depend on timing, the http cases wait for each response with `awaitCount`).
     */
    private suspend fun warmUp(scope: TestScope, types: List<NodeType>, httpPort: Int, httpsPort: Int) {
        val flow = """[
            {"id":"r1","type":"http request","method":"GET","ret":"txt","url":"http://127.0.0.1:$httpPort/text","wires":[["h"]]},
            {"id":"r2","type":"http request","method":"GET","ret":"txt","url":"https://127.0.0.1:$httpsPort/text","wires":[["h"]]},
            {"id":"r3","type":"http request","method":"GET","ret":"txt","paytoqs":"body","url":"http://127.0.0.1:$httpPort/echo","wires":[["h"]]},
            {"id":"h","type":"helper"}]"""
        // r3: GET with a body uses a separate client (CIO fallback, see nodes-network HttpTransport.kt)
        val steps = """[{"receive":"r1"},{"receive":"r2"},{"receive":"r3","msg":{"payload":"x"}}]"""
        val case = ConformanceCase.parse(
            "warm-up",
            """{"flow":$flow,"steps":$steps,"expectCount":3,"timeoutMs":10000}"""
        )
        ConformanceRunner.run(scope, types, case)
    }

    private fun classify(file: ConformanceFile, report: CaseReport, allowlist: Allowlist): CaseResult {
        val key = caseKey(file)
        val expected = allowlist.reasonFor(key, TARGET)
        val outcome = when {
            report.status == CaseStatus.SKIP -> Outcome.SKIP
            expected == null -> if (report.status == CaseStatus.PASS) Outcome.PASS else Outcome.FAIL
            report.status == CaseStatus.FAIL -> Outcome.EXPECTED_FAILURE
            else -> Outcome.UNEXPECTED_PASS
        }
        val detail = when (outcome) {
            Outcome.EXPECTED_FAILURE -> "$expected | ${report.detail}"
            Outcome.UNEXPECTED_PASS -> "allowlisted ($expected) but passes: remove it from expected-failures.json"
            else -> report.detail
        }
        return CaseResult(key, outcome, detail)
    }

    private fun caseKey(file: ConformanceFile) = file.casePath.replace('\\', '/')
        .removePrefix(RepoPaths.conformanceCases).removePrefix("/").removeSuffix(".case.json")

    private fun usesHttpRequest(file: ConformanceFile) =
        file.case.flow.items.any { (it as? KgObject)?.get("type") == KgString("http request") }

    private fun ConformanceFile.withPorts(http: Int, https: Int): ConformanceFile {
        fun rewrite(o: KgObject) = KgJson.parse(
            KgJson.stringify(
                o
            ).replace("127.0.0.1:18321", "127.0.0.1:$http").replace("127.0.0.1:18322", "127.0.0.1:$https")
        ) as KgObject
        return ConformanceFile(casePath, ConformanceCase(case.name, rewrite(case.json)), golden?.let(::rewrite))
    }

    private fun writeSummary(results: List<CaseResult>) {
        val totals = KgObject()
        Outcome.entries.forEach { o -> totals[o.name] = KgNumber(results.count { it.outcome == o }.toDouble()) }
        val cases = KgArray()
        results.forEach { r ->
            cases.items += KgObject().also {
                it["case"] = KgString(r.case)
                it["outcome"] = KgString(r.outcome.name)
                r.detail?.let { d -> it["detail"] = KgString(d) }
            }
        }
        val summary = KgObject().also {
            it["target"] = KgString(TARGET)
            it["totals"] = totals
            it["cases"] = cases
        }
        val dir = RepoPaths.requiredEnvironment("KNOTENGRUEN_CONFORMANCE_SUMMARY_DIR")
        SystemFileSystem.createDirectories(Path(dir))
        SystemFileSystem.sink(Path(dir, "$TARGET.json")).buffered().use {
            it.writeString(KgJson.stringify(summary))
        }
    }

    private fun text(results: List<CaseResult>) = buildString {
        results.forEach { r ->
            append(r.outcome).append(' ').append(r.case)
            r.detail?.let { append(" — ").append(it.lineSequence().first().take(300)) }
            append('\n')
        }
        append("[$TARGET] ")
        Outcome.entries.forEach { o -> append(o).append(": ").append(results.count { it.outcome == o }).append("  ") }
    }
}

/**
 * `conformance/expected-failures.json`: `{"<case path below conformance/cases, without .case.json>":
 * {"reason": "...", "followUp": "...", "targets": ["jvm", "android-host", "node"]}}` (`targets` optional = all).
 */
internal class Allowlist(private val entries: KgObject) {
    /** Entries that protect nothing: keys matching none of [caseKeys], unknown `targets`, missing reasons. */
    fun problems(caseKeys: Set<String>): List<String> = entries.keys().flatMap { key ->
        val entry = entries[key] as? KgObject ?: return@flatMap listOf("expected-failures.json: $key is not an object")
        val targets = (entry["targets"] as? KgArray)?.items?.map { (it as? KgString)?.value }.orEmpty()
        listOfNotNull(
            "expected-failures.json: stale key $key (matches no case)".takeIf { key !in caseKeys },
            "expected-failures.json: $key has no reason".takeIf { entry["reason"] !is KgString }
        ) + targets.filter { it !in TARGETS }.map { "expected-failures.json: $key has unknown target $it" }
    }

    fun reasonFor(case: String, target: String): String? {
        val entry = entries[case] as? KgObject ?: return null
        val targets = (entry["targets"] as? KgArray)?.items?.map { (it as KgString).value }
        if (targets != null && target !in targets) return null
        return (entry["reason"] as? KgString)?.value ?: error("expected-failures.json: $case has no reason")
    }

    companion object {
        fun load(path: String) = Allowlist(KgJson.parse(read(path)) as KgObject)
    }
}

/** The values of `TARGET` on the three test targets. */
internal val TARGETS = setOf("jvm", "android-host", "node")

internal fun read(path: String): String = SystemFileSystem.source(Path(path)).buffered().use { it.readString() }
