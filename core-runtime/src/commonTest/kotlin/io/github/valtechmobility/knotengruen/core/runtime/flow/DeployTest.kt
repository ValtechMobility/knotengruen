// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Modified ("nodes"/"flows") deploys: ports of the partial-deploy cases of `flows/index_spec.js` and the
 * diff-related cases of `flows/Flow_spec.js`, plus behaviour read from `flows/index.js` `stop`/`start`.
 */
class DeployTest {
    private val base = """{"id":"t1","type":"tab"},
        {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
        {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]},
        {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]}"""

    @Test
    fun `setFlows - updates existing flows with partial deployment - nodes`() = runTest {
        val f = fixture()
        val original = """{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"t1","type":"tab"}"""
        f.runtime.start(flowOf("[$original]"))
        val t1 = f.runtime.activeFlow("t1")!!
        val global = f.runtime.activeFlow("global")!!
        val newConfig = flowOf(
            """[$original,{"id":"t1-2","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"t2","type":"tab"},
            {"id":"t2-1","x":10,"y":10,"z":"t2","type":"test","wires":[]}]"""
        )
        f.runtime.setFlows(newConfig, type = DeployType.NODES)
        f.runtime.flows.deepEquals(newConfig) shouldBe true
        assertSame(t1, f.runtime.activeFlow("t1")) // updated, not recreated
        assertSame(global, f.runtime.activeFlow("global"))
        f.probe.created shouldContainExactly listOf("t1-1", "t1-2", "t2-1")
        f.probe.stoppedOrder shouldBe emptyList()
        f.logs.map { it.msg }.filter { it is String && "modified" in it } shouldContainExactly
            listOf(
                "Stopping modified nodes",
                "Stopped modified nodes",
                "Starting modified nodes",
                "Started modified nodes"
            )
        f.runtime.stop()
    }

    @Test
    fun `setFlows - updates existing flows with partial deployment - flows`() = runTest {
        val f = fixture()
        val original = """{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"t1","type":"tab"}"""
        f.runtime.start(flowOf("[$original]"))
        val t1 = f.runtime.activeFlow("t1")!!
        val newConfig = flowOf(
            """[$original,{"id":"t1-2","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"t2","type":"tab"},
            {"id":"t2-1","x":10,"y":10,"z":"t2","type":"test","wires":[]}]"""
        )
        f.runtime.setFlows(newConfig, type = DeployType.FLOWS)
        f.runtime.flows.deepEquals(newConfig) shouldBe true
        assertSame(t1, f.runtime.activeFlow("t1"))
        f.probe.created shouldContainExactly listOf("t1-1", "t1-2", "t2-1")
        f.runtime.stop()
    }

    @Test
    fun `start - rewires nodes specified by diff`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("[$base]"))
        f.probe.created.size shouldBe 3
        val rewired = base.replace("""[["3"]]""", "[]")
        f.runtime.setFlows(flowOf("[$rewired]"), type = DeployType.NODES)
        f.probe.created.size shouldBe 3
        f["2"].receive(objOf("""{"payload":"x"}"""))
        advanceUntilIdle()
        f["2"].handled shouldBe 1
        f["3"].handled shouldBe 0
        f.runtime.stop()
    }

    @Test
    fun `stop - stops specified nodes`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("[$base]"))
        f.runtime.activeFlow("t1")!!.stop(listOf("2"), emptySet())
        f.probe.stoppedOrder shouldContainExactly listOf("2")
        assertNull(f.runtime.getNode("2"))
        assertSame(f["1"], f.runtime.getNode("1"))
        f.runtime.stop()
    }

    @Test
    fun `getNode - does not pass to parent if cancelBubble set`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("""[$base,{"id":"4","z":"t1","type":"test","foo":"a"},{"id":"g","type":"test"}]"""))
        val flow = f.runtime.activeFlow("t1")!!
        flow.activeNodes.size shouldBe 4
        flow.getNode("1")!!.id shouldBe "1"
        assertNull(flow.getNode("g", cancelBubble = true))
        flow.getNode("g", cancelBubble = false)!!.id shouldBe "g"
        assertNull(flow.getNode("", cancelBubble = false))
        f.runtime.stop()
    }

    @Test
    fun `nodes deploy restarts changed nodes, removes deleted nodes and keeps linked nodes running`() = runTest {
        val f = fixture()
        val cleared = mutableListOf<String>()
        f.runtime.events.on("node-status") { e ->
            if ((e as KgObject)["status"] ==
                KgUndefined
            ) {
                cleared += (e["id"] as KgString).value
            }
        }
        f.runtime.start(flowOf("""[$base,{"id":"4","x":10,"y":10,"z":"t1","type":"test","wires":[]}]"""))
        f.runtime.setFlows(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"b","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]}]"""
            ),
            type = DeployType.NODES
        )
        f.probe.stoppedOrder shouldContainExactlyInAnyOrder listOf("2", "4")
        f["4"].removedFlag shouldBe true
        cleared shouldContainExactly listOf("4")
        f.probe.created shouldContainExactly listOf("1", "2", "3", "4", "2")
        f["2"].config["foo"] shouldBe KgString("b")
        f["1"].receive(objOf("{}"))
        advanceUntilIdle()
        f["3"].handled shouldBe 1
        f.runtime.stop()
    }

    @Test
    fun `flows deploy also restarts linked and rewired nodes`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("""[$base,{"id":"4","x":10,"y":10,"z":"t1","type":"test","wires":[]}]"""))
        val old = f.probe.nodes.toMap()
        f.runtime.setFlows(
            flowOf("""[$base,{"id":"4","x":10,"y":10,"z":"t1","type":"test","wires":[["1"]]}]"""),
            type = DeployType.FLOWS
        )
        // 4 is rewired; 1, 2, 3 are (transitively) linked to it
        f.probe.stoppedOrder shouldContainExactlyInAnyOrder listOf("1", "2", "3", "4")
        f.probe.stoppedOrder.forEach { old.getValue(it).removedFlag shouldBe false }
        f.runtime.stop()
    }

    @Test
    fun `nodes deploy restarts a tab whose env changed and stops removed and disabled tabs`() = runTest {
        val f = fixture()
        val t2 = """{"id":"t2","type":"tab"},{"id":"5","x":1,"y":1,"z":"t2","type":"test","wires":[]}"""
        val t3 = """{"id":"t3","type":"tab"},{"id":"6","x":1,"y":1,"z":"t3","type":"test","wires":[]}"""
        f.runtime.start(flowOf("[$base,$t2,$t3]"))
        val old = f.probe.nodes.toMap()
        val envBase = base.replace(
            """{"id":"t1","type":"tab"}""",
            """{"id":"t1","type":"tab","env":[{"name":"A","value":"1","type":"str"}]}"""
        )
        val t2Disabled = t2.replace("\"tab\"", "\"tab\",\"disabled\":true")
        f.runtime.setFlows(flowOf("[$envBase,$t2Disabled]"), type = DeployType.NODES)
        f.probe.stoppedOrder shouldContainExactlyInAnyOrder listOf("1", "2", "3", "5", "6")
        f["5"].removedFlag shouldBe true
        f["6"].removedFlag shouldBe true
        old.getValue("1").removedFlag shouldBe false
        assertNull(f.runtime.activeFlow("t2"))
        assertNull(f.runtime.activeFlow("t3"))
        f["1"].nodeEnv.getSetting("A") shouldBe KgString("1")
        f.runtime.stop()
    }

    @Test
    fun `a changed global-config node forces a full deploy`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("""[$base,{"id":"gc","type":"global-config","env":[]}]"""))
        f.runtime.setFlows(
            flowOf("""[$base,{"id":"gc","type":"global-config","env":[{"name":"X","value":"y","type":"str"}]}]"""),
            type = DeployType.NODES
        )
        f.probe.stoppedOrder shouldContainExactlyInAnyOrder listOf("1", "2", "3", "gc")
        f["1"].nodeEnv.getSetting("X") shouldBe KgString("y")
        f.runtime.stop()
    }

    @Test
    fun `nodes deploy restarts all instances of a changed subflow`() = runTest {
        val f = fixture()
        fun config(foo: String) = flowOf(
            """[{"id":"t1","type":"tab"},
            {"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[["i1"]]},
            {"id":"i1","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
            {"id":"i2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[]},
            {"id":"3","x":10,"y":10,"z":"t1","type":"test","wires":[]},
            {"id":"9","x":10,"y":10,"z":"t1","type":"test","wires":[]},
            {"id":"sf1","type":"subflow","in":[{"wires":[{"id":"s1"}]}],"out":[{"wires":[{"id":"s1","port":0}]}]},
            {"id":"s1","x":10,"y":10,"z":"sf1","type":"test","foo":"$foo","wires":[]}]"""
        )
        f.runtime.start(config("a"))
        f.runtime.setFlows(config("b"), type = DeployType.NODES)
        f.probe.stoppedOrder shouldContainExactlyInAnyOrder listOf("i1-s1", "i2-s1")
        f["i1-s1"].config["foo"] shouldBe KgString("b")
        f["1"].receive(objOf("{}"))
        advanceUntilIdle()
        f["i1-s1"].handled shouldBe 1
        f["3"].handled shouldBe 1
        f.runtime.stop()
    }

    @Test
    fun `flow contexts of nested subflow instances survive a redeploy`() = runTest {
        val f = fixture()
        val config = flowOf(
            """[{"id":"t1","type":"tab"},
            {"id":"i1","x":10,"y":10,"z":"t1","type":"subflow:sfA","wires":[]},
            {"id":"sfA","type":"subflow","in":[],"out":[]},
            {"id":"a1","x":10,"y":10,"z":"sfA","type":"subflow:sfB","wires":[]},
            {"id":"sfB","type":"subflow","in":[],"out":[]},
            {"id":"b1","x":10,"y":10,"z":"sfB","type":"test","wires":[]}]"""
        )
        f.runtime.start(config)
        f["i1-a1-b1"].context.flow.set("x", KgNumber(1.0))
        f["i1-a1-b1"].context.flow.get("\$parent.x") shouldBe KgUndefined
        f.runtime.activeFlow("t1")!!.subflowInstances.getValue("i1").subflowInstances.keys shouldContainExactly
            listOf("i1-a1")
        f.runtime.setFlows(config)
        f["i1-a1-b1"].context.flow.get("x") shouldBe KgNumber(1.0)
        f.runtime.stop()
    }

    @Test
    fun `modified deploys before the first start are applied on start`() = runTest {
        val f = fixture()
        f.runtime.setFlows(flowOf("[$base]"), type = DeployType.NODES)
        f.runtime.started shouldBe false
        f.runtime.startFlows()
        f.probe.created shouldContainExactly listOf("1", "2", "3")
        assertTrue(f.runtime.started)
        f.runtime.stop()
    }
}
