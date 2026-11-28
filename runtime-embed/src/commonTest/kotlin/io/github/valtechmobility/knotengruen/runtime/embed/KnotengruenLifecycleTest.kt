// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Failure and shutdown paths of [Knotengruen] for always-on hosts. */
class KnotengruenLifecycleTest {
    /** Ticks every second in its node scope; its close handler never finishes. */
    private class SlowCloseNode(env: NodeEnv, private val ticks: IntArray) : KgNode(env) {
        init {
            nodeScope.launch {
                while (true) {
                    delay(1_000)
                    ticks[0]++
                }
            }
        }

        override suspend fun onClose(removed: Boolean) = awaitCancellation()
    }

    private val slowCloseFlows = """[{"id":"t1","type":"tab"},{"id":"s","type":"slow close","z":"t1","wires":[]}]"""

    @Test
    fun `a cancelled close still closes the runtime and stops its timers`() = runTest {
        val ticks = IntArray(1)
        val knotengruen =
            testKnotengruen { nodeTypes(NodeType("slow close", "test/slow") { SlowCloseNode(it, ticks) }) }
        knotengruen.setFlows(slowCloseFlows)
        knotengruen.start()
        advanceTimeBy(3_500)
        ticks[0] shouldBe 3
        val closing = launch { knotengruen.close() }
        advanceTimeBy(100)
        runCurrent()
        closing.cancel() // e.g. the host's close timeout expired while the node is closing
        advanceTimeBy(DEFAULT_CLOSE_TIMEOUT_MS + 1_000)
        knotengruen.state.value shouldBe Knotengruen.State.CLOSED
        val after = ticks[0]
        advanceTimeBy(10_000)
        ticks[0] shouldBe after
        assertFailsWith<IllegalStateException> { knotengruen.start() }
    }

    @Test
    fun `a close that throws still closes the runtime`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.start()
        knotengruen.advanced.withRuntime { events.on("flows:stopped") { error("listener failed") } }
        assertFailsWith<IllegalStateException> { knotengruen.close() }.message shouldBe "listener failed"
        knotengruen.state.value shouldBe Knotengruen.State.CLOSED
        assertFailsWith<IllegalStateException> { knotengruen.start() }.message shouldBe "Knotengruen has been closed"
        knotengruen.close() // idempotent
    }

    /** In-memory [FlowStorage]. */
    private class MemoryStorage(var flows: KgArray, var credentials: KgObject = KgObject()) : FlowStorage {
        override suspend fun getFlows(): KgArray = flows
        override suspend fun saveFlows(flows: KgArray) {
            this.flows = flows
        }
        override suspend fun getCredentials(): KgObject = credentials
        override suspend fun saveCredentials(credentials: KgObject) {
            this.credentials = credentials
        }
    }

    private val missingTypeFlows =
        """[{"id":"t1","type":"tab"},{"id":"m","type":"mqtt in","z":"t1","wires":[]}]"""

    @Test
    fun `flows deployed after a start failed with missing types run without another start`() = runTest {
        val knotengruen = testKnotengruen { storage = MemoryStorage(KgJson.parse(missingTypeFlows) as KgArray) }
        val debug = collected(knotengruen.debugMessages)
        assertFailsWith<MissingTypesException> { knotengruen.start() }.types shouldBe listOf("mqtt in")
        knotengruen.state.value shouldNotBe Knotengruen.State.STARTED
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        advanceUntilIdle()
        knotengruen.state.value shouldBe Knotengruen.State.STARTED
        debug.single()["msg"] shouldBe KgString(">HELLO")
        knotengruen.close()
    }

    @Test
    fun `reload after a start failed with missing types starts the repaired flows`() = runTest {
        val storage = MemoryStorage(KgJson.parse(missingTypeFlows) as KgArray)
        val knotengruen = testKnotengruen { this.storage = storage }
        val debug = collected(knotengruen.debugMessages)
        assertFailsWith<MissingTypesException> { knotengruen.start() }
        storage.flows = KgJson.parse(INJECT_UPPER_DEBUG) as KgArray
        knotengruen.reload()
        advanceUntilIdle()
        knotengruen.state.value shouldBe Knotengruen.State.STARTED
        debug.size shouldBe 1
        knotengruen.close()
    }

    @Test
    fun `stop cancels the start remembered after missing types`() = runTest {
        val knotengruen = testKnotengruen { storage = MemoryStorage(KgJson.parse(missingTypeFlows) as KgArray) }
        assertFailsWith<MissingTypesException> { knotengruen.start() }
        knotengruen.stop()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.state.value shouldNotBe Knotengruen.State.STARTED
        knotengruen.advanced.runtime.started shouldBe false
        knotengruen.close()
    }

    @Test
    fun `a throwing logger does not break nodes, timers or the lifecycle`() = runTest {
        var calls = 0
        val knotengruen = testKnotengruen {
            logger(LogLevel.INFO) {
                calls++
                error("logger broken")
            }
        }
        val errors = collected(knotengruen.uncaughtErrors)
        val warnings = collected(knotengruen.logs(LogLevel.WARN))
        knotengruen.setFlows(INJECT_UPPER_DEBUG.replace("\"payload\":\"hello\"", "\"payload\":\"\""))
        knotengruen.start()
        advanceUntilIdle()
        errors.single().message shouldBe "empty payload"
        warnings.filter { it.message.contains("logger broken") }.size shouldBe 1
        knotengruen.stop()
        knotengruen.close()
        knotengruen.state.value shouldBe Knotengruen.State.CLOSED
        (calls > 2) shouldBe true
    }

    @Test
    fun `setFlows credentials replace those of the named nodes only, like Node-RED`() = runTest {
        val knotengruen = testKnotengruen()
        val flows = """[{"id":"t1","type":"tab"},{"id":"a","type":"uppercase","z":"t1","wires":[]},
            {"id":"b","type":"uppercase","z":"t1","wires":[]}]"""
        fun creds(json: String) = KgJson.parse(json) as KgObject
        knotengruen.setFlows(flows, creds("""{"a":{"token":"a1"},"b":{"token":"b1"}}"""))
        knotengruen.setFlows(flows, creds("""{"a":{"token":"a2"}}"""))
        knotengruen.advanced.withRuntime {
            KgJson.stringify(credentials.get("a")!!) shouldBe """{"token":"a2"}"""
            KgJson.stringify(credentials.get("b")!!) shouldBe """{"token":"b1"}"""
        }
        knotengruen.setFlows("""[{"id":"t1","type":"tab"},{"id":"a","type":"uppercase","z":"t1","wires":[]}]""")
        knotengruen.advanced.withRuntime { credentials.get("b") shouldBe null }
        knotengruen.close()
    }

    private companion object {
        const val DEFAULT_CLOSE_TIMEOUT_MS = 15_000L
    }
}
