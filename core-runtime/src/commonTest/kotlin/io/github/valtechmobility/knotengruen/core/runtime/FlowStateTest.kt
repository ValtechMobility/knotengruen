// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The flow run state of `runtime/lib/flows/index.js` (`state()`, the `runtimeFlowState` setting read by `start`).
 * Node-RED's `flows/index_spec.js` has no flow-state cases (its `settings` stub has no `get`); the expected
 * behaviour is the one recorded from the reference runtime (`admin-embed/contract/record-flow-state.js`).
 */
class FlowStateTest {
    private val flows = """[{"id":"t1","type":"tab"},{"id":"n","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""

    private fun RuntimeFixture.stateNotes(): MutableList<String> {
        val notes = mutableListOf<String>()
        runtime.comms.subscribe { if (it.topic == "notification/runtime-state") notes += KgJson.stringify(it.data) }
        return notes
    }

    private fun RuntimeFixture.infoLines() =
        logs.filter { it.level == LogLevel.INFO }.map { it.msg.toString() }.filter { "flows" in it }

    @Test
    fun `flow state is stop before the start and start while flows run`() = runTest {
        val f = fixture()
        f.runtime.flowState shouldBe "stop"
        f.runtime.start(flowOf(flows))
        f.runtime.flowState shouldBe "start"
        f.runtime.stop()
        f.runtime.flowState shouldBe "stop"
    }

    @Test
    fun `stored runtimeFlowState stop keeps startFlows from starting the nodes`() = runTest {
        val f = fixture()
        val notes = f.stateNotes()
        f.runtime.runtimeFlowState = "stop"
        f.runtime.setFlows(flowOf(flows), revision = "r1")
        f.logs.clear()
        f.runtime.startFlows()
        f.runtime.flowState shouldBe "stop"
        f.runtime.started shouldBe false
        assertNull(f.runtime.getNode("n"))
        f.probe.created shouldBe emptyList()
        f.infoLines() shouldContainExactly listOf("Stopped flows")
        notes.last() shouldBe """{"state":"stop"}"""
    }

    @Test
    fun `stopping and starting with runtimeFlowState keeps the deployed flows`() = runTest {
        val f = fixture()
        val notes = f.stateNotes()
        f.runtime.start(flowOf(flows))
        f.runtime.runtimeFlowState = "stop"
        f.runtime.stop()
        f.runtime.flowState shouldBe "stop"
        assertNull(f.runtime.getNode("n"))
        f.runtime.flows.items.size shouldBe 2
        notes.last() shouldBe """{"state":"stop"}"""
        f.runtime.runtimeFlowState = "start"
        f.runtime.startFlows()
        f.runtime.flowState shouldBe "start"
        assertNotNull(f.runtime.getNode("n"))
        notes.last() shouldBe """{"state":"start"}"""
        f.runtime.stop()
    }

    @Test
    fun `a deploy while flows are stopped saves the flows without starting them`() = runTest {
        val f = fixture()
        val notes = f.stateNotes()
        f.runtime.start(flowOf(flows))
        f.runtime.runtimeFlowState = "stop"
        f.runtime.stop()
        notes.clear()
        f.logs.clear()
        f.runtime.setFlows(flowOf(flows.replace("\"x\":1", "\"x\":2")), type = DeployType.NODES, revision = "r2")
        f.runtime.flowState shouldBe "stop"
        assertNull(f.runtime.getNode("n"))
        f.infoLines() shouldContainExactly listOf("Updated flows")
        notes shouldBe emptyList()
        KgJson.stringify(f.runtime.comms.retained().single { it.topic == "notification/runtime-deploy" }.data) shouldBe
            """{"revision":"r2"}"""
    }

    @Test
    fun `a forced load while flows are stopped reports the stopped state as part of the deploy`() = runTest {
        val f = fixture()
        val notes = f.stateNotes()
        f.runtime.start(flowOf(flows))
        f.runtime.runtimeFlowState = "stop"
        f.runtime.stop()
        notes.clear()
        f.logs.clear()
        f.runtime.setFlows(flowOf(flows), revision = "r3", isLoad = true, forceStart = true)
        f.runtime.flowState shouldBe "stop"
        assertNull(f.runtime.getNode("n"))
        // Node-RED: no "Updated flows" for a load; start() logs the stopped state
        f.infoLines() shouldContainExactly listOf("Stopped flows")
        notes shouldContainExactly listOf("""{"state":"stop","deploy":true}""")
    }

    @Test
    fun `a forced load with runtimeFlowState start restarts the flows`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(flows))
        f.logs.clear()
        f.runtime.setFlows(flowOf(flows), revision = "r4", isLoad = true, forceStart = true)
        f.runtime.flowState shouldBe "start"
        assertNotNull(f.runtime.getNode("n"))
        f.infoLines() shouldContainExactly listOf("Stopping flows", "Stopped flows", "Starting flows", "Started flows")
        f.runtime.stop()
    }

    @Test
    fun `starting again while started restarts nothing but reports the state`() = runTest {
        val f = fixture()
        val notes = f.stateNotes()
        f.runtime.start(flowOf(flows))
        notes.clear()
        f.logs.clear()
        f.runtime.startFlows()
        f.probe.created shouldContainExactly listOf("n")
        f.infoLines() shouldContainExactly listOf("Starting flows", "Started flows")
        notes shouldContainExactly listOf("""{"state":"start"}""")
        f.runtime.stop()
    }

    @Test
    fun `runtimeFlowState in the runtime settings overrides the stored state`() = runTest {
        val f = fixture(settings = """{"runtimeFlowState":"stop"}""")
        f.runtime.runtimeFlowState = "start"
        f.runtime.start(flowOf(flows))
        f.runtime.flowState shouldBe "stop"
        assertNull(f.runtime.getNode("n"))
    }

    @Test
    fun `missing types take precedence over a stopped flow state`() = runTest {
        val f = fixture()
        val notes = f.stateNotes()
        f.runtime.runtimeFlowState = "stop"
        f.runtime.start(flowOf("""[{"id":"t1","type":"tab"},{"id":"n","z":"t1","type":"nope","wires":[]}]"""))
        // like Node-RED: started with state "start", waiting for the types
        f.runtime.flowState shouldBe "start"
        (KgJson.parse(notes.last()) as KgObject)["error"] shouldBe KgString("missing-types")
    }
}
