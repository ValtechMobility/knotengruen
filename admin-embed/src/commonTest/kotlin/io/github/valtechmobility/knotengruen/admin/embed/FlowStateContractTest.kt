// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Replays the flow run state behaviour recorded from the reference Node-RED 5.0.8
 * (`admin-embed/contract/record-flow-state.js` → `fixtures/flow-state-contract.json`) against
 * [KnotengruenAdmin] on a [Knotengruen] with [FileFlowStorage]: per step the HTTP status and body, the `/comms`
 * notifications (`runtime-state`, `runtime-deploy`, node status), the runtime's flow log lines and `runtimeFlowState`
 * in `.config.runtime.json`; the "enabled" phase includes a restart with the stored state `stop`.
 */
class FlowStateContractTest {
    private val phases = (
        KgJson.parse(
            SystemFileSystem.source(
                Path(RepoPaths.resolve("admin-embed/src/commonTest/fixtures/flow-state-contract.json"))
            )
                .buffered().use { it.readString() }
        ) as KgArray
        ).items.map { it as KgObject }

    /** record-flow-state.js `FLOWS`. */
    private val flows = """[{"id":"t1","type":"tab","label":"Flow 1","disabled":false,"info":"","env":[]},
        {"id":"i1","type":"inject","z":"t1","name":"","props":[{"p":"payload"}],"repeat":"","crontab":"","once":true,
         "onceDelay":0.1,"topic":"","payload":"hi","payloadType":"str","x":100,"y":80,"wires":[["d1"]]},
        {"id":"d1","type":"debug","z":"t1","name":"","active":true,"tosidebar":true,"console":false,"tostatus":true,
         "complete":"payload","targetType":"msg","statusVal":"payload","statusType":"auto","x":300,"y":80,"wires":[]}]"""

    private var replayed = 0

    private class Instance(
        val knotengruen: Knotengruen,
        val admin: KnotengruenAdmin,
        val base: String,
        val log: MutableList<String>,
    )

    private suspend fun start(dir: String, settings: KgObject): Instance {
        val log = mutableListOf<String>()
        val knotengruen = Knotengruen {
            nodes(CommonNodes)
            settings["runtimeState"].takeIf { it != KgUndefined }?.let { setting("runtimeState", it) }
            storage = FileFlowStorage(dir)
            logger { e ->
                if ((e.message.contains("flows") || e.message.contains("Flows")) && !e.message.contains("Flows file")) {
                    log += "[${e.level.name.lowercase()}] ${e.message}"
                }
            }
        }
        knotengruen.start()
        val admin = KnotengruenAdmin(knotengruen, testAdminConfig)
        val port = admin.start(port = 0)
        return Instance(knotengruen, admin, "http://127.0.0.1:$port", log)
    }

    private fun runtimeFlowState(dir: String): KgValue {
        val file = Path(dir, ".config.runtime.json")
        if (!SystemFileSystem.exists(file)) return KgNull
        val config = KgJson.parse(SystemFileSystem.source(file).buffered().use { it.readString() }) as KgObject
        return config["runtimeFlowState"].takeIf { it != KgUndefined } ?: KgNull
    }

    private fun recordedFlowState(step: KgObject): KgValue =
        (step["runtimeConfig"] as? KgObject)?.get("runtimeFlowState")?.takeIf { it != KgUndefined } ?: KgNull

    /** The recorded topics of the step's notifications, collected until 700 ms pass without one. */
    private suspend fun drain(comms: CommsClient): List<KgObject> {
        val frames = mutableListOf<KgObject>()
        while (true) {
            frames += comms.poll(700.milliseconds) { topic, _ ->
                topic == "notification/runtime-state" || topic == "notification/runtime-deploy" ||
                    topic.startsWith("status/")
            } ?: return frames
        }
    }

    private fun normalise(body: KgValue, path: String, status: Int): String = when {
        status == HTTP_NOT_FOUND -> "<not found>"

        // Express' HTML error page vs. Ktor's empty body
        path == "/settings" -> KgJson.stringify(
            KgObject().also {
                it["runtimeState"] =
                    (body as KgObject)["runtimeState"]!!
            }
        )

        body is KgObject && body.containsKey("rev") -> """{"rev":"<rev>"}"""

        else -> KgJson.stringify(body)
    }

    @Test
    fun flowRunStateBehavesLikeReference() = runTest(timeout = 120.seconds) {
        withContext(Dispatchers.Default) {
            val client = HttpClient(CIO) {
                install(WebSockets)
                expectSuccess = false
            }
            val mismatches = mutableListOf<String>()
            try {
                for (phase in phases) replay(phase, client, mismatches)
            } finally {
                client.close()
            }
            mismatches.joinToString("\n") shouldBe ""
            replayed shouldBe phases.sumOf { (it["steps"] as KgArray).items.size }
        }
    }

    private suspend fun CoroutineScope.replay(phase: KgObject, client: HttpClient, mismatches: MutableList<String>) {
        val name = (phase["name"] as KgString).value
        val dir = Path(SystemTemporaryDirectory, "kg-flow-state-" + Random.nextLong().toULong().toString(16)).toString()
        SystemFileSystem.createDirectories(Path(dir))
        SystemFileSystem.sink(Path(dir, "flows.json")).buffered().use {
            it.writeString(KgJson.stringify(KgJson.parse(flows)))
        }
        var instance = start(dir, phase["settings"] as KgObject)
        var scope = AdminScope(instance.knotengruen, instance.admin, instance.base, client, this)
        var comms = scope.comms("notification/#", "status/#")
        delay(500)
        try {
            for ((index, step) in (phase["steps"] as KgArray).items.map { it as KgObject }.withIndex()) {
                val stepName = "$name / ${(step["name"] as KgString).value}"
                replayed++
                val actualComms: List<KgObject>
                if (step.containsKey("startup")) {
                    scope.closers.forEach { runCatching { it() } }
                    instance.admin.stop()
                    instance.knotengruen.close()
                    instance = start(dir, phase["settings"] as KgObject)
                    scope = AdminScope(instance.knotengruen, instance.admin, instance.base, client, this)
                    delay(500)
                    comms = scope.comms("notification/#", "status/#")
                    actualComms =
                        drain(comms).filter { (it["topic"] as KgString).value != "notification/runtime-deploy" }
                } else {
                    instance.log.clear()
                    val method = (step["method"] as KgString).value
                    val path = (step["path"] as KgString).value
                    val response = client.request(instance.base + path) {
                        this.method = HttpMethod.parse(method)
                        header("Accept", "application/json")
                        (step["headers"] as KgObject).entries().forEach { (k, v) -> header(k, (v as KgString).value) }
                        step["body"].takeIf { it != KgUndefined }?.let {
                            contentType(ContentType.Application.Json)
                            setBody(KgJson.stringify(it))
                        }
                    }
                    val text = response.bodyAsText()
                    val body: KgValue = if (text.isEmpty()) {
                        KgNull
                    } else {
                        runCatching {
                            KgJson.parse(text)
                        }.getOrElse { KgString(text) }
                    }
                    val expectedStatus = (step["status"] as KgNumber).value.toInt()
                    val expected = normalise(step["response"], path, expectedStatus)
                    val actual = normalise(body, path, response.status.value)
                    if (response.status.value != expectedStatus || actual != expected) {
                        mismatches +=
                            "$stepName: expected $expectedStatus $expected\n    but was ${response.status.value} $actual"
                    }
                    // the first step also sees the start-up notifications (the recorder connected before it)
                    actualComms = drain(comms)
                    if (index == 0) continue
                }
                val expectedComms = KgJson.stringify(step["comms"]!!)
                val actualCommsText = KgJson.stringify(KgArray(actualComms.toMutableList<KgValue>()))
                if (actualCommsText != expectedComms) {
                    mismatches += "$stepName comms: expected $expectedComms\n    but was $actualCommsText"
                }
                val expectedLog = KgJson.stringify(step["log"]!!)
                val actualLog = KgJson.stringify(KgValue.of(instance.log.toList()))
                if (actualLog !=
                    expectedLog
                ) {
                    mismatches += "$stepName log: expected $expectedLog\n    but was $actualLog"
                }
                instance.log.clear()
                if (KgJson.stringify(runtimeFlowState(dir)) != KgJson.stringify(recordedFlowState(step))) {
                    mismatches +=
                        "$stepName .config.runtime.json: expected ${KgJson.stringify(recordedFlowState(step))}" +
                        " but was ${KgJson.stringify(runtimeFlowState(dir))}"
                }
            }
        } finally {
            scope.closers.forEach { runCatching { it() } }
            instance.admin.stop()
            instance.knotengruen.close()
            deleteDir(Path(dir))
        }
    }

    private fun deleteDir(p: Path) {
        if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) SystemFileSystem.list(p).forEach { deleteDir(it) }
        SystemFileSystem.delete(p, mustExist = false)
    }

    private companion object {
        const val HTTP_NOT_FOUND = 404
    }
}
