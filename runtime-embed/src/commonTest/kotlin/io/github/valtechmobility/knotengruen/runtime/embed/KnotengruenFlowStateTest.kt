// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen.FlowState
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** `Knotengruen.stopFlows()/startFlows()/flowState` (Node-RED's flow run state). */
class KnotengruenFlowStateTest {
    private fun storageTest(block: suspend TestScope.(dir: String) -> Unit): TestResult = runTest {
        val dir = tempDir()
        try {
            block(dir)
        } finally {
            deleteRecursively(dir)
        }
    }

    /** A storage without flow state support (the [FlowStorage] defaults). */
    private class FlowsOnlyStorage : FlowStorage {
        var flows = KgArray()
        override suspend fun getFlows(): KgArray = flows
        override suspend fun saveFlows(flows: KgArray) {
            this.flows = flows
        }
        override suspend fun getCredentials(): KgObject = KgObject()
        override suspend fun saveCredentials(credentials: KgObject) {}
    }

    private fun read(path: Path) = SystemFileSystem.source(path).buffered().use { it.readString() }

    private fun write(path: Path, text: String) = SystemFileSystem.sink(path).buffered().use { it.writeString(text) }

    @Test
    fun `stopFlows closes the nodes but keeps the deployed flows and the started runtime`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        knotengruen.start()
        advanceUntilIdle()
        knotengruen.flowState.value shouldBe FlowState.STARTED
        val events = collected(knotengruen.events)
        val flows = knotengruen.getFlows()
        knotengruen.stopFlows()
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        knotengruen.state.value shouldBe Knotengruen.State.STARTED
        knotengruen.advanced.withRuntime { assertNull(getNode("up")) }
        knotengruen.getFlows().revision shouldBe flows.revision
        events shouldContainExactly listOf(RuntimeEvent.FlowsStopped)
        knotengruen.startFlows()
        advanceUntilIdle()
        knotengruen.flowState.value shouldBe FlowState.STARTED
        knotengruen.advanced.withRuntime { getNode("up") != null } shouldBe true
        events shouldContainExactly listOf(RuntimeEvent.FlowsStopped, RuntimeEvent.FlowsStarted)
        knotengruen.close()
    }

    @Test
    fun `a deploy while flows are stopped saves the flows without starting them`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.start()
        knotengruen.stopFlows()
        val debug = collected(knotengruen.debugMessages)
        val rev = knotengruen.setFlows(INJECT_UPPER_DEBUG.replace("\"hello\"", "\"again\""))
        advanceUntilIdle()
        knotengruen.getFlows().revision shouldBe rev
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        debug shouldBe emptyList()
        knotengruen.startFlows()
        advanceUntilIdle()
        debug.single()["msg"].toString() shouldContain "AGAIN"
        knotengruen.close()
    }

    @Test
    fun `stopFlows before start keeps the started runtime's flows stopped`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.stopFlows()
        val logs = collected(knotengruen.logs())
        knotengruen.start()
        advanceUntilIdle()
        knotengruen.state.value shouldBe Knotengruen.State.STARTED
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        logs.map { it.message }.filter { it.endsWith(" flows") } shouldContainExactly listOf("Stopped flows")
        knotengruen.close()
    }

    @Test
    fun `startFlows before start only sets the state`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.stopFlows()
        knotengruen.startFlows()
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        knotengruen.state.value shouldBe Knotengruen.State.CREATED
        knotengruen.start()
        knotengruen.flowState.value shouldBe FlowState.STARTED
        knotengruen.close()
    }

    @Test
    fun `the stopped state survives a restart with FileFlowStorage`() = storageTest { dir ->
        val first = testKnotengruen { storage = FileFlowStorage(dir) }
        first.setFlows(INJECT_UPPER_DEBUG)
        first.start()
        first.stopFlows()
        first.close()
        read(Path(dir, ".config.runtime.json")) shouldBe "{\n    \"runtimeFlowState\": \"stop\"\n}"

        val second = testKnotengruen { storage = FileFlowStorage(dir) }
        val debug = collected(second.debugMessages)
        second.start()
        advanceUntilIdle()
        second.flowState.value shouldBe FlowState.STOPPED
        second.getFlows().flows.size shouldBe 4
        debug shouldBe emptyList()
        second.startFlows()
        advanceUntilIdle()
        debug.size shouldBe 1
        second.close()
        read(Path(dir, ".config.runtime.json")) shouldBe "{\n    \"runtimeFlowState\": \"start\"\n}"
    }

    @Test
    fun `reload keeps stopped flows stopped`() = storageTest { dir ->
        val knotengruen = testKnotengruen { storage = FileFlowStorage(dir) }
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.start()
        knotengruen.stopFlows()
        val logs = collected(knotengruen.logs())
        knotengruen.reload()
        advanceUntilIdle()
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        logs.map { it.message }.filter { it.endsWith(" flows") } shouldContainExactly listOf("Stopped flows")
        knotengruen.close()
    }

    @Test
    fun `a storage without flow state support keeps the state in memory only`() = runTest {
        val storage = FlowsOnlyStorage()
        val first = testKnotengruen { this.storage = storage }
        first.setFlows(INJECT_UPPER_DEBUG)
        first.start()
        first.stopFlows()
        first.stop()
        first.start()
        first.flowState.value shouldBe FlowState.STOPPED
        first.close()
        val second = testKnotengruen { this.storage = storage }
        second.start()
        second.flowState.value shouldBe FlowState.STARTED
        second.close()
    }

    @Test
    fun `a runtimeFlowState setting takes precedence and is not stored`() = storageTest { dir ->
        val knotengruen = testKnotengruen {
            setting("runtimeFlowState", "stop")
            storage = FileFlowStorage(dir)
        }
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.start()
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        knotengruen.startFlows()
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        SystemFileSystem.exists(Path(dir, ".config.runtime.json")) shouldBe false
        knotengruen.close()
    }

    @Test
    fun `FileFlowStorage keeps the other keys of the runtime settings file`() = storageTest { dir ->
        SystemFileSystem.createDirectories(Path(dir))
        write(Path(dir, ".config.runtime.json"), "{\n    \"telemetryEnabled\": false\n}")
        val storage = FileFlowStorage(dir)
        storage.getRuntimeFlowState() shouldBe null
        storage.saveRuntimeFlowState("stop")
        storage.getRuntimeFlowState() shouldBe "stop"
        read(Path(dir, ".config.runtime.json")) shouldBe
            "{\n    \"telemetryEnabled\": false,\n    \"runtimeFlowState\": \"stop\"\n}"
        read(Path(dir, ".config.runtime.json.backup")) shouldBe "{\n    \"telemetryEnabled\": false\n}"
        // unchanged content is not written again (the backup stays)
        storage.saveRuntimeFlowState("stop")
        read(Path(dir, ".config.runtime.json.backup")) shouldBe "{\n    \"telemetryEnabled\": false\n}"
    }

    @Test
    fun `FileFlowStorage restores an empty runtime settings file from its backup and ignores invalid JSON`() =
        storageTest { dir ->
            SystemFileSystem.createDirectories(Path(dir))
            write(Path(dir, ".config.runtime.json"), "")
            write(Path(dir, ".config.runtime.json.backup"), "{\"runtimeFlowState\":\"stop\"}")
            FileFlowStorage(dir).getRuntimeFlowState() shouldBe "stop"
            write(Path(dir, ".config.runtime.json"), "{nope")
            FileFlowStorage(dir).getRuntimeFlowState() shouldBe null
            write(Path(dir, ".config.runtime.json"), "")
            write(Path(dir, ".config.runtime.json.backup"), "")
            FileFlowStorage(dir).getRuntimeFlowState() shouldBe null
        }

    @Test
    fun `a failure to save the state is logged and the flows stop anyway`() = runTest {
        val failing = object : FlowStorage by FlowsOnlyStorage() {
            override suspend fun saveRuntimeFlowState(state: String) = throw kotlinx.io.IOException("disk full")
        }
        val knotengruen = testKnotengruen { storage = failing }
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.start()
        val logs = collected(knotengruen.logs(LogLevel.WARN))
        knotengruen.stopFlows()
        knotengruen.flowState.value shouldBe FlowState.STOPPED
        logs.single().message shouldContain "disk full"
        knotengruen.close()
    }

    @Test
    fun `flow state calls fail after close`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.close()
        assertFailsWith<IllegalStateException> { knotengruen.stopFlows() }
        assertFailsWith<IllegalStateException> { knotengruen.startFlows() }
    }
}
