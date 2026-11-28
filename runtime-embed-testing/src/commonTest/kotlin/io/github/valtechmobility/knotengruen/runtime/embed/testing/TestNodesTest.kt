// Kotlin/JS 2.0 rejects names with spaces (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed.testing

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** The `test` node type. */
class TestNodesTest {
    /** src (test) -> change (sets msg.topic) -> sink (test). */
    private val chain = """[
        {"id":"f1","type":"tab"},
        {"id":"src","type":"test","z":"f1","wires":[["c1"]]},
        {"id":"c1","type":"change","z":"f1","rules":[{"t":"set","p":"topic","pt":"msg","to":"seen","tot":"str"}],
         "wires":[["sink"]]},
        {"id":"sink","type":"test","z":"f1","wires":[]}
    ]"""

    private suspend fun TestScope.started(testNodes: TestNodes, flows: String = chain): Knotengruen {
        val knotengruen = Knotengruen {
            nodes(CommonNodes, FunctionNodes, testNodes)
            virtualTime(testScheduler, 0)
        }
        knotengruen.setFlows(flows)
        knotengruen.start()
        return knotengruen
    }

    private fun msg(payload: String) = KgObject().also { it["payload"] = KgString(payload) }

    @Test
    fun `a test node sends into the flow and another records what arrives`() = runTest {
        val testNodes = TestNodes()
        val knotengruen = started(testNodes)
        testNodes.send("src", msg("a"))
        testNodes.send("src", msg("b"))
        val received = testNodes.awaitMessages("sink", 2)
        received.map { it["payload"].toJsString() + "/" + it["topic"].toJsString() } shouldBe listOf("a/seen", "b/seen")
        testNodes.messages("sink") shouldBe received
        testNodes.messages("src") shouldBe emptyList()
        knotengruen.close()
    }

    @Test
    fun `clear forgets the recorded messages`() = runTest {
        val testNodes = TestNodes()
        val knotengruen = started(testNodes)
        testNodes.send("src", msg("a"))
        testNodes.awaitMessages("sink", 1)
        testNodes.clear()
        testNodes.messages("sink") shouldBe emptyList()
        testNodes.send("src", msg("b"))
        testNodes.awaitMessages("sink", 1).single()["payload"].toJsString() shouldBe "b"
        knotengruen.close()
    }

    @Test
    fun `send reaches the node of the current deploy and fails without one`() = runTest {
        val testNodes = TestNodes()
        val knotengruen = started(testNodes)
        knotengruen.setFlows(chain.replace("\"seen\"", "\"again\""))
        testNodes.send("src", msg("a"))
        testNodes.awaitMessages("sink", 1).single()["topic"].toJsString() shouldBe "again"
        val unknown = assertFailsWith<IllegalStateException> { testNodes.send("nope", msg("x")) }
        unknown.message!! shouldContain "nope"
        knotengruen.stop()
        assertFailsWith<IllegalStateException> { testNodes.send("src", msg("x")) }
        knotengruen.close()
    }

    @Test
    fun `the type name can be changed`() = runTest {
        val testNodes = TestNodes(type = "probe")
        testNodes.types.single().type shouldBe "probe"
        testNodes.types.single().nodeSet shouldBe TestNodes.SET_ID
        val knotengruen = started(testNodes, chain.replace("\"type\":\"test\"", "\"type\":\"probe\""))
        testNodes.send("src", msg("a"))
        testNodes.awaitMessages("sink", 1)
        knotengruen.close()
    }
}
