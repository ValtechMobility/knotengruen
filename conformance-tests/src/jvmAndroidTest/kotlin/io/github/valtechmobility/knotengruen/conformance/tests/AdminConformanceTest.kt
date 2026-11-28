@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.admin.api.DirectoryAssetSource
import io.github.valtechmobility.knotengruen.admin.embed.FileAdminSettingsStore
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdmin
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdminConfig
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.sequence.SequenceNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import io.github.valtechmobility.knotengruen.testkit.CaseReport
import io.github.valtechmobility.knotengruen.testkit.CaseStatus
import io.github.valtechmobility.knotengruen.testkit.ConformanceCase
import io.github.valtechmobility.knotengruen.testkit.ConformanceFile
import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.readBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Replays the Admin API cases `conformance/admin/<area>/<name>.case.json` against [KnotengruenAdmin] on a real
 * [Knotengruen] and compares the answers with the goldens recorded from Node-RED 5.0.8 by
 * `tools/reference/admin-golden.js`. Both sides start from the same userDir content (flows.json, flows_cred.json) and
 * settings; Knotengruen uses the file-backed flow storage and admin settings store, as the Node.js CLI does.
 *
 * Only `conformance/admin/normalisation.json` decides what is not compared (each rule has a reason; a rule that changes
 * nothing on either side fails the test as stale). A step can declare a documented divergence (`divergence` with the
 * COMPATIBILITY reference, optionally `knotengruen`: the documented answer compared instead of the reference's).
 */
class AdminConformanceTest {
    private val rules = AdminRule.load(read(RepoPaths.resolve("$ADMIN_DIR/normalisation.json")))

    @Test
    fun `admin API answers like the reference`() = runTest(timeout = 10.minutes) {
        val files = loadCases()
        assertTrue(files.isNotEmpty(), "no admin cases under $ADMIN_DIR")
        val usedRules = mutableSetOf<String>()
        val reports = withContext(Dispatchers.Default) {
            files.map { file ->
                try {
                    val golden = file.golden ?: return@map CaseReport(file, CaseStatus.FAIL, "no golden: record it")
                    (golden["rulesApplied"] as? KgArray)?.items?.mapNotNullTo(usedRules) { (it as? KgString)?.value }
                    val (problems, used) = runCase(file.case, golden, caseKey(file))
                    usedRules += used
                    CaseReport(
                        file,
                        if (problems.isEmpty()) CaseStatus.PASS else CaseStatus.FAIL,
                        problems.joinToString("\n").ifEmpty { null }
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    CaseReport(file, CaseStatus.FAIL, "exception: $e")
                }
            }
        }
        val stale = rules.filter { !it.optional }.map { it.id }.filter { it !in usedRules }
            .map { "normalisation rule $it changes nothing in any case (stale): remove it" }
        val gate = ConformanceRunner.verify(reports, SkipPolicy.complete())
        println(gate.summary())
        val bad = gate.violations + stale
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    private fun loadCases(): List<ConformanceFile> {
        val result = mutableListOf<ConformanceFile>()
        fun walk(p: Path) {
            if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) {
                SystemFileSystem.list(p).sortedBy { it.name }.forEach(::walk)
            } else if (p.name.endsWith(".case.json")) {
                val goldenPath = Path(p.toString().removeSuffix(".case.json") + ".golden.json")
                val golden = if (SystemFileSystem.exists(
                        goldenPath
                    )
                ) {
                    KgJson.parse(read(goldenPath.toString()))
                } else {
                    null
                }
                val case =
                    ConformanceCase(p.name.removeSuffix(".case.json"), KgJson.parse(read(p.toString())) as KgObject)
                result += ConformanceFile(p.toString(), case, golden as KgObject?)
            }
        }
        walk(Path(RepoPaths.resolve(ADMIN_DIR)))
        return result
    }

    private fun caseKey(file: ConformanceFile) = file.casePath.replace('\\', '/')
        .substringAfter("/$ADMIN_DIR/").removeSuffix(".case.json")

    /** Runs [case] and compares each step with [golden]; returns the mismatches and the rules that changed answers. */
    private suspend fun runCase(
        case: ConformanceCase,
        golden: KgObject,
        caseKey: String,
    ): Pair<List<String>, Set<String>> {
        val dir = Path(SystemTemporaryDirectory, "kg-admin-conformance-" + Random.nextLong().toULong().toString(16))
        val normaliser = AdminNormaliser(rules, caseKey)
        val problems = mutableListOf<String>()
        val client = HttpClient(CIO) {
            install(WebSockets)
            expectSuccess = false
            followRedirects = false
        }
        var knotengruen: Knotengruen? = null
        var admin: KnotengruenAdmin? = null
        var comms: Comms? = null
        val readers = CoroutineScope(currentCoroutineContext() + SupervisorJob())
        try {
            SystemFileSystem.createDirectories(dir)
            write(Path(dir, "flows.json"), KgJson.stringify(case.json["flow"].takeIf { it is KgArray } ?: KgArray()))
            (case.json["credentials"] as? KgObject)?.let { write(Path(dir, "flows_cred.json"), KgJson.stringify(it)) }
            val kg = Knotengruen {
                nodes(CommonNodes, FunctionNodes, SequenceNodes, NetworkNodes, ContribNodes())
                storage = FileFlowStorage(dir.toString())
                // Node-RED's default settings.js (which the recorder starts from) sets flowFilePretty and
                // exportGlobalContextKeys: false; both runtimes default to the opposite when the setting is absent
                setting("flowFilePretty", true)
                setting("exportGlobalContextKeys", false)
                case.settings.entries().forEach { (k, v) -> settings[k] = v }
            }
            knotengruen = kg
            kg.start()
            val a = KnotengruenAdmin(
                kg,
                KnotengruenAdminConfig(
                    DirectoryAssetSource(RepoPaths.resolve(EDITOR_CLIENT)),
                    DirectoryAssetSource(RepoPaths.resolve(NODES)),
                    settingsStore = FileAdminSettingsStore(dir.toString())
                )
            )
            admin = a
            val base = "http://127.0.0.1:" + a.start(port = 0, host = "127.0.0.1")
            delay(START_SETTLE_MS)
            val vars = mutableMapOf<String, String>()
            val expectedSteps = (golden["steps"] as KgArray).items
            if (expectedSteps.size != case.steps.size) {
                problems += "golden has ${expectedSteps.size} steps, case ${case.steps.size}: re-record"
            }
            case.steps.forEachIndexed { index, step ->
                val expected = expectedSteps.getOrNull(index) as? KgObject ?: return@forEachIndexed
                val label = "step $index ${stepLabel(step)}"
                val actual: KgObject = when {
                    step.containsKey("waitMs") -> {
                        delay((step["waitMs"] as KgNumber).value.toLong())
                        KgObject()
                    }

                    step.containsKey("file") -> readFile(dir, (step["file"] as KgString).value, normaliser)

                    step.containsKey("subscribe") -> {
                        val c = comms ?: Comms.open(client, base, readers).also { comms = it }
                        c.clear()
                        (step["subscribe"] as KgArray).items.forEach {
                            c.send("""{"subscribe":"${(it as KgString).value}"}""")
                        }
                        KgObject().also {
                            it["comms"] = normaliser.comms(
                                "SUBSCRIBE",
                                c.collect(commsCount(expected), settle(step)) { normaliser.keptCount("SUBSCRIBE", it) }
                            )
                        }
                    }

                    else -> request(client, base, step, vars, normaliser, comms, expected)
                }
                problems += compareStep(label, step, expected, actual)
            }
        } finally {
            // every step runs, also when an earlier one fails
            runCatching { comms?.close() }
            readers.cancel()
            runCatching { client.close() }
            runCatching { admin?.stop() }
            runCatching { knotengruen?.close() }
            runCatching { deleteRecursively(dir) }
        }
        return problems to normaliser.used
    }

    private suspend fun request(
        client: HttpClient,
        base: String,
        step: KgObject,
        vars: MutableMap<String, String>,
        normaliser: AdminNormaliser,
        comms: Comms?,
        expected: KgObject,
    ): KgObject {
        val line = (step["request"] as KgString).value
        val method = line.substringBefore(' ')
        val rawPath = line.substringAfter(' ')
        val key = "$method $rawPath"
        val headers = (step["headers"] as? KgObject)?.entries().orEmpty().map { (k, v) -> k to (v as KgString).value }
        comms?.clear()
        val response = client.request(base + substitute(rawPath, vars)) {
            this.method = HttpMethod.parse(method)
            // the defaults of the recorder's fetch (undici)
            if (headers.none { it.first.equals(HttpHeaders.Accept, true) }) header(HttpHeaders.Accept, "*/*")
            if (headers.none { it.first.equals(HttpHeaders.AcceptLanguage, true) }) {
                header(HttpHeaders.AcceptLanguage, "*")
            }
            headers.forEach { (k, v) -> header(k, v) }
            val type = (step["contentType"] as? KgString)?.value
            when {
                step.containsKey("body") -> setBody(
                    TextContent(
                        substitute(KgJson.stringify(step["body"]), vars),
                        ContentType.parse(type ?: "application/json")
                    )
                )

                step.containsKey("rawBody") -> setBody(
                    TextContent((step["rawBody"] as KgString).value, ContentType.parse(type ?: "text/plain"))
                )
            }
        }
        val bytes = response.readBytes()
        val contentType = response.headers[HttpHeaders.ContentType] ?: ""
        val entry = KgObject()
        entry["status"] = KgNumber(response.status.value.toDouble())
        entry["contentType"] = KgString(normaliser.contentType(key, contentType))
        val media = contentType.substringBefore(';').trim()
        when {
            bytes.isEmpty() -> entry["empty"] = KgBool(true)

            media == "application/json" -> {
                val json = KgJson.parse(bytes.decodeToString())
                ((json as? KgObject)?.get("rev") as? KgString)?.let { vars["rev"] = it.value }
                if (method == "POST" && rawPath == "/flow") {
                    ((json as? KgObject)?.get("id") as? KgString)?.let { vars["lastId"] = it.value }
                }
                val normalised = normaliser.json(key, json)
                val compact = KgJson.stringify(normalised)
                if (compact.length >
                    MAX_INLINE
                ) {
                    hashed(entry, compact.encodeToByteArray())
                } else {
                    entry["json"] = normalised
                }
            }

            TEXT_TYPES.containsMatchIn(media) -> {
                val text = normaliser.text(key, bytes.decodeToString())
                if (text.length >
                    MAX_INLINE
                ) {
                    hashed(entry, text.encodeToByteArray())
                } else {
                    entry["text"] = KgString(text)
                }
            }

            else -> hashed(entry, bytes)
        }
        if (comms != null) {
            val received = comms.collect(commsCount(expected), settle(step)) { normaliser.keptCount(key, it) }
            entry["comms"] = normaliser.comms(key, received)
        }
        return entry
    }

    private fun hashed(entry: KgObject, bytes: ByteArray) {
        entry["bodyLength"] = KgNumber(bytes.size.toDouble())
        entry["bodyFnv1a64"] = KgString(fnv1a64(bytes))
    }

    private fun readFile(dir: Path, name: String, normaliser: AdminNormaliser): KgObject {
        val path = Path(dir, name)
        val entry = KgObject()
        if (!SystemFileSystem.exists(path)) {
            entry["missing"] = KgBool(true)
            return entry
        }
        val text = read(path.toString())
        val json = runCatching { KgJson.parse(text) }.getOrNull()
        if (json !=
            null
        ) {
            entry["json"] = normaliser.json("FILE $name", json)
        } else {
            entry["text"] =
                KgString(normaliser.text("FILE $name", text))
        }
        return entry
    }

    /** The fields of a step that differ, as readable lines (a documented divergence narrows or replaces them). */
    private fun compareStep(label: String, step: KgObject, golden: KgObject, actual: KgObject): List<String> {
        val divergence = step["divergence"] as? KgObject
        require(divergence == null || (divergence["reason"] as? KgString)?.value?.isNotBlank() == true) {
            "$label: divergence without reason"
        }
        require(!step.containsKey("knotengruen") || divergence != null) {
            "$label: a documented Knotengruen answer needs a divergence with its reason"
        }
        val expected = step["knotengruen"] as? KgObject ?: golden
        val fields = (divergence?.get("compare") as? KgArray)?.items?.map { (it as KgString).value }
        val compared = (expected.keys() + actual.keys()).distinct().filter { field ->
            fields == null || field in fields || (field in BODY_FIELDS && "body" in fields)
        }
        return compared.mapNotNull { field ->
            val e = expected[field]
            val a = actual[field]
            if (js(e) == js(a)) null else "$label: $field ${difference(e, a)}"
        }
    }

    private fun difference(expected: KgValue, actual: KgValue, path: String = ""): String = when {
        expected is KgObject && actual is KgObject -> {
            val key = (expected.keys() + actual.keys()).distinct()
                .firstOrNull { js(expected[it]) != js(actual[it]) }
            if (key == null) {
                "key order differs at '$path': expected ${expected.keys()} but was ${actual.keys()}"
            } else {
                difference(expected[key], actual[key], "$path.$key")
            }
        }

        expected is KgArray && actual is KgArray && expected.items.size == actual.items.size -> {
            val i = expected.items.indices.first { js(expected.items[it]) != js(actual.items[it]) }
            difference(expected.items[i], actual.items[i], "$path[$i]")
        }

        else -> "at '$path': expected ${show(expected)} but was ${show(actual)}"
    }

    /** JSON text of [v]; `<absent>` for a missing field. */
    private fun js(v: KgValue) = if (v == KgUndefined) "<absent>" else KgJson.stringify(v)

    private fun show(v: KgValue) = js(v).let {
        if (it.length > SHOW_MAX) it.take(SHOW_MAX) + "…(${it.length})" else it
    }

    private fun stepLabel(step: KgObject) = when {
        step.containsKey("request") -> (step["request"] as KgString).value
        step.containsKey("file") -> "file " + (step["file"] as KgString).value
        step.containsKey("subscribe") -> "subscribe"
        else -> "wait"
    }

    private fun commsCount(expected: KgObject) = (expected["comms"] as? KgArray)?.items?.size ?: 0

    private fun settle(step: KgObject) = (step["settleMs"] as? KgNumber)?.value?.toLong() ?: EXTRA_COMMS_MS

    private fun substitute(text: String, vars: Map<String, String>) =
        text.replace("{{rev}}", vars["rev"] ?: "").replace("{{lastId}}", vars["lastId"] ?: "")

    /** The editor's `/comms` connection: collects `{topic, data}` messages. */
    private class Comms(
        private val channel: Channel<KgObject>,
        private val send: suspend (String) -> Unit,
        val close: suspend () -> Unit,
    ) {
        private val buffer = mutableListOf<KgObject>()

        suspend fun send(text: String) = send.invoke(text)

        fun clear() {
            while (true) buffer += channel.tryReceive().getOrNull() ?: break
            buffer.clear()
        }

        /**
         * Waits (bounded) until [kept] counts [count] messages that the normalisation keeps (heartbeats and dropped
         * log records do not count), then [settleMs] for extra ones the reference did not send.
         */
        suspend fun collect(count: Int, settleMs: Long, kept: (List<KgObject>) -> Int): List<KgObject> {
            withTimeoutOrNull(COMMS_TIMEOUT) { while (kept(buffer) < count) buffer += channel.receive() }
            delay(settleMs)
            while (true) buffer += channel.tryReceive().getOrNull() ?: break
            return buffer.toList().also { buffer.clear() }
        }

        companion object {
            suspend fun open(client: HttpClient, base: String, scope: CoroutineScope): Comms {
                val session = client.webSocketSession(base.replace("http://", "ws://") + "/comms")
                val channel = Channel<KgObject>(Channel.UNLIMITED)
                scope.launch {
                    for (frame in session.incoming) {
                        if (frame is Frame.Text) {
                            (KgJson.parse(frame.readText()) as KgArray).items.forEach { channel.send(it as KgObject) }
                        }
                    }
                }
                return Comms(channel, { session.send(it) }, { session.close() })
            }
        }
    }

    private companion object {
        const val ADMIN_DIR = "conformance/admin"
        const val EDITOR_CLIENT = "tools/reference/node_modules/@node-red/editor-client"
        const val NODES = "tools/reference/node_modules/@node-red/nodes"
        const val MAX_INLINE = 4000
        const val SHOW_MAX = 400
        const val START_SETTLE_MS = 300L

        /** Extra wait after the expected comms arrived, for messages the reference did not send (as the recorder). */
        const val EXTRA_COMMS_MS = 500L
        val COMMS_TIMEOUT = 10.seconds
        val TEXT_TYPES = Regex("^text/|javascript|xml|svg")
        val BODY_FIELDS = setOf("json", "text", "empty", "bodyLength", "bodyFnv1a64")

        fun fnv1a64(bytes: ByteArray): String {
            var h = 0xcbf29ce484222325uL
            for (b in bytes) h = (h xor (b.toInt() and 0xff).toULong()) * 0x100000001b3uL
            return h.toString(16).padStart(16, '0')
        }

        fun write(path: Path, text: String) = SystemFileSystem.sink(path).buffered().use { it.writeString(text) }

        fun deleteRecursively(p: Path) {
            if (SystemFileSystem.metadataOrNull(p)?.isDirectory ==
                true
            ) {
                SystemFileSystem.list(p).forEach(::deleteRecursively)
            }
            SystemFileSystem.delete(p, mustExist = false)
        }
    }
}

private fun read(path: Path): String = SystemFileSystem.source(path).buffered().use { it.readString() }
