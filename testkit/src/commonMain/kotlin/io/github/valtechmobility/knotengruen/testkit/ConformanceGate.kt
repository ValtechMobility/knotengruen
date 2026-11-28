package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString

/** Why a conformance case was SKIP. */
enum class SkipReason(val label: String) {
    /** The flow uses node types not registered in this run (e.g. owned by another module). */
    MISSING_TYPES("missing node types"),

    /** The case `requires` something unavailable (e.g. `http-test-server`). */
    REQUIRES("requires"),

    /** A deferred feature: detected up front or a node threw `unsupported: <feature>`. */
    UNSUPPORTED("unsupported feature"),

    /** Excluded by the run's [SkipPolicy.exclusions]. */
    EXCLUDED("excluded"),
}

/** A deferred feature (docs/project/DECISIONS.md) whose cases are SKIP: [detect] finds them before running. */
class DeferredFeature(val name: String, val reason: String, val detect: (ConformanceFile) -> Boolean) {
    companion object {
        /** Same detection as `deferredFeatures` in tools/corpus/analyse.js. */
        private val JSONATA_PROPERTY =
            Regex(""""(?:[A-Za-z0-9]*[Tt]ype|vt|v2t|tot|fromt|pt|t|statusType|targetType)":"(?:jsonata|jsonata_exp)"""")

        /** JSONata expressions (deferred, docs/project/DECISIONS.md). */
        val JSONATA = DeferredFeature("jsonata", "JSONata is deferred (docs/project/DECISIONS.md)") {
            JSONATA_PROPERTY.containsMatchIn(KgJson.stringify(it.case.flow))
        }
    }
}

/**
 * The explicit, reasoned list of acceptable SKIPs of a conformance run (no silent skips). Everything not
 * allowed here is a violation in [ConformanceRunner.verify]:
 * - [ownTypes]: in a per-module run, cases may need node types of other modules (SKIP "missing node types") — but
 *   never one of [ownTypes], so a type that stops registering FAILs. `null` (a complete run): no missing types at all.
 * - [deferred]: deferred features; their cases are SKIP, and so is a node throwing `unsupported: <name>`.
 * - [requirements]: environment requirements (`requires`) whose absence is accepted, with the reason.
 * - [exclusions]: case keys (path below `conformance/cases` without `.case.json`) not run here, with the reason;
 *   a key that matches no case is a violation (stale entry).
 */
class SkipPolicy(
    val ownTypes: Set<String>?,
    val deferred: List<DeferredFeature> = listOf(DeferredFeature.JSONATA),
    val requirements: Map<String, String> = emptyMap(),
    val exclusions: Map<String, String> = emptyMap(),
) {
    /** Whether the SKIP [report] has a reason on this policy's list. */
    fun allows(report: CaseReport): Boolean = when (report.skipReason) {
        SkipReason.MISSING_TYPES -> ownTypes != null && report.skipSubjects.none { it in ownTypes }

        SkipReason.UNSUPPORTED -> report.skipSubjects.isNotEmpty() &&
            report.skipSubjects.all { s -> deferred.any { it.name == s } }

        SkipReason.REQUIRES -> report.skipSubjects.isNotEmpty() && report.skipSubjects.all { it in requirements }

        SkipReason.EXCLUDED -> report.skipSubjects.all { it in exclusions }

        null -> false
    }

    /** The exclusion (key to reason) matching [file], if any. */
    fun exclusionFor(file: ConformanceFile): Pair<String, String>? =
        exclusions.entries.firstOrNull { matches(it.key, file) }?.toPair()

    /** Exclusion keys that match none of [files]. */
    fun staleExclusions(files: List<ConformanceFile>): List<String> =
        exclusions.keys.filter { key -> files.none { matches(key, it) } }

    private fun matches(key: String, file: ConformanceFile): Boolean {
        val path = file.casePath.replace('\\', '/')
        return path == "$key.case.json" || path.endsWith("/$key.case.json")
    }

    companion object {
        /** For per-module runs: http request cases need the http(s) test server, which nodes-network provides. */
        val HTTP_CASES_ELSEWHERE: Map<String, String> = listOf("http-test-server", "https-test-server").associateWith {
            "http request cases run in nodes-network and conformance-tests (with the test server)"
        }

        /** All node types are registered: SKIP only for deferred features, listed requirements and exclusions. */
        fun complete(
            requirements: Map<String, String> = emptyMap(),
            exclusions: Map<String, String> = emptyMap(),
        ): SkipPolicy = SkipPolicy(null, requirements = requirements, exclusions = exclusions)

        /** A module's own run: cases needing other modules' types are SKIP, never one of [ownTypes]. */
        fun perModule(
            ownTypes: Set<String>,
            requirements: Map<String, String> = emptyMap(),
            exclusions: Map<String, String> = emptyMap(),
        ): SkipPolicy = SkipPolicy(ownTypes, requirements = requirements, exclusions = exclusions)
    }
}

/** Result of [ConformanceRunner.runGate] / [ConformanceRunner.verify]. */
class GateReport(val reports: List<CaseReport>, val violations: List<String>) {
    /** Per-case lines, totals and SKIP counts by reason. */
    fun summary(): String = ConformanceRunner.summary(reports)

    /** Prints the summary and fails with all violations (FAILs, unexpected SKIPs, stale exclusions). */
    fun assertOk() {
        println(summary())
        if (violations.isNotEmpty()) {
            throw AssertionError(
                "${violations.size} conformance gate violation(s):\n" + violations.joinToString("\n") +
                    "\n" + ConformanceRunner.totals(reports)
            )
        }
    }

    /** Number of cases with [status]. */
    fun count(status: CaseStatus): Int = reports.count { it.status == status }
}

/** True if the flow of [file] contains a node of one of [types]. */
fun ConformanceFile.usesAnyType(types: Set<String>): Boolean =
    case.flow.items.any { ((it as? KgObject)?.get("type") as? KgString)?.value in types }
