// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of test/nodes/core/function/rbe_spec.js (all 14 cases), filter state in memory (Node-RED). */
class FilterNodeTest : FilterNodeSpec(stateInContext = false)

/**
 * The rbe_spec.js cases, run by [FilterNodeTest] and, with the state in node context, by
 * `FilterNodeStateInContextTest`. With the state in context the default store keeps values as JSON (like
 * `localfilesystem`) and `run` restarts the flows before every message after the first (a full deploy of the same
 * flows: the filter is unchanged), so each message is filtered against the state read back from the store.
 */
abstract class FilterNodeSpec(private val stateInContext: Boolean) {
    protected val types = FunctionNodes(filterStateInContext = stateInContext).types.filter { it.type == "rbe" }

    protected fun msgOf(text: String) = KgJson.parse(text) as KgObject

    /** A test helper whose default context store is a [JsonContextStore] when the state is in context. */
    protected fun TestScope.helper(store: JsonContextStore = JsonContextStore()): NodeTestHelper =
        NodeTestHelper(this, if (stateInContext) store.settings() else KgObject())

    /** Loads rbe node `n1` with [props] wired to helper `n2`, sends [inputs] and returns what n2 received (as JSON). */
    private suspend fun TestScope.run(props: String, vararg inputs: String): List<String> {
        val flow = """[{"id":"n1","type":"rbe",$props,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        val helper = helper()
        helper.load(types, flow)
        inputs.forEachIndexed { i, input ->
            if (stateInContext && i > 0) {
                helper.setFlows(flow)
                advanceUntilIdle()
            }
            helper.getNode("n1")!!.receive(msgOf(input))
        }
        advanceUntilIdle()
        val out = helper.calls("n2").received.map { m ->
            // across the restarts of n2
            m.remove("_msgid")
            KgJson.stringify(m)
        }
        helper.unload()
        return out
    }

    @Test
    fun `should be loaded with correct defaults`() = runTest {
        val helper = helper()
        helper.load(types, """[{"id":"n1","type":"rbe","name":"rbe1","wires":[[]]}]""")
        val n1 = helper.getNode("n1") as FilterNode
        n1.name shouldBe "rbe1"
        n1.func shouldBe "rbe"
        n1.gapConfig shouldBe KgString("0")
        helper.unload()
    }

    @Test
    fun `should only send output if payload changes - with multiple topics (rbe)`() = runTest {
        run(
            """"func":"rbe","gap":"0"""",
            """{"payload":"a"}""", """{"payload":"a"}""", """{"payload":"a"}""", """{"payload":2}""",
            """{"payload":2}""",
            """{"payload":{"b":1,"c":2}}""", """{"payload":{"c":2,"b":1}}""", """{"payload":{"c":2,"b":1}}""",
            """{"payload":true}""", """{"payload":false}""", """{"payload":false}""", """{"payload":true}""",
            """{"topic":"a","payload":1}""", """{"topic":"b","payload":1}""", """{"topic":"b","payload":1}""",
            """{"topic":"a","payload":1}""", """{"topic":"c","payload":1}"""
        ) shouldBe listOf(
            """{"payload":"a"}""", """{"payload":2}""", """{"payload":{"b":1,"c":2}}""", """{"payload":true}""",
            """{"payload":false}""", """{"payload":true}""", """{"topic":"a","payload":1}""",
            """{"topic":"b","payload":1}""",
            """{"topic":"c","payload":1}"""
        )
    }

    @Test
    fun `should ignore multiple topics if told to (rbe)`() = runTest {
        run(
            """"func":"rbe","gap":"0","septopics":false""",
            """{"topic":"a","payload":"a"}""", """{"topic":"b","payload":"a"}""", """{"topic":"c","payload":"a"}""",
            """{"topic":"a","payload":2}""", """{"topic":"b","payload":2}""", """{"payload":{"b":1,"c":2}}""",
            """{"payload":{"c":2,"b":1}}""", """{"payload":{"c":2,"b":1}}""", """{"topic":"a","payload":true}""",
            """{"topic":"b","payload":false}""", """{"topic":"c","payload":false}""",
            """{"topic":"d","payload":true}""",
            """{"topic":"a","payload":1}""", """{"topic":"b","payload":1}""", """{"topic":"c","payload":1}""",
            """{"topic":"d","payload":1}""", """{"topic":"a","payload":2}"""
        ) shouldBe listOf(
            """{"topic":"a","payload":"a"}""",
            """{"topic":"a","payload":2}""",
            """{"payload":{"b":1,"c":2}}""",
            """{"topic":"a","payload":true}""",
            """{"topic":"b","payload":false}""",
            """{"topic":"d","payload":true}""",
            """{"topic":"a","payload":1}""",
            """{"topic":"a","payload":2}"""
        )
    }

    @Test
    fun `should only send output if another chosen property changes - foo (rbe)`() = runTest {
        run(
            """"func":"rbe","gap":"0","property":"foo"""",
            """{"foo":"a"}""", """{"payload":"a"}""", """{"foo":"a"}""", """{"payload":"a"}""", """{"foo":"a"}""",
            """{"foo":"b"}""", """{"foo":{"b":1,"c":2}}""", """{"foo":{"c":2,"b":1}}""", """{"payload":{"c":2,"b":1}}"""
        ) shouldBe listOf("""{"foo":"a"}""", """{"foo":"b"}""", """{"foo":{"b":1,"c":2}}""")
    }

    @Test
    fun `should only send output if payload changes - ignoring first value (rbei)`() = runTest {
        run(
            """"func":"rbei","gap":"0"""",
            """{"payload":"a","topic":"a"}""",
            """{"payload":"a","topic":"b"}""",
            """{"payload":"a","topic":"a"}""",
            """{"payload":"b","topic":"a"}""",
            """{"payload":"b","topic":"b"}""",
            """{"payload":"c","topic":"a"}""",
            """{"payload":"c","topic":"b"}"""
        ) shouldBe listOf(
            """{"payload":"b","topic":"a"}""",
            """{"payload":"b","topic":"b"}""",
            """{"payload":"c","topic":"a"}""",
            """{"payload":"c","topic":"b"}"""
        )
    }

    @Test
    fun `should send output if queue is reset (rbe)`() = runTest {
        run(
            """"func":"rbe","gap":"0"""",
            """{"topic":"a","payload":"a"}""", """{"topic":"a","payload":"a"}""", """{"topic":"b","payload":"b"}""",
            """{"reset":true}""", """{"topic":"a","payload":"a"}""", """{"topic":"b","payload":"b"}""",
            """{"topic":"b","payload":"b"}""", """{"topic":"b","reset":""}""", """{"topic":"b","payload":"b"}""",
            """{"topic":"a","payload":"a"}""", """{"reset":""}""", """{"topic":"b","payload":"b"}""",
            """{"topic":"a","payload":"a"}""", """{"topic":"c"}""", """{"topic":"b","payload":"b"}""",
            """{"topic":"a","payload":"a"}""", """{"topic":"c","payload":"c"}"""
        ).map { (KgJson.parse(it) as KgObject)["payload"].toString() } shouldBe
            listOf("a", "b", "a", "b", "b", "b", "a", "c").map { "KgString(value=$it)" }
    }

    private fun payloads(vararg p: String) = p.map { """{"payload":$it}""" }.toTypedArray()

    @Test
    fun `should only send output if x away from original value (deadbandEq)`() = runTest {
        run(
            """"func":"deadbandEq","gap":"10","inout":"out"""",
            *payloads("0", "2", "4", "6", "8", "10", "15", "20")
        ) shouldBe
            payloads("0", "10", "20").toList()
    }

    @Test
    fun `should only send output if more than x away from original value (deadband)`() = runTest {
        run(
            """"func":"deadband","gap":"10"""",
            *payloads("0", "2", "4", "\"6 deg\"", "8", "20", "15", "\"5 deg\"")
        ) shouldBe
            payloads("0", "20", "\"5 deg\"").toList()
    }

    @Test
    fun `should only send output if more than x% away from original value (deadband)`() = runTest {
        run(""""func":"deadband","gap":"10%"""", *payloads("100", "95", "105", "111", "120", "135")) shouldBe
            payloads("100", "111", "135").toList()
    }

    @Test
    fun `should warn if no number found in deadband mode`() = runTest {
        val helper = helper()
        helper.load(
            types,
            """[{"id":"n1","type":"rbe","func":"deadband","gap":"10","wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive(msgOf("""{"payload":"banana"}"""))
        advanceUntilIdle()
        helper.helperNode("n2").messages.size shouldBe 0
        val logs = helper.logs.filter { it.type == "rbe" }
        logs.size shouldBe 1
        logs[0].level shouldBe LogLevel.WARN
        logs[0].id shouldBe "n1"
        logs[0].msg.toString() shouldBe "rbe.warn.nonumber"
        helper.unload()
    }

    @Test
    fun `should not send output if x away or greater from original value (narrowbandEq)`() = runTest {
        run(
            """"func":"narrowbandEq","gap":"10","inout":"out","start":"1"""",
            *payloads("100", "0", "10", "5", "15", "10", "20", "25")
        ) shouldBe payloads("0", "5", "10").toList()
    }

    @Test
    fun `should not send output if more than x away from original value (narrowband)`() = runTest {
        run(
            """"func":"narrowband","gap":"10"""",
            *payloads("0", "20", "40", "\"6 deg\"", "18", "20", "50", "\"5 deg\"")
        ) shouldBe
            payloads("0", "\"6 deg\"", "\"5 deg\"").toList()
    }

    @Test
    fun `should send output if gap is 0 and input doesnt change (narrowband)`() = runTest {
        run(""""func":"narrowband","gap":"0"""", *payloads("1", "1", "1", "1", "0", "1")) shouldBe
            payloads("1", "1", "1", "1", "1").toList()
    }

    @Test
    fun `should not send output if more than x away from original value (narrowband in step mode)`() = runTest {
        run(
            """"func":"narrowband","gap":"10","inout":"in","start":"500"""",
            *payloads("50", "55", "200", "205")
        ) shouldBe
            payloads("55", "205").toList()
    }
}
