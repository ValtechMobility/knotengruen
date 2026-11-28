// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Port of `test/nodes/core/common/60-link_spec.js` (helper nodes with input handlers are [FuncNode]s). */
class LinkNodeTest {
    private val types = listOf(LinkInNode.type, LinkOutNode.type, LinkCallNode.type, CatchNode.type, FuncNode.type)

    private suspend fun TestScope.load(flow: String) = NodeTestHelper(this).also { it.load(types, flow) }

    @Test
    fun `should be loaded (link in)`() = runTest {
        val helper = load("""[{"id":"n1","type":"link in","name":"link-in"}]""")
        helper.getNode("n1")!!.name shouldBe "link-in"
        helper.unload()
    }

    @Test
    fun `should be loaded (link out)`() = runTest {
        val helper = load("""[{"id":"n1","type":"link out","name":"link-out"}]""")
        helper.getNode("n1")!!.name shouldBe "link-out"
        helper.unload()
    }

    @Test
    fun `should be linked`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"link out","name":"link-out","links":["n2"]},
               {"id":"n2","type":"link in","name":"link-in","wires":[["n3"]]},{"id":"n3","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive(msgOf("""{"payload":"hello"}"""))
        helper.helperNode("n3").awaitMessage()["payload"] shouldBe KgString("hello")
        helper.unload()
    }

    @Test
    fun `should be linked to multiple nodes`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"link out","name":"link-out","links":["n2","n3"]},
               {"id":"n2","type":"link in","name":"link-in0","wires":[["n4"]]},
               {"id":"n3","type":"link in","name":"link-in1","wires":[["n4"]]},{"id":"n4","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive(msgOf("""{"payload":"hello"}"""))
        helper.helperNode("n4").awaitMessages(2).forEach { it["payload"] shouldBe KgString("hello") }
        helper.unload()
    }

    @Test
    fun `should be linked from multiple nodes`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"link out","name":"link-out0","links":["n3"]},
               {"id":"n2","type":"link out","name":"link-out1","links":["n3"]},
               {"id":"n3","type":"link in","name":"link-in","wires":[["n4"]]},{"id":"n4","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive(msgOf("""{"payload":"hello"}"""))
        helper.getNode("n2")!!.receive(msgOf("""{"payload":"hello"}"""))
        helper.helperNode("n4").awaitMessages(2).forEach { it["payload"] shouldBe KgString("hello") }
        helper.unload()
    }

    @Test
    fun `link-call node - should call static link-in node and get response`() = runTest {
        val helper = load(
            """[{"id":"link-in-1","type":"link in","wires":[["func"]]},
               {"id":"func","type":"test-func","op":"set123","wires":[["link-out-1"]]},
               {"id":"link-out-1","type":"link out","mode":"return"},
               {"id":"link-call","type":"link call","links":["link-in-1"],"wires":[["n4"]]},{"id":"n4","type":"helper"}]"""
        )
        helper.getNode("link-call")!!.receive(msgOf("""{"payload":"hello"}"""))
        val msg = helper.helperNode("n4").awaitMessage()
        msg["payload"] shouldBe KgString("123")
        msg.containsKey("_linkSource") shouldBe false
        helper.unload()
    }

    @Test
    fun `link-call node - should call link-in node by name and get response`() = runTest {
        val helper = load(
            """[{"id":"tab-flow-1","type":"tab","label":"Flow 1"},{"id":"tab-flow-2","type":"tab","label":"Flow 2"},
               {"id":"link-in-1","z":"tab-flow-1","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"link-in-2","z":"tab-flow-2","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"func","z":"tab-flow-1","type":"test-func","op":"double","wires":[["link-out-1"]]},
               {"id":"link-out-1","z":"tab-flow-1","type":"link out","mode":"return"},
               {"id":"link-call","z":"tab-flow-1","type":"link call","linkType":"dynamic","links":[],"wires":[["n4"]]},
               {"id":"n4","z":"tab-flow-1","type":"helper"}]"""
        )
        helper.getNode("link-call")!!.receive(msgOf("""{"payload":1234,"target":"double payload"}"""))
        helper.helperNode("n4").awaitMessage()["payload"] shouldBe KgNumber(2468.0)
        helper.unload()
    }

    @Test
    fun `link-call node - should timeout waiting for link return`() = runTest {
        val helper = load(
            """[{"id":"tab-flow-1","type":"tab","label":"Flow 1"},
               {"id":"link-in-1","z":"tab-flow-1","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"func","z":"tab-flow-1","type":"test-func","op":"double","wires":[["link-out-1"]]},
               {"id":"link-out-1","z":"tab-flow-1","type":"link out","mode":""},
               {"id":"link-call","z":"tab-flow-1","type":"link call","linkType":"static","timeout":"0.5","links":["link-in-1"],"wires":[["n4"]]},
               {"id":"catch-all","z":"tab-flow-1","type":"catch","scope":["link-call"],"uncaught":true,"wires":[["n4"]]},
               {"id":"n4","z":"tab-flow-1","type":"helper"}]"""
        )
        helper.getNode("link-call")!!.receive(msgOf("""{"payload":"hello","target":"double payload"}"""))
        val msg = helper.helperNode("n4").awaitMessage()
        currentTime shouldBe 500
        msg["target"] shouldBe KgString("double payload")
        val error = msg["error"] as KgObject
        error["message"] shouldBe KgString("timeout")
        (error["source"] as KgObject)["id"] shouldBe KgString("link-call")
        msg["payload"] shouldBe KgString("hello")
        helper.unload()
    }

    private suspend fun TestScope.assertMultipleTargets(flow: String) {
        val helper = load(flow)
        helper.getNode("link-call")!!.receive(msgOf("""{"payload":"hello","target":"double payload"}"""))
        val msg = helper.helperNode("n4").awaitMessage()
        msg["target"] shouldBe KgString("double payload")
        ((msg["error"] as KgObject)["message"] as KgString).value shouldContain "Multiple link-in nodes"
        (msg["error"] as KgObject).containsKey("source") shouldBe true
        (helper.getNode("func") as FuncNode).calls shouldBe 0
        helper.unload()
    }

    @Test
    fun `link-call node - should raise error due to multiple targets on same tab`() = runTest {
        assertMultipleTargets(
            """[{"id":"tab-flow-1","type":"tab","label":"Flow 1"},
               {"id":"link-in-1","z":"tab-flow-1","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"link-in-2","z":"tab-flow-1","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"func","z":"tab-flow-1","type":"test-func","wires":[["link-out-1"]]},
               {"id":"link-out-1","z":"tab-flow-1","type":"link out","mode":"return"},
               {"id":"link-call","z":"tab-flow-1","type":"link call","linkType":"dynamic","links":[],"wires":[["n4"]]},
               {"id":"catch-all","z":"tab-flow-1","type":"catch","scope":["link-call"],"uncaught":true,"wires":[["n4"]]},
               {"id":"n4","z":"tab-flow-1","type":"helper"}]"""
        )
    }

    @Test
    fun `link-call node - should raise error due to multiple targets on different tabs`() = runTest {
        assertMultipleTargets(
            """[{"id":"tab-flow-1","type":"tab","label":"Flow 1"},{"id":"tab-flow-2","type":"tab","label":"Flow 2"},
               {"id":"tab-flow-3","type":"tab","label":"Flow 3"},
               {"id":"link-in-1","z":"tab-flow-2","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"link-in-2","z":"tab-flow-3","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"func","z":"tab-flow-1","type":"test-func","wires":[["link-out-1"]]},
               {"id":"link-out-1","z":"tab-flow-1","type":"link out","mode":"return"},
               {"id":"link-call","z":"tab-flow-1","type":"link call","linkType":"dynamic","links":[],"wires":[["n4"]]},
               {"id":"catch-all","z":"tab-flow-1","type":"catch","scope":["link-call"],"uncaught":true,"wires":[["n4"]]},
               {"id":"n4","z":"tab-flow-1","type":"helper"}]"""
        )
    }

    // Adapted: helper.setFlows always performs a full deploy (DeployType.NODES runs as full deploy).
    @Test
    fun `link-call node - should not raise error after deploying a name change to a duplicate link-in node`() =
        runTest {
            val flow = """[{"id":"tab-flow-1","type":"tab","label":"Flow 1"},
               {"id":"link-in-1","z":"tab-flow-1","type":"link in","name":"duplicate","wires":[["link-out-1"]]},
               {"id":"link-in-2","z":"tab-flow-1","type":"link in","name":"NAME","wires":[["link-out-1"]]},
               {"id":"link-out-1","z":"tab-flow-1","type":"link out","mode":"return"},
               {"id":"link-call","z":"tab-flow-1","type":"link call","linkType":"dynamic","links":[],"wires":[["n4"]]},
               {"id":"n4","z":"tab-flow-1","type":"helper"}]"""
            val helper = load(flow.replace("NAME", "duplicate"))
            helper.getNode("link-in-2")!!.name shouldBe "duplicate"
            helper.setFlows(flow.replace("NAME", "add"))
            helper.getNode("link-in-2")!!.name shouldBe "add"
            helper.getNode("link-call")!!.receive(msgOf("""{"payload":"hello","target":"add"}"""))
            val msg = helper.helperNode("n4").awaitMessage()
            msg["target"] shouldBe KgString("add")
            msg.containsKey("error") shouldBe false
            helper.unload()
        }

    @Test
    fun `link-call node - should allow nested link-call flows`() = runTest {
        val helper = load(
            """[{"id":"li1","type":"link in","wires":[["m2"]]},{"id":"m2","type":"test-func","op":"x2","wires":[["lo1"]]},
               {"id":"lo1","type":"link out","mode":"return"},
               {"id":"li2","type":"link in","wires":[["m3"]]},{"id":"m3","type":"test-func","op":"x3","wires":[["lo2"]]},
               {"id":"lo2","type":"link out","mode":"return"},
               {"id":"li3","type":"link in","wires":[["link-call-1"]]},
               {"id":"link-call-1","type":"link call","links":["li1"],"wires":[["link-call-2"]]},
               {"id":"link-call-2","type":"link call","links":["li2"],"wires":[["lo3"]]},
               {"id":"lo3","type":"link out","mode":"return"},
               {"id":"link-call","type":"link call","links":["li3"],"wires":[["n4"]]},{"id":"n4","type":"helper"}]"""
        )
        helper.getNode("link-call")!!.receive(msgOf("""{"payload":4}"""))
        helper.helperNode("n4").awaitMessage()["payload"] shouldBe KgNumber(24.0)
        helper.unload()
    }

    // ---- additional cases (not in the spec) --------------------------------------------------------------------

    @Test
    fun `link out in return mode without link source warns`() = runTest {
        val helper =
            load(
                """[{"id":"lo","type":"link out","mode":"return"},{"id":"lo2","type":"link out","mode":"return"},{"id":"lc","type":"test-func"}]"""
            )
        helper.getNode("lo")!!.receive(msgOf("""{"payload":1}"""))
        helper.getNode("lo2")!!.receive(msgOf("""{"_linkSource":[{"id":"x","node":"lc"}]}"""))
        advanceUntilIdle()
        helper.calls("lo").warnings shouldBe listOf("link.errors.missingReturn")
        helper.calls("lo2").warnings shouldBe listOf("link.errors.missingReturn")
        helper.unload()
    }

    @Test
    fun `link in receives events emitted for it`() = runTest {
        val helper = load("""[{"id":"li","type":"link in","event":"e","wires":[["h"]]},{"id":"h","type":"helper"}]""")
        helper.runtime.events.emit("node:li", msgOf("""{"payload":1}"""))
        val msg = helper.helperNode("h").awaitMessage()
        msg["payload"] shouldBe KgNumber(1.0)
        msg["_event"] shouldBe KgString("e")
        helper.unload()
    }

    @Test
    fun `link call reports unknown targets, static names and late returns`() = runTest {
        val helper = load(
            """[{"id":"li","type":"link in","name":"named","wires":[]},
               {"id":"c1","type":"link call","links":"missing","timeout":"x","wires":[["h"]]},
               {"id":"c2","type":"link call","links":["named"],"wires":[["h"]]},
               {"id":"c3","type":"link call","linkType":"dynamic","links":[],"wires":[["h"]]},
               {"id":"h","type":"helper"}]"""
        )
        helper.getNode("c1")!!.receive(msgOf("{}"))
        helper.getNode("c2")!!.receive(msgOf("{}"))
        helper.getNode("c3")!!.receive(msgOf("{}"))
        advanceUntilIdle()
        helper.errorCalls.map { it.first to it.second.message } shouldBe listOf(
            "c1" to "Error: target link-in node 'missing' not found",
            "c2" to "Error: target link-in node 'named' not found",
            "c3" to "Error: target link-in node '' not found"
        )
        (
            helper.getNode(
                "c1"
            ) as LinkCallNode
            ).returnLinkMessage("unknown", msgOf("""{"payload":"late","_linkSource":[]}"""))
        val msg = helper.helperNode("h").awaitMessage()
        msg["payload"] shouldBe KgString("late")
        assertNull(msg["_linkSource"].takeIf { msg.containsKey("_linkSource") })
        helper.unload()
    }

    @Test
    fun `link call by name ignores link-in nodes inside subflow instances`() = runTest {
        val helper = load(
            """[{"id":"t1","type":"tab"},{"id":"t2","type":"tab"},
               {"id":"sf1","type":"subflow","name":"S","in":[],"out":[]},
               {"id":"sli","z":"sf1","type":"link in","name":"double payload","x":1,"y":1,"wires":[]},
               {"id":"inst","z":"t2","type":"subflow:sf1","x":1,"y":1,"wires":[]},
               {"id":"link-in-1","z":"t1","type":"link in","name":"double payload","wires":[["func"]]},
               {"id":"func","z":"t1","type":"test-func","op":"double","wires":[["link-out-1"]]},
               {"id":"link-out-1","z":"t1","type":"link out","mode":"return"},
               {"id":"link-call","z":"t2","type":"link call","linkType":"dynamic","links":[],"wires":[["n4"]]},
               {"id":"n4","z":"t2","type":"helper"}]"""
        )
        helper.getNode("link-call")!!.receive(msgOf("""{"payload":1234,"target":"double payload"}"""))
        helper.helperNode("n4").awaitMessage()["payload"] shouldBe KgNumber(2468.0)
        helper.errorCalls shouldBe emptyList()
        helper.unload()
    }

    @Test
    fun `static link call does not resolve targets by name`() = runTest {
        val helper = load(
            """[{"id":"t1","type":"tab"},{"id":"t2","type":"tab"},
               {"id":"li1","z":"t1","type":"link in","name":"gone","wires":[]},
               {"id":"li2","z":"t1","type":"link in","name":"gone","wires":[]},
               {"id":"c","z":"t2","type":"link call","linkType":"static","links":["gone"],"wires":[]}]"""
        )
        helper.getNode("c")!!.receive(msgOf("{}"))
        advanceUntilIdle()
        helper.errorCalls.map { it.first to it.second.message } shouldBe
            listOf("c" to "Error: target link-in node 'gone' not found")
        helper.unload()
    }

    @Test
    fun `link call without links fails to construct`() = runTest {
        val helper = load("""[{"id":"c","type":"link call"}]""")
        assertNull(helper.getNode("c"))
        helper.unload()
    }

    @Test
    fun `jsParseFloat follows JS`() {
        jsParseFloat(" 1.5s") shouldBe 1.5
        jsParseFloat("-Infinityx") shouldBe Double.NEGATIVE_INFINITY
        jsParseFloat("Infinity") shouldBe Double.POSITIVE_INFINITY
        jsParseFloat(".5e1") shouldBe 5.0
        assertFailsWith<AssertionError> { jsParseFloat("x").isNaN() shouldBe false }
    }
}
