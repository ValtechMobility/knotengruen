// detekt: golden.js comparison rules; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")
@file:OptIn(InternalKnotengruenApi::class, ExperimentalCoroutinesApi::class)

package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readString
import kotlin.random.Random

/**
 * One conformance case (`*.case.json`, format documented in `tools/reference/golden.js`); unknown fields are ignored.
 */
class ConformanceCase(val name: String, val json: KgObject) {
    val flow: KgArray get() = json["flow"] as KgArray
    val credentials: KgObject get() = json["credentials"] as? KgObject ?: KgObject()
    val steps: List<KgObject> get() = (json["steps"] as? KgArray)?.items?.map { it as KgObject } ?: emptyList()
    val expectCount: Int? get() = (json["expectCount"] as? KgNumber)?.value?.toInt()
    val timeoutMs: Long get() = (json["timeoutMs"] as? KgNumber)?.value?.toLong() ?: DEFAULT_TIMEOUT_MS

    /** Runtime settings of the case (`settings`; merged with the defaults like the JS helper). */
    val settings: KgObject get() = json["settings"] as? KgObject ?: KgObject()

    /** Fixed start of the runtime clock in epoch ms (`now`); the clock then follows virtual time. */
    val now: Long? get() = (json["now"] as? KgNumber)?.value?.toLong()

    /** Whether the fixed `now` moves on with (virtual) time (`nowAdvances`). */
    val nowAdvances: Boolean get() = json["nowAdvances"] == KgBool(true)

    /** Local time zone of the case (`timeZone`, an IANA id); default: the system's. */
    val timeZone: String? get() = (json["timeZone"] as? KgString)?.value

    /** Whether the result also holds the debug sidebar messages (`captureDebug`). */
    val captureDebug: Boolean get() = json["captureDebug"] == KgBool(true)

    /** Environment requirements (`requires`: a string or an array of strings), e.g. `http-test-server`. */
    val requires: List<String>
        get() = when (val r = json["requires"]) {
            is KgString -> listOf(r.value)
            is KgArray -> r.items.mapNotNull { (it as? KgString)?.value }
            else -> emptyList()
        }

    /** The case's `name` field, or the file name. */
    val title: String get() = (json["name"] as? KgString)?.value ?: name

    companion object {
        fun parse(name: String, text: String) = ConformanceCase(name, KgJson.parse(text) as KgObject)
    }
}

/** A case file with its golden file (null if the golden has not been generated yet). */
class ConformanceFile(val casePath: String, val case: ConformanceCase, val golden: KgObject?)

/**
 * Runs conformance cases against the KMP runtime and compares them with the reference goldens.
 * Produces `{messages: [{node, msg}], errors: [{node, error}]}` exactly like `golden.js`.
 * Use [runAll] for a pass/fail/skip report over many cases, [assertMatches] for a single case.
 *
 * Node tasks plug in by passing their node types:
 * ```
 * @Test fun conformance() = runTest {
 *     ConformanceRunner.loadCases("$CASES_DIR/function/switch").forEach { file ->
 *         ConformanceRunner.assertMatches(this, listOf(SwitchNode.type), file)
 *     }
 * }
 * ```
 */
object ConformanceRunner {
    /**
     * Runs [case] with node [types] (the `helper` type is added automatically). Texts of namespaces in [messages]
     * (node module catalogs, D48) are translated; other keys stay keys like in the JS test helper.
     */
    // the close error is rethrown only when the case itself did not fail (otherwise it is attached as suppressed)
    @Suppress("ThrowingExceptionFromFinally")
    suspend fun run(
        scope: TestScope,
        types: List<NodeType>,
        case: ConformanceCase,
        messages: List<MessageCatalog> = emptyList(),
    ): KgObject {
        // resolved before the temporary directory exists: an invalid zone id must not leak it
        val timeZone = case.timeZone?.let { KnotengruenTimeZone.of(it) } ?: KnotengruenTimeZone.systemDefault()
        // "<tmp>" in the settings: a fresh temporary directory (e.g. a localfilesystem context store), removed after
        val tmp = if (KgJson.stringify(case.settings).contains(TMP_PLACEHOLDER)) createTempDirectory() else null
        val settings = tmp?.let { dir ->
            KgJson.parse(KgJson.stringify(case.settings).replace(TMP_PLACEHOLDER, dir.toString().replace('\\', '/')))
                as KgObject
        } ?: case.settings
        val helper = NodeTestHelper(
            scope,
            settings = settings,
            messages = messages,
            clock = clockOf(case, scope),
            timeZone = timeZone
        )
        var failure: Throwable? = null
        try {
            return runLoaded(helper, types, case)
        } catch (e: Throwable) {
            failure = e
            throw e
        } finally {
            // also when loading or a step fails (MODEL-10), and even if the test is being cancelled; a close error
            // must not hide the case's own failure
            try {
                withContext(NonCancellable) { helper.unload() }
            } catch (e: Throwable) {
                failure?.addSuppressed(e) ?: throw e
            } finally {
                tmp?.let { runCatching { deleteRecursively(it) } }
            }
        }
    }

    private suspend fun runLoaded(helper: NodeTestHelper, types: List<NodeType>, case: ConformanceCase): KgObject {
        val messages = KgArray()
        val errors = KgArray()
        val debug = KgArray()
        val finished = CompletableDeferred<Unit>()
        // captured messages so far, for `awaitCount` steps (callbacks may run on other threads in wall-clock cases)
        val captured = MutableStateFlow(0)
        helper.load(types, case.flow, case.credentials)
        if (case.captureDebug) {
            // node debug messages only, like golden.js (forwarded log records carry a level)
            helper.runtime.comms.subscribe {
                if (it.topic == "debug" && (it.data as? KgObject)?.containsKey("level") != true) {
                    debug.items += stripDebug(it.data)
                }
            }
        }
        // capture on every helper node instance once (a redeploy creates new instances of changed nodes)
        val watched = mutableListOf<HelperNode>()
        fun watch(flow: KgArray) {
            flow.items.map { it as KgObject }.filter { it["type"] == KgString("helper") }.forEach { n ->
                val id = (n["id"] as KgString).value
                val node = helper.getNode(id) as? HelperNode ?: return@forEach
                if (watched.any { it === node }) return@forEach
                watched += node
                node.onMessage { msg ->
                    messages.items += KgObject().also {
                        it["node"] = KgString(id)
                        it["msg"] = strip(msg)
                    }
                    captured.update { it + 1 }
                    if (case.expectCount != null && messages.size >= case.expectCount!!) finished.complete(Unit)
                }
            }
        }
        watch(case.flow)
        withTimeoutOrNull(case.timeoutMs) {
            for (step in case.steps) {
                (step["waitMs"] as? KgNumber)?.let { delay(it.value.toLong()) }
                // Order independent asynchronous outputs (e.g. http requests) by their arrival, not by a
                // wall-clock gap that a slow round trip can exceed
                (step["awaitCount"] as? KgNumber)?.let { n -> captured.first { it >= n.value.toInt() } }
                (step["deploy"] as? KgArray)?.let { flow ->
                    val type = (step["deployType"] as? KgString)?.value ?: "full"
                    val deployType = DeployType.entries.firstOrNull { it.name.equals(type, ignoreCase = true) }
                        ?: error("conformance step: unknown deployType $type")
                    // like the JS helper's setFlows: credentials default to {}
                    val credentials = KgJson.stringify(step["credentials"] as? KgObject ?: KgObject())
                    helper.setFlows(KgJson.stringify(flow), deployType, credentials)
                    watch(flow)
                }
                (step["receive"] as? KgString)?.let { id ->
                    val node = helper.getNode(id.value) ?: error("conformance step: unknown node ${id.value}")
                    node.receive(step["msg"] as? KgObject ?: KgObject())
                }
            }
            finished.await()
        }
        yield()
        // node.error calls of non-helper nodes, in call order (the reference spies on Node.prototype.error)
        val nonHelpers = (listOf(case.flow) + case.steps.mapNotNull { it["deploy"] as? KgArray })
            .flatMap { flow -> flow.items.map { it as KgObject } }
            .filter { it["type"] != KgString("helper") && it["type"] != KgString("tab") }
            .map { (it["id"] as KgString).value }.toSet()
        helper.errorCalls.filter { it.first in nonHelpers }.forEach { (id, call) ->
            errors.items += KgObject().also {
                it["node"] = KgString(id)
                it["error"] = KgString(call.message)
            }
        }
        // snapshot: capture ends with the case, before the runtime stops. Nodes may still emit while closing (e.g. the
        // http request node's `status({})`, which reaches a status node); whether that arrives before the helper
        // closes is a race, and the reference goldens do not contain it
        return KgObject().also {
            it["messages"] = KgArray(messages.items.toMutableList())
            it["errors"] = errors
            if (case.captureDebug) it["debug"] = KgArray(debug.items.toMutableList())
        }
    }

    /**
     * A debug sidebar message as `golden.js` records it: JSON round trip; a non-string encoded `msg` is parsed and its
     * top-level `_msgid` removed.
     */
    internal fun stripDebug(data: KgValue): KgValue {
        val copy = KgJson.parse(KgJson.stringify(data))
        if (copy !is KgObject) return copy
        val encoded = copy["msg"] as? KgString ?: return copy
        if ((copy["format"] as? KgString)?.value?.startsWith("string") == true) return copy
        val parsed = runCatching { KgJson.parse(encoded.value) }.getOrNull() ?: return copy
        (parsed as? KgObject)?.remove("_msgid")
        copy["msg"] = parsed
        return copy
    }

    /** Runs [file] and fails with a readable diff if the result differs from its golden (see [compare]). */
    suspend fun assertMatches(
        scope: TestScope,
        types: List<NodeType>,
        file: ConformanceFile,
        mode: MatchMode = MatchMode.STRICT,
        messages: List<MessageCatalog> = emptyList(),
    ) {
        val golden = file.golden ?: throw AssertionError("${file.casePath}: no golden file")
        expectCountProblem(file)?.let { throw AssertionError("${file.casePath} (${file.case.name}): $it") }
        val actual = run(scope, types, file.case, messages)
        compare(golden, actual, mode)?.let { throw AssertionError("${file.casePath} (${file.case.name}): $it") }
    }

    /**
     * A problem of [file]'s case data, or null: an `expectCount` below the golden's message count. `golden.js` finishes
     * one tick after the `expectCount`-th message (`setImmediate`), so outputs of the same tick are in the golden; this
     * runner snapshots as soon as the count is reached, possibly on another thread, so the result would depend on
     * timing. [runAll], [runGate] and [assertMatches] check it before a case runs or is skipped. Errors and
     * debug output of that same tick have the same race; the cases avoid it (`expectCount` equals the golden's message
     * count, debug cases end with a sentinel message).
     */
    fun expectCountProblem(file: ConformanceFile): String? {
        val expected = file.case.expectCount ?: return null
        val golden = (file.golden?.get("messages") as? KgArray)?.size ?: return null
        return if (expected < golden) {
            "expectCount $expected is below the golden's $golden message(s): the result would depend on timing"
        } else {
            null
        }
    }

    /**
     * Runs every case of [files] and reports pass/fail/skip per case. A case is SKIP (with a [SkipReason]) when it
     * `requires` something not in [available] (e.g. `http-test-server`), uses node types not in [types], or a node
     * throws [UnsupportedFeatureException]; whether that skip is acceptable is decided by a [SkipPolicy] (see
     * [runGate], [skipViolations]). A case without golden FAILs.
     */
    suspend fun runAll(
        scope: TestScope,
        types: List<NodeType>,
        files: List<ConformanceFile>,
        available: Set<String> = emptySet(),
        mode: MatchMode = MatchMode.STRICT,
        messages: List<MessageCatalog> = emptyList(),
    ): List<CaseReport> = files.map { file ->
        val requires = file.case.requires.filter { it !in available }
        val caseProblem = expectCountProblem(file)
        when {
            file.golden == null -> CaseReport(file, CaseStatus.FAIL, "no golden file")

            caseProblem != null -> CaseReport(file, CaseStatus.FAIL, caseProblem)

            requires.isNotEmpty() ->
                CaseReport(file, CaseStatus.SKIP, "requires ${requires.joinToString()}", SkipReason.REQUIRES, requires)

            else -> try {
                val diff = compare(file.golden, run(scope, types, file.case, messages), mode)
                if (diff == null) CaseReport(file, CaseStatus.PASS) else CaseReport(file, CaseStatus.FAIL, diff)
            } catch (e: MissingTypesException) {
                CaseReport(file, CaseStatus.SKIP, e.message ?: "missing types", SkipReason.MISSING_TYPES, e.types)
            } catch (e: UnsupportedFeatureException) {
                val feature = (e.message ?: "").removePrefix("unsupported: ")
                CaseReport(file, CaseStatus.SKIP, e.message ?: "unsupported", SkipReason.UNSUPPORTED, listOf(feature))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CaseReport(file, CaseStatus.FAIL, "exception: $e")
            }
        }
    }

    /**
     * Runs [files] under [policy]: a case with an [expectCountProblem] FAILs, cases matched by a [SkipPolicy.deferred]
     * feature or an exclusion are SKIP without running, the rest go through [runAll]. The returned [GateReport] lists
     * every FAIL, every SKIP the policy does not allow and every exclusion that matches no case; [GateReport.assertOk]
     * fails the test on any of them.
     */
    suspend fun runGate(
        scope: TestScope,
        types: List<NodeType>,
        files: List<ConformanceFile>,
        policy: SkipPolicy,
        available: Set<String> = emptySet(),
        mode: MatchMode = MatchMode.STRICT,
        messages: List<MessageCatalog> = emptyList(),
    ): GateReport {
        val preSkipped = mutableMapOf<ConformanceFile, CaseReport>()
        files.forEach { file ->
            // racy case data fails even when the case would be excluded or deferred
            expectCountProblem(file)?.let { problem ->
                preSkipped[file] = CaseReport(file, CaseStatus.FAIL, problem)
                return@forEach
            }
            policy.exclusionFor(file)?.let { (key, reason) ->
                preSkipped[file] =
                    CaseReport(file, CaseStatus.SKIP, "excluded: $reason", SkipReason.EXCLUDED, listOf(key))
                return@forEach
            }
            policy.deferred.firstOrNull { it.detect(file) }?.let { feature ->
                preSkipped[file] = CaseReport(
                    file,
                    CaseStatus.SKIP,
                    "deferred: ${feature.name} (${feature.reason})",
                    SkipReason.UNSUPPORTED,
                    listOf(feature.name)
                )
            }
        }
        val toRun = files.filter { it !in preSkipped }
        val ran = runAll(scope, types, toRun, available, mode, messages).associateBy { it.file }
        val reports = files.map { preSkipped[it] ?: ran.getValue(it) }
        return verify(reports, policy, files)
    }

    /**
     * Checks [reports] against [policy]: FAILs, SKIPs whose reason the policy does not allow, and exclusions that
     * match none of [files] (stale entries) are violations.
     */
    fun verify(reports: List<CaseReport>, policy: SkipPolicy, files: List<ConformanceFile> = reports.map { it.file }) =
        GateReport(
            reports,
            reports.filter { it.status == CaseStatus.FAIL }.map { "FAIL ${it.file.casePath}: ${it.detail}" } +
                skipViolations(reports, policy) +
                policy.staleExclusions(files).map { "stale exclusion (matches no case): $it" }
        )

    /** The SKIPs among [reports] that [policy] does not allow, as readable lines. */
    fun skipViolations(reports: List<CaseReport>, policy: SkipPolicy): List<String> =
        reports.filter { it.status == CaseStatus.SKIP && !policy.allows(it) }
            .map { "unexpected SKIP ${it.file.casePath}: ${it.detail}" }

    /** One line per case plus totals, for test output. */
    fun summary(reports: List<CaseReport>): String = buildString {
        reports.forEach {
            append(it.status).append(' ').append(it.file.casePath).append(
                it.detail?.let { d ->
                    " — ${d.lineSequence().first()}"
                } ?: ""
            ).append('\n')
        }
        append(totals(reports))
    }

    /** `PASS: n  FAIL: n  SKIP: n` plus SKIP counts by reason, e.g. `SKIP by reason: missing node types: 3`. */
    fun totals(reports: List<CaseReport>): String = buildString {
        CaseStatus.entries.forEach { s -> append(s).append(": ").append(reports.count { it.status == s }).append("  ") }
        val byReason = reports.filter { it.status == CaseStatus.SKIP }.groupingBy { it.skipReason }.eachCount()
        if (byReason.isNotEmpty()) {
            append("\nSKIP by reason: ")
            append(byReason.entries.joinToString(", ") { (r, n) -> "${r?.label ?: "unspecified"}: $n" })
        }
    }

    /**
     * Null if [expected] and [actual] match, otherwise a description of the difference. Before comparing,
     * `_msgid` is removed at any depth, `msg.error.stack` is removed and `parts.id` values are renamed
     * consistently by first appearance (they are random). [MatchMode.LIBRARY_ERRORS] keeps error texts exact, except a
     * trailing part that the golden shows to come from a
     * third-party library (see [libraryErrorPrefix]): there the actual text needs the same prefix and any detail (D26).
     */
    fun compare(expected: KgObject, actual: KgObject, mode: MatchMode = MatchMode.STRICT): String? {
        val e = normalise(expected)
        val a = normalise(actual)
        if (mode == MatchMode.LIBRARY_ERRORS) acceptLibraryErrorTexts(e as KgObject, a as KgObject)
        if (e.deepEquals(a)) return null
        return "expected ${KgJson.stringify(e)}\n but was ${KgJson.stringify(a)}"
    }

    /** Reads all `*.case.json` files below [dir] (or the single case file [dir]) with their goldens, sorted by path. */
    fun loadCases(dir: String): List<ConformanceFile> {
        val root = Path(dir)
        val files = mutableListOf<Path>()
        fun walk(p: Path) {
            val meta = SystemFileSystem.metadataOrNull(p) ?: return
            if (meta.isDirectory) {
                SystemFileSystem.list(p).forEach { walk(it) }
            } else if (p.name.endsWith(".case.json")) {
                files += p
            }
        }
        walk(root)
        return files.sortedBy { it.toString() }.map { p ->
            val goldenPath = Path(p.toString().removeSuffix(".case.json") + ".golden.json")
            val golden = if (SystemFileSystem.exists(goldenPath)) KgJson.parse(read(goldenPath)) as KgObject else null
            ConformanceFile(p.toString(), ConformanceCase.parse(p.name.removeSuffix(".case.json"), read(p)), golden)
        }
    }

    private fun read(p: Path): String = SystemFileSystem.source(p).buffered().use { it.readString() }

    /**
     * `now` without `nowAdvances` is a fixed clock like golden.js's frozen Date; otherwise a clock following virtual
     * time (the scheduler's time goes on across cases: it reads `now` at the start of this case).
     */
    private fun clockOf(case: ConformanceCase, scope: TestScope): KnotengruenClock {
        val now = case.now
        if (now != null && !case.nowAdvances) return KnotengruenClock { now }
        return scope.testScheduler.asKnotengruenClock(
            (now ?: KnotengruenClock.System.nowMillis()) - scope.testScheduler.currentTime
        )
    }

    private fun createTempDirectory(): Path =
        Path(SystemTemporaryDirectory, "kg-conformance-" + Random.nextLong().toULong().toString(RADIX_36)).also {
            SystemFileSystem.createDirectories(it)
        }

    private fun deleteRecursively(p: Path) {
        if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) {
            SystemFileSystem.list(p).forEach(::deleteRecursively)
        }
        SystemFileSystem.delete(p, mustExist = false)
    }

    /** JSON round trip (like `JSON.parse(JSON.stringify(msg))`) without `_msgid`. */
    internal fun strip(msg: KgObject): KgValue {
        val copy = KgJson.parse(KgJson.stringify(msg)) as KgObject
        copy.remove("_msgid")
        return copy
    }

    private fun normalise(result: KgObject): KgValue {
        val copy = KgJson.parse(KgJson.stringify(result)) as KgObject
        val ids = mutableMapOf<String, String>()
        fun walk(v: KgValue) {
            when (v) {
                is KgObject -> {
                    v.remove("_msgid")
                    (v["parts"] as? KgObject)?.let { parts ->
                        (parts["id"] as? KgString)?.let {
                            parts["id"] =
                                KgString(ids.getOrPut(it.value) { "<id${ids.size + 1}>" })
                        }
                    }
                    v.keys().forEach { walk(v[it]) }
                }

                is KgArray -> v.items.forEach { walk(it) }

                else -> {}
            }
        }
        (copy["messages"] as? KgArray)?.items?.forEach { m ->
            val msg = (m as? KgObject)?.get("msg") as? KgObject ?: return@forEach
            walk(msg)
            (msg["error"] as? KgObject)?.remove("stack")
        }
        return copy
    }

    /** `msg.error.message` texts of the captured messages, in order. */
    private fun messageErrorTexts(result: KgObject): List<Pair<KgObject, String>> =
        (result["messages"] as? KgArray)?.items.orEmpty().mapNotNull { m ->
            (((m as? KgObject)?.get("msg") as? KgObject)?.get("error") as? KgObject)
                ?.takeIf { it["message"] is KgString }?.let { it to "message" }
        }

    /** `errors[].error` texts (node.error calls), in order. */
    private fun reportedErrorTexts(result: KgObject): List<Pair<KgObject, String>> =
        (result["errors"] as? KgArray)?.items.orEmpty().mapNotNull { e ->
            (e as? KgObject)?.takeIf { it["error"] is KgString }?.let { it to "error" }
        }

    /**
     * D26: an actual error text replaces the golden one when the golden text ends in a third-party library message
     * and the actual text has the same prefix from the Node-RED side plus a non-empty remainder. Texts are paired per
     * location (n-th `msg.error` with n-th `msg.error`, n-th `node.error` with n-th `node.error`), so the error must
     * still be present at the same place; the reporting node, the message that carries it and all other fields are
     * compared exactly afterwards. What stays unchecked by design: the wording after the prefix — when the whole
     * golden text is a library message (empty prefix), any non-empty text at that place passes.
     */
    private fun acceptLibraryErrorTexts(expected: KgObject, actual: KgObject) {
        listOf(::messageErrorTexts, ::reportedErrorTexts).forEach { texts ->
            texts(expected).zip(texts(actual)).forEach { (exp, act) ->
                val expectedText = (exp.first[exp.second] as KgString).value
                val actualText = (act.first[act.second] as KgString).value
                if (expectedText == actualText) return@forEach
                val prefix = libraryErrorPrefix(expectedText) ?: return@forEach
                if (actualText.startsWith(prefix) && actualText.length > prefix.length) {
                    act.first[act.second] = KgString(expectedText)
                }
            }
        }
    }

    /**
     * Third-party library error texts Node-RED passes through (D26): V8 `JSON.parse` and `RegExp` messages, js-yaml
     * messages (`… (line:col)` plus snippet) and got request errors. Each regex's group 1 is the prefix from the
     * Node-RED side (the shortest one after which a known library message starts, so an error class like
     * `SyntaxError: ` stays in it).
     */
    private val libraryErrors = listOf(
        Regex(
            """^([\s\S]*?: |)(?:(?:Unexpected|Expected|Bad|Unterminated|No number|Exponent part) [\s\S]*|""" +
                """"[\s\S]*" is not valid JSON)$"""
        ),
        Regex(
            """^([\s\S]*?: |)(?:Invalid regular expression: [\s\S]*|""" +
                """Invalid flags supplied to RegExp constructor [\s\S]*)$"""
        ),
        Regex("""^([\s\S]*?: |)(?:[a-z][^\n]* \(\d+:\d+\)(?:\n[\s\S]*)?)$"""),
        Regex("""^([\s\S]*?RequestError: )([\s\S]+)$""")
    )

    /** The prefix from the Node-RED side of [text] if its remainder is a third-party library message, else null. */
    internal fun libraryErrorPrefix(text: String): String? =
        libraryErrors.mapNotNull { it.matchEntire(text)?.groupValues?.get(1) }.minByOrNull { it.length }
}

/** How strictly [ConformanceRunner.compare] matches error texts. */
enum class MatchMode { STRICT, LIBRARY_ERRORS }

enum class CaseStatus { PASS, FAIL, SKIP }

/**
 * Outcome of one case in [ConformanceRunner.runAll]; [detail] holds the diff or skip reason; for SKIPs,
 * [skipReason] and [skipSubjects] (missing node types, unsupported features, unmet requirements, exclusion key).
 */
class CaseReport(
    val file: ConformanceFile,
    val status: CaseStatus,
    val detail: String? = null,
    val skipReason: SkipReason? = null,
    val skipSubjects: List<String> = emptyList(),
) {
    override fun toString(): String = "$status ${file.casePath}${detail?.let { ": $it" } ?: ""}"
}

/** Placeholder for a per-case temporary directory in case settings (as in golden.js). */
private const val TMP_PLACEHOLDER = "<tmp>"

private const val RADIX_36 = 36

/** Default `timeoutMs` of a conformance case (as in golden.js). */
private const val DEFAULT_TIMEOUT_MS = 1000L
