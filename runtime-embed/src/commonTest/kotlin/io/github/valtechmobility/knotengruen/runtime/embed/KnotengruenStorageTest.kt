// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.test.Test
import kotlin.test.assertFailsWith

class KnotengruenStorageTest {
    private fun storageTest(block: suspend TestScope.(dir: String) -> Unit): TestResult = runTest {
        val dir = tempDir()
        try {
            block(dir)
        } finally {
            deleteRecursively(dir)
        }
    }

    /** Records calls; behaves like an in-memory store. */
    private class MemoryStorage(var flows: KgArray = KgArray(), var credentials: KgObject = KgObject()) : FlowStorage {
        val calls = mutableListOf<String>()
        override suspend fun init(log: (LogLevel, String) -> Unit) {
            calls += "init"
            log(LogLevel.INFO, "memory storage")
        }
        override suspend fun getFlows(): KgArray = flows.also { calls += "getFlows" }
        override suspend fun saveFlows(flows: KgArray) {
            calls += "saveFlows"
            this.flows = flows
        }
        override suspend fun getCredentials(): KgObject = credentials.also { calls += "getCredentials" }
        override suspend fun saveCredentials(credentials: KgObject) {
            calls += "saveCredentials"
            this.credentials = credentials
        }
    }

    private fun read(path: Path) = SystemFileSystem.source(path).buffered().use { it.readString() }

    @Test
    fun `FileFlowStorage follows the flowFilePretty runtime setting`() = storageTest { dir ->
        val knotengruen = testKnotengruen {
            setting("flowFilePretty", true)
            storage = FileFlowStorage(dir)
        }
        knotengruen.setFlows("""[{"id":"t1","type":"tab"}]""")
        knotengruen.close()
        read(Path(dir, "flows.json")) shouldBe "[\n    {\n        \"id\": \"t1\",\n        \"type\": \"tab\"\n    }\n]"
    }

    @Test
    fun `a restarted runtime runs the flows and credentials saved in FileFlowStorage`() = storageTest { dir ->
        val first = testKnotengruen { storage = FileFlowStorage(dir) }
        first.start() // nothing stored yet
        val rev = first.setFlows(
            INJECT_UPPER_DEBUG.replace(
                "\"z\":\"t1\",\"prefix\"",
                "\"z\":\"t1\",\"credentials\":{\"token\":\"s3cr3t\"},\"prefix\""
            )
        )
        first.close()
        KgJson.parse(read(Path(dir, "flows_cred.json"))).let { (it as KgObject)["up"] }.toString() shouldBe
            """KgObject({"token":"s3cr3t"})"""
        read(Path(dir, "flows.json")).contains("s3cr3t") shouldBe false

        val second = testKnotengruen { storage = FileFlowStorage(dir) }
        val debug = collected(second.debugMessages)
        val events = collected(second.events)
        second.start()
        advanceUntilIdle()
        second.getFlows().revision shouldBe rev
        debug.single()["msg"] shouldBe KgString(">HELLO")
        events shouldContain RuntimeEvent.Deployed(rev)
        second.advanced.withRuntime { credentials.get("up")!!["token"] } shouldBe KgString("s3cr3t")
        second.advanced.withRuntime { (getNode("up") as UpperCaseNode).config.credentials["token"] } shouldBe
            KgString("s3cr3t")
        second.close()
    }

    @Test
    fun `credentials are only saved when they changed`() = runTest {
        val storage = MemoryStorage()
        val logs = mutableListOf<String>()
        val knotengruen = testKnotengruen {
            this.storage = storage
            logger { logs += it.message }
        }
        knotengruen.setFlows("""[{"id":"t1","type":"tab"}]""")
        storage.calls shouldContainExactly listOf("init", "saveFlows")
        logs shouldContain "memory storage"
        knotengruen.setFlows("""[{"id":"t1","type":"tab","credentials":{"a":"b"}}]""")
        storage.calls.drop(2) shouldContainExactly listOf("saveCredentials", "saveFlows")
        knotengruen.setFlows("""[{"id":"t1","type":"tab"}]""")
        storage.calls.drop(4) shouldContainExactly listOf("saveFlows")
        knotengruen.setFlows("""[{"id":"t1","type":"tab"}]""", KgJson.parse("""{"t1":{"a":"c"}}""") as KgObject)
        storage.calls.drop(5) shouldContainExactly listOf("saveCredentials", "saveFlows")
        KgJson.stringify(storage.credentials) shouldBe """{"t1":{"a":"c"}}"""
        knotengruen.setFlows("""[{"id":"t2","type":"tab"}]""") // t1 gone: its credentials are dropped
        KgJson.stringify(storage.credentials) shouldBe "{}"
        knotengruen.start() // flows were set: no load
        storage.calls.count { it == "getFlows" } shouldBe 0
        knotengruen.close()
    }

    @Test
    fun `revision is the sha256 of the flow JSON like Node-RED`() {
        // Node.js: crypto.createHash("sha256").update(JSON.stringify([{id:"a",type:"tab"}])).digest("hex")
        Knotengruen.revisionOf(KgJson.parse("""[{"id":"a","type":"tab"}]""") as KgArray) shouldBe
            "6966d7db133685fa0be365ce024fd45cff3f1c6abae8a900f4a2412a8e3dd5b0"
    }

    @Test
    fun `reload deploys what the storage holds`() = runTest {
        val storage = MemoryStorage(KgJson.parse(INJECT_UPPER_DEBUG) as KgArray)
        val knotengruen = testKnotengruen { this.storage = storage }
        val debug = collected(knotengruen.debugMessages)
        knotengruen.start()
        advanceUntilIdle()
        debug.size shouldBe 1
        storage.flows = KgJson.parse(INJECT_UPPER_DEBUG.replace("\"hello\"", "\"reloaded\"")) as KgArray
        storage.credentials = KgJson.parse("""{"up":{"k":"v"}}""") as KgObject
        val rev = knotengruen.reload()
        advanceUntilIdle()
        rev shouldBe Knotengruen.revisionOf(storage.flows)
        debug.map { it["msg"] } shouldContainExactly listOf(KgString(">HELLO"), KgString(">RELOADED"))
        knotengruen.advanced.withRuntime { credentials.get("up")!!["k"] } shouldBe KgString("v")
        storage.calls.count { it == "saveFlows" } shouldBe 0
        knotengruen.close()
    }

    @Test
    fun `stored flows with missing types are not started`() = runTest {
        val storage = MemoryStorage(KgJson.parse("""[{"id":"x","type":"mqtt in"}]""") as KgArray)
        val knotengruen = testKnotengruen { this.storage = storage }
        val events = collected(knotengruen.events)
        assertFailsWith<MissingTypesException> { knotengruen.start() }.types shouldBe listOf("mqtt in")
        knotengruen.state.value shouldBe Knotengruen.State.CREATED
        events shouldContainExactly listOf(RuntimeEvent.MissingTypes(listOf("mqtt in")))
        assertFailsWith<MissingTypesException> { knotengruen.reload() }
        knotengruen.close()
    }

    @Test
    fun `the advanced API stores and deploys flows with missing types without starting them`() = runTest {
        val storage = MemoryStorage()
        val knotengruen = testKnotengruen { this.storage = storage }
        knotengruen.advanced.storage shouldBe storage
        knotengruen.start()
        val events = collected(knotengruen.events)
        val flow = KgJson.parse(
            """[{"id":"t1","type":"tab"},{"id":"a","type":"mqtt in","z":"t1","credentials":{"user":"u"}},""" +
                """{"id":"d","type":"debug","z":"t1"}]"""
        ) as KgArray
        val rev = knotengruen.advanced.setFlowsAllowingMissingTypes(flow)
        knotengruen.getFlows().revision shouldBe rev
        knotengruen.getFlows().flows.size shouldBe 3
        KgJson.stringify(storage.flows) shouldBe KgJson.stringify(knotengruen.getFlows().flows)
        KgJson.stringify(storage.credentials) shouldBe """{"a":{"user":"u"}}"""
        knotengruen.advanced.withRuntime { getNode("d") } shouldBe null
        events shouldContain RuntimeEvent.MissingTypes(listOf("mqtt in"))
        events shouldContain RuntimeEvent.Deployed(rev)
        // the public API still rejects such flows (DECISIONS D21)
        assertFailsWith<MissingTypesException> { knotengruen.reload() }
        assertFailsWith<IllegalArgumentException> {
            knotengruen.advanced.setFlowsAllowingMissingTypes(KgArray(mutableListOf(KgString("x"))))
        }
        knotengruen.close()
    }
}
