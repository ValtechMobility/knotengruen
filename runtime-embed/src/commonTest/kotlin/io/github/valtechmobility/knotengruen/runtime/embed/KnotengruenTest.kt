// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.runtime.embed

import app.cash.turbine.test
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class KnotengruenTest {
    @Test
    fun `flows run after start and debug output is observable`() = runTest {
        val knotengruen = testKnotengruen()
        val debug = collected(knotengruen.debugMessages)
        val statuses = collected(knotengruen.statuses)
        val events = collected(knotengruen.events)
        val rev = knotengruen.setFlows(INJECT_UPPER_DEBUG)
        advanceUntilIdle()
        debug.size shouldBe 0 // not started yet
        knotengruen.start()
        advanceUntilIdle()
        debug.size shouldBe 1
        debug[0]["id"] shouldBe KgString("dbg")
        debug[0]["name"] shouldBe KgString("out")
        debug[0]["msg"] shouldBe KgString(">HELLO")
        statuses shouldContain NodeStatusUpdate("up", NodeStatus("green", "dot", "hello"))
        events shouldContainExactly listOf(RuntimeEvent.Deployed(rev), RuntimeEvent.FlowsStarted)
        knotengruen.state.value shouldBe Knotengruen.State.STARTED
        knotengruen.close()
    }

    @Test
    fun `setFlows returns Node-RED's revision and getFlows the flows without credentials`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.getFlows().revision shouldBe StorageFixtures.REV_EMPTY
        knotengruen.getFlows().flows.size shouldBe 0
        val flows = KgJson.parse(StorageFixtures.FLOWS_1)
        knotengruen.setFlows(StorageFixtures.FLOWS_1) shouldBe StorageFixtures.REV_1
        knotengruen.getFlows().revision shouldBe StorageFixtures.REV_1
        val withCreds = """[{"id":"t1","type":"tab","label":"Flow 1","credentials":{"secret":"x"}}]"""
        knotengruen.setFlows(withCreds) shouldBe StorageFixtures.REV_2
        KgJson.stringify(knotengruen.getFlows().flows) shouldBe """[{"id":"t1","type":"tab","label":"Flow 1"}]"""
        knotengruen.advanced.withRuntime { credentials.get("t1")!!["secret"] } shouldBe KgString("x")
        flows.toString() shouldContain "inject"
        knotengruen.close()
    }

    @Test
    fun `redeploy of running flows restarts them and emits events in order`() = runTest {
        val knotengruen = testKnotengruen()
        knotengruen.setFlows(INJECT_UPPER_DEBUG)
        knotengruen.start()
        advanceUntilIdle()
        val events = collected(knotengruen.events)
        val debug = collected(knotengruen.debugMessages)
        val rev = knotengruen.setFlows(INJECT_UPPER_DEBUG.replace("\"hello\"", "\"again\""), type = DeployType.NODES)
        advanceUntilIdle()
        events shouldContainExactly
            listOf(RuntimeEvent.FlowsStopped, RuntimeEvent.FlowsStarted, RuntimeEvent.Deployed(rev))
        debug.map { it["msg"] } shouldContainExactly listOf(KgString(">AGAIN"))
        knotengruen.close()
    }

    @Test
    fun `missing node types are rejected with an exception and an event`() = runTest {
        val knotengruen = testKnotengruen()
        val events = collected(knotengruen.events)
        val flow = """[{"id":"t1","type":"tab"},{"id":"a","type":"mqtt in","z":"t1"},{"id":"b","type":"exec","z":"t1"},
            {"id":"c","type":"mqtt in","z":"t1"}]"""
        val e = assertFailsWith<MissingTypesException> { knotengruen.setFlows(flow) }
        e.types shouldContainExactly listOf("mqtt in", "exec")
        events shouldContainExactly listOf(RuntimeEvent.MissingTypes(listOf("mqtt in", "exec")))
        knotengruen.getFlows().flows.size shouldBe 0
        knotengruen.advanced.runtime.comms.retained().last().topic shouldBe "notification/runtime-state"
        knotengruen.close()
    }

    @Test
    fun `invalid flows are rejected`() = runTest {
        val knotengruen = testKnotengruen()
        assertFailsWith<IllegalArgumentException> { knotengruen.setFlows("[{") }.message!! shouldContain
            "invalid flow JSON"
        assertFailsWith<IllegalArgumentException> { knotengruen.setFlows("{}") }
        assertFailsWith<IllegalArgumentException> { knotengruen.setFlows("[1]") }
        knotengruen.close()
    }

    @Test
    fun `KnotengruenConfig clock is Date now of the flows and of log records`() = runTest {
        // R-EMBED-19: a host test binds the clock to the test scheduler
        val start = 1_710_239_400_000L
        val knotengruen = testKnotengruen { clock = KnotengruenClock { start + testScheduler.currentTime } }
        val debug = collected(knotengruen.debugMessages)
        val logs = collected(knotengruen.logs())
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},{"id":"in","type":"inject","z":"t1","once":true,"onceDelay":"2",
               "props":[{"p":"payload"}],"payload":"","payloadType":"date","wires":[["dbg"]]},
               {"id":"dbg","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","wires":[]}]"""
        )
        knotengruen.start()
        runCurrent()
        logs.first { it.message == "Starting flows" }.timestamp shouldBe start
        advanceTimeBy(2_001)
        debug.single()["msg"]?.toJsString() shouldBe (start + 2_000).toString() // the debug sidebar's encoded payload
        knotengruen.advanced.red.clock.nowMillis() shouldBe start + 2_001
        knotengruen.close()
    }

    @Test
    fun `log records are filtered by level and passed to loggers`() = runTest {
        val hooked = mutableListOf<LogEvent>()
        val knotengruen = testKnotengruen { logger(LogLevel.WARN) { hooked += it } }
        val info = collected(knotengruen.logs())
        val warn = collected(knotengruen.logs(LogLevel.WARN))
        val trace = collected(knotengruen.logs(LogLevel.METRIC))
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},{"id":"in","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],
               "payload":"","payloadType":"str","wires":[["up"]]},{"id":"up","type":"uppercase","name":"U","z":"t1","wires":[]}]"""
        )
        knotengruen.start()
        advanceUntilIdle()
        info.map { it.message } shouldContain "Starting flows"
        info.map { it.message } shouldContain "Started flows"
        val error = warn.single()
        error.level shouldBe LogLevel.ERROR
        error.message shouldBe "empty payload"
        error.nodeId shouldBe "up"
        error.nodeType shouldBe "uppercase"
        error.nodeName shouldBe "U"
        error.flowId shouldBe "t1"
        hooked shouldBe warn
        trace.size shouldBe info.size
        knotengruen.close()
    }

    @Test
    fun `errors that reach no catch node are reported with their message`() = runTest {
        val knotengruen = testKnotengruen()
        val errors = collected(knotengruen.uncaughtErrors)
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},{"id":"in","type":"inject","z":"t1","once":true,"props":[{"p":"payload"},{"p":"topic","vt":"str"}],
               "payload":"","payloadType":"str","topic":"t","wires":[["up"]]},{"id":"up","type":"uppercase","z":"t1","wires":[]}]"""
        )
        knotengruen.start()
        advanceUntilIdle()
        val error = errors.single()
        error.nodeId shouldBe "up"
        error.message shouldBe "empty payload"
        error.msg!!["topic"] shouldBe KgString("t")
        assertNull(error.cause)
        // with a catch node the error is handled
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},{"id":"in","type":"inject","z":"t1","once":true,"props":[{"p":"payload"}],
               "payload":"","payloadType":"str","wires":[["up"]]},{"id":"up","type":"uppercase","z":"t1","wires":[]},
               {"id":"c","type":"catch","z":"t1","wires":[]}]"""
        )
        advanceUntilIdle()
        errors.size shouldBe 1
        knotengruen.close()
    }

    @Test
    fun `exceptions thrown by nodes carry the cause`() = runTest {
        val boom = io.github.valtechmobility.knotengruen.core.model.NodeType("boom", "acme/boom") { env ->
            object : io.github.valtechmobility.knotengruen.core.model.KgNode(env) {
                override suspend fun onInput(
                    msg: KgObject,
                    send: io.github.valtechmobility.knotengruen.core.model.Send,
                    done: io.github.valtechmobility.knotengruen.core.model.Done,
                ) = throw IllegalStateException("kaputt")
            }
        }
        val knotengruen = testKnotengruen { nodeTypes(boom) }
        val errors = collected(knotengruen.uncaughtErrors)
        knotengruen.setFlows(
            """[{"id":"in","type":"inject","once":true,"wires":[["b"]]},{"id":"b","type":"boom","wires":[]}]"""
        )
        knotengruen.start()
        advanceUntilIdle()
        errors.single().message shouldBe "Error: kaputt"
        (errors.single().cause as IllegalStateException).message shouldBe "kaputt"
        knotengruen.close()
    }

    @Test
    fun `lifecycle calls are idempotent and fail after close`() = runTest {
        val knotengruen = testKnotengruen()
        // Turbine (D43): each lifecycle change is observed exactly once, nothing else is emitted
        knotengruen.events.test {
            knotengruen.state.test {
                awaitItem() shouldBe Knotengruen.State.CREATED
                knotengruen.stop() // not started: no-op
                knotengruen.start()
                knotengruen.start()
                awaitItem() shouldBe Knotengruen.State.STARTED
                knotengruen.stop()
                knotengruen.stop()
                awaitItem() shouldBe Knotengruen.State.STOPPED
                knotengruen.start()
                awaitItem() shouldBe Knotengruen.State.STARTED
            }
            awaitItem() shouldBe RuntimeEvent.FlowsStarted
            awaitItem() shouldBe RuntimeEvent.FlowsStopped
            awaitItem() shouldBe RuntimeEvent.FlowsStarted
            expectNoEvents()
        }
        knotengruen.close()
        knotengruen.close()
        knotengruen.state.value shouldBe Knotengruen.State.CLOSED
        assertFailsWith<IllegalStateException> { knotengruen.start() }
        assertFailsWith<IllegalStateException> { knotengruen.setFlows("[]") }
        assertFailsWith<IllegalStateException> { knotengruen.getFlows() }
        assertFailsWith<IllegalStateException> { knotengruen.advanced.withRuntime { } }
        assertFailsWith<IllegalStateException> { knotengruen.reload() }
    }

    @Test
    fun `reload needs a storage`() = runTest {
        val knotengruen = testKnotengruen()
        assertFailsWith<IllegalStateException> { knotengruen.reload() }.message!! shouldContain "FlowStorage"
        knotengruen.close()
    }

    @Test
    fun `settings helpers fill the runtime settings`() = runTest {
        val knotengruen = testKnotengruen {
            userDir = "/data/kg"
            nodeMessageBufferMaxLength = 10
            nodeCloseTimeout = 500
            debugMaxLength = 20
            functionGlobalContext = KgObject().also { it["a"] = KgString("b") }
            contextStorage = KgJson.parse("""{"default":{"module":"memory"}}""") as KgObject
            setting("custom", listOf(1, "x"))
            userDir shouldBe "/data/kg"
            nodeMessageBufferMaxLength shouldBe 10
            nodeCloseTimeout shouldBe 500
            debugMaxLength shouldBe 20
            functionGlobalContext!!["a"] shouldBe KgString("b")
            contextStorage!!.containsKey("default") shouldBe true
            debugMaxLength = null
            userDir = null
            contextStorage = null
        }
        val settings = knotengruen.advanced.red.settings
        settings["nodeMessageBufferMaxLength"].toString() shouldBe "10"
        settings["nodeCloseTimeout"].toString() shouldBe "500"
        settings.has("debugMaxLength") shouldBe false
        settings.has("userDir") shouldBe false
        settings.has("contextStorage") shouldBe false
        KgJson.stringify(settings["custom"]) shouldBe """[1,"x"]"""
        knotengruen.nodeTypes.map { it.type } shouldContain "uppercase"
        knotengruen.nodeModules.size shouldBe 2
        knotengruen.close()
    }

    @Test
    fun `the API can be used from any dispatcher with the default runtime dispatcher`() = runTest {
        val knotengruen = Knotengruen {
            nodes(io.github.valtechmobility.knotengruen.nodes.common.CommonNodes)
            nodeTypes(UpperCaseNode.type)
        }
        withContext(Dispatchers.Default) {
            withTimeout(10.seconds) {
                knotengruen.setFlows(INJECT_UPPER_DEBUG.replace("\"onceDelay\":0.1", "\"onceDelay\":0.01"))
                val first = async(start = CoroutineStart.UNDISPATCHED) { knotengruen.debugMessages.first() }
                knotengruen.start()
                first.await()["msg"] shouldBe KgString(">HELLO")
                knotengruen.close()
            }
        }
    }
}
