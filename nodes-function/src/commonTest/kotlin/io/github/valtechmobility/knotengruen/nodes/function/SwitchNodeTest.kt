// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Port of test/nodes/core/function/10-switch_spec.js. JSONata cases are not ported (deferred, see task log);
 * duplicate spec names get a numeric suffix.
 */
class SwitchNodeTest {
    private val types = listOf(SwitchNode.type)

    private val contextStorage = KgJson.parse(
        """{"contextStorage":{"memory0":{"module":"memory"},"memory1":{"module":"memory"}}}"""
    ) as KgObject

    private fun json(value: Any?): String = KgJson.stringify(KgValue.of(value))

    private fun payloadMsg(payload: KgValue) = KgObject().also { it["payload"] = payload }

    private fun msgOf(text: String) = KgJson.parse(text) as KgObject

    private suspend fun TestScope.genericSwitchTest(
        rule: String,
        ruleWith: Any?,
        aCheckall: Any,
        shouldReceive: Boolean,
        sendPayload: Any?,
    ) = customFlowSwitchTest(
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":${json(
            rule
        )},"v":${json(ruleWith)}}],"checkall":${json(aCheckall)},"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
        shouldReceive,
        KgValue.of(sendPayload)
    )

    private suspend fun TestScope.singularSwitchTest(
        rule: Any,
        aCheckall: Any,
        shouldReceive: Boolean,
        sendPayload: KgValue,
    ) = customFlowSwitchTest(
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":${json(
            rule
        )}}],"checkall":${json(aCheckall)},"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
        shouldReceive,
        sendPayload
    )

    private suspend fun TestScope.singularSwitchTest(
        rule: Any,
        aCheckall: Any,
        shouldReceive: Boolean,
        sendPayload: Any?,
    ) = singularSwitchTest(rule, aCheckall, shouldReceive, KgValue.of(sendPayload))

    private suspend fun TestScope.twoFieldSwitchTest(
        rule: String,
        ruleWith: Any,
        ruleWith2: Any,
        aCheckall: Any,
        shouldReceive: Boolean,
        sendPayload: Any?,
    ) = customFlowSwitchTest(
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":${json(
            rule
        )},"v":${json(
            ruleWith
        )},"v2":${json(ruleWith2)}}],"checkall":${json(aCheckall)},"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
        shouldReceive,
        KgValue.of(sendPayload)
    )

    private suspend fun TestScope.customFlowSwitchTest(
        flow: String,
        shouldReceive: Boolean,
        sendPayload: KgValue,
        helper: NodeTestHelper = NodeTestHelper(this),
    ) = customFlowMessageSwitchTest(flow, shouldReceive, payloadMsg(sendPayload), helper)

    private suspend fun TestScope.customFlowMessageSwitchTest(
        flow: String,
        shouldReceive: Boolean,
        message: KgObject,
        helper: NodeTestHelper = NodeTestHelper(this),
    ) {
        helper.load(types, flow)
        helper.getNode("switchNode1")!!.receive(message)
        val helperNode = helper.helperNode("helperNode1")
        if (shouldReceive) {
            assertSame(message, helperNode.awaitMessage())
        } else {
            advanceUntilIdle()
            assertTrue(helperNode.messages.isEmpty(), "We should never get an input!")
        }
        helper.unload()
    }

    private suspend fun TestScope.customFlowSequenceSwitchTest(
        flow: String,
        seqIn: List<Int>,
        seqOut: List<Int>,
        repair: Boolean,
        modifier: (suspend (SwitchNode) -> Unit)? = null,
    ) {
        val helper = NodeTestHelper(this)
        helper.load(types, flow)
        val switchNode1 = helper.getNode("switchNode1") as SwitchNode
        modifier?.invoke(switchNode1)
        seqIn.forEachIndexed { i, v ->
            switchNode1.receive(
                msgOf("""{"payload":$v,"xindex":$i,"parts":{"index":$i,"count":${seqIn.size},"id":222}}""")
            )
        }
        val received = helper.helperNode("helperNode1").awaitMessages(seqOut.size)
        var sid: KgValue? = null
        received.forEachIndexed { count, msg ->
            msg["payload"] shouldBe KgNumber(seqOut[count].toDouble())
            val parts = msg["parts"] as KgObject
            val id = parts["id"]
            if (sid == null) sid = id else id shouldBe sid
            if (repair) {
                parts["index"] shouldBe KgNumber(count.toDouble())
                parts["count"] shouldBe KgNumber(seqOut.size.toDouble())
            } else {
                parts["index"] shouldBe msg["xindex"]
                parts["count"] shouldBe KgNumber(seqIn.size.toDouble())
            }
        }
        advanceUntilIdle()
        helper.helperNode("helperNode1").messages.size shouldBe seqOut.size
        helper.unload()
    }

    @Test
    fun `should be loaded with some defaults`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, """[{"id":"switchNode1","type":"switch","name":"switchNode"}]""")
        val node = helper.getNode("switchNode1") as SwitchNode
        node.name shouldBe "switchNode"
        node.checkall shouldBe KgString("true")
        node.rules.size shouldBe 0
        helper.unload()
    }

    @Test fun `should check if payload equals given value`() = runTest {
        genericSwitchTest("eq", "Hello", true, true, "Hello")
    }

    @Test
    fun `a jsonata_exp rule without a jsonata value uses Node-RED's operator (b === true)`() = runTest {
        // Reachable only for hand-written rules (the editor always sets vt "jsonata"); kept as in 10-switch.js
        val flow = { v: String ->
            """[{"id":"switchNode1","type":"switch","property":"payload","rules":[{"t":"jsonata_exp","v":"$v",
                "vt":"bool"}],"checkall":"true","outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        }
        customFlowSwitchTest(flow("true"), true, KgString("x"))
        customFlowSwitchTest(flow("false"), false, KgString("x"))
    }

    @Test fun `should return nothing when the payload doesn't equal to desired string`() = runTest {
        genericSwitchTest("eq", "Hello", true, false, "Hello!")
    }

    @Test fun `should check if payload NOT equals given value`() = runTest {
        genericSwitchTest("neq", "Hello", true, true, "HEllO")
    }

    @Test fun `should return nothing when the payload does equal to desired string`() = runTest {
        genericSwitchTest("neq", "Hello", true, false, "Hello")
    }

    @Test fun `should check if payload equals given numeric value`() = runTest {
        genericSwitchTest("eq", 3, true, true, 3)
    }

    @Test fun `should return nothing when the payload doesn't equal to desired numeric value`() = runTest {
        genericSwitchTest("eq", 2, true, false, 4)
    }

    @Test fun `should check if payload NOT equals given numeric value`() = runTest {
        genericSwitchTest("neq", 55667744, true, true, -1234)
    }

    @Test fun `should return nothing when the payload does equal to desired numeric value`() = runTest {
        genericSwitchTest("neq", 10, true, false, 10)
    }

    @Test fun `should check if payload is less than given value`() = runTest {
        genericSwitchTest("lt", 3, true, true, 2)
    }

    @Test fun `should return nothing when the payload is not less than desired string`() = runTest {
        genericSwitchTest("lt", 3, true, false, 4)
    }

    @Test fun `should check if payload less than equals given value`() = runTest {
        genericSwitchTest("lte", 3, true, true, 3)
    }

    @Test fun `should check if payload is greater than given value`() = runTest {
        genericSwitchTest("gt", 3, true, true, 6)
    }

    @Test fun `should return nothing when the payload is not greater than desired string`() = runTest {
        genericSwitchTest("gt", 3, true, false, -1)
    }

    @Test fun `should check if payload is greater than-equals given value`() = runTest {
        genericSwitchTest("gte", 3, true, true, 3)
    }

    @Test fun `should return nothing when the payload is not greater than desired string 2`() = runTest {
        genericSwitchTest("gt", 3, true, false, -1)
    }

    @Test fun `should check if payload is greater than-equals given value 2`() = runTest {
        genericSwitchTest("gte", 3, true, true, 3)
    }

    @Test fun `should match if a payload has a required property`() = runTest {
        genericSwitchTest("hask", "a", true, true, mapOf("a" to 1))
    }

    @Test fun `should not match if a payload does not have a required property`() = runTest {
        genericSwitchTest("hask", "a", true, false, mapOf("b" to 1))
    }

    @Test fun `should not match if the key is not a string`() = runTest {
        genericSwitchTest("hask", 1, true, false, mapOf("a" to 1))
    }

    @Test fun `should not match if the parent object does not exist - null`() = runTest {
        genericSwitchTest("hask", "a", true, false, null)
    }

    @Test fun `should not match if the parent object does not exist - undefined`() = runTest {
        genericSwitchTest("hask", "a", true, false, KgUndefined)
    }

    @Test fun `should check if payload is between given values`() = runTest {
        twoFieldSwitchTest("btwn", "3", "5", true, true, 4)
    }

    @Test fun `should check if payload is between given values in wrong order`() = runTest {
        twoFieldSwitchTest("btwn", "5", "3", true, true, 4)
    }

    @Test fun `should check if payload is between given string values`() = runTest {
        twoFieldSwitchTest("btwn", "c", "e", true, true, "d")
    }

    @Test fun `should check if payload is not between given values`() = runTest {
        twoFieldSwitchTest("btwn", 3, 5, true, false, 12)
    }

    @Test fun `should check if payload contains given value`() = runTest {
        genericSwitchTest("cont", "Hello", true, true, "Hello World!")
    }

    @Test fun `should return nothing when the payload doesn't contain desired string`() = runTest {
        genericSwitchTest("cont", "Hello", true, false, "This is not a greeting!")
    }

    @Test fun `should match regex`() = runTest { genericSwitchTest("regex", "[abc]+", true, true, "abbabac") }

    @Test fun `should check if payload if of type string`() = runTest {
        genericSwitchTest("istype", "string", true, true, "Hello")
    }

    @Test fun `should check if payload if of type number`() = runTest {
        genericSwitchTest("istype", "number", true, true, 999)
    }

    @Test fun `should check if payload if of type number 0`() = runTest {
        genericSwitchTest("istype", "number", true, true, 0)
    }

    @Test fun `should check if payload if of type number NaN`() = runTest {
        genericSwitchTest("istype", "number", true, false, Double.NaN)
    }

    @Test fun `should check if payload if of type number Infinity`() = runTest {
        genericSwitchTest("istype", "number", true, true, Double.POSITIVE_INFINITY)
    }

    @Test fun `should check if payload if of type boolean true`() = runTest {
        genericSwitchTest("istype", "boolean", true, true, true)
    }

    @Test fun `should check if payload if of type boolean false`() = runTest {
        genericSwitchTest("istype", "boolean", true, true, true)
    }

    @Test fun `should check if payload if of type array`() = runTest {
        genericSwitchTest("istype", "array", true, true, listOf(1, 2, 3, "a", "b"))
    }

    @Test fun `should check if payload if of type buffer`() = runTest {
        genericSwitchTest("istype", "buffer", true, true, "Hello".encodeToByteArray())
    }

    @Test fun `should check if payload if of type object`() = runTest {
        genericSwitchTest("istype", "object", true, true, mapOf("a" to 1, "b" to "b", "c" to true))
    }

    @Test fun `should check if payload if of type JSON string`() = runTest {
        genericSwitchTest("istype", "json", true, true, """{"a":1,"b":"b","c":true}""")
    }

    @Test fun `should check if payload if of type JSON string (and fail if not)`() = runTest {
        genericSwitchTest("istype", "json", true, false, "Hello")
    }

    @Test fun `should check if payload if of type null`() = runTest {
        genericSwitchTest("istype", "null", true, true, null)
    }

    @Test fun `should check if payload if of type undefined`() = runTest {
        genericSwitchTest("istype", "undefined", true, true, KgUndefined)
    }

    @Test
    fun `should handle flow context`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","property":"foo","propertyType":"flow","rules":[{"t":"eq","v":"bar","vt":"flow"}],"checkall":"true","outputs":"1","wires":[["helperNode1"]],"z":"flow"},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        val node = helper.getNode("switchNode1")!!
        node.context.flow.set("foo", KgString("flowValue"))
        node.context.flow.set("bar", KgString("flowValue"))
        node.receive(payloadMsg(KgString("value")))
        helper.helperNode("helperNode1").awaitMessage()["payload"] shouldBe KgString("value")
        helper.unload()
    }

    @Test
    fun `should handle persistable flow context`() = runTest {
        val helper = NodeTestHelper(this, settings = contextStorage)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","property":"#:(memory1)::foo","propertyType":"flow","rules":[{"t":"eq","v":"#:(memory1)::bar","vt":"flow"}],"checkall":"true","outputs":"1","wires":[["helperNode1"]],"z":"flow"},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        val node = helper.getNode("switchNode1")!!
        node.context.flow.set("foo", KgString("flowValue"), "memory1")
        node.context.flow.set("bar", KgString("flowValue"), "memory1")
        node.receive(payloadMsg(KgString("value")))
        helper.helperNode("helperNode1").awaitMessage()["payload"] shouldBe KgString("value")
        helper.unload()
    }

    @Test
    fun `should handle global context`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","property":"foo","propertyType":"global","rules":[{"t":"eq","v":"bar","vt":"global"}],"checkall":"true","outputs":"1","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        val node = helper.getNode("switchNode1")!!
        node.context.global.set("foo", KgString("globalValue"))
        node.context.global.set("bar", KgString("globalValue"))
        node.receive(payloadMsg(KgString("value")))
        helper.helperNode("helperNode1").awaitMessage()["payload"] shouldBe KgString("value")
        helper.unload()
    }

    @Test
    fun `should handle persistable global context`() = runTest {
        val helper = NodeTestHelper(this, settings = contextStorage)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","property":"#:(memory1)::foo","propertyType":"global","rules":[{"t":"eq","v":"#:(memory1)::bar","vt":"global"}],"checkall":"true","outputs":"1","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        val node = helper.getNode("switchNode1")!!
        node.context.global.set("foo", KgString("globalValue"), "memory1")
        node.context.global.set("bar", KgString("globalValue"), "memory1")
        node.receive(payloadMsg(KgString("foo")))
        helper.helperNode("helperNode1").awaitMessage()["payload"] shouldBe KgString("foo")
        helper.unload()
    }

    private val nestedFlow =
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload[msg.topic]","rules":[{"t":"eq","v":"bar"}],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
            {"id":"helperNode1","type":"helper","wires":[]}]"""

    private val nestedNestedFlow =
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload[msg.topic]","rules":[{"t":"eq","v":"payload[msg.topic2]","vt":"msg"}],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
            {"id":"helperNode1","type":"helper","wires":[]}]"""

    @Test fun `should use a nested message property to compare value - matches`() = runTest {
        customFlowMessageSwitchTest(nestedFlow, true, msgOf("""{"topic":"foo","payload":{"foo":"bar"}}"""))
    }

    @Test fun `should use a nested message property to compare value - no match`() = runTest {
        customFlowMessageSwitchTest(nestedFlow, false, msgOf("""{"topic":"foo","payload":{"foo":"none"}}"""))
    }

    @Test fun `should use a nested message property to compare nested message property - matches`() = runTest {
        customFlowMessageSwitchTest(
            nestedNestedFlow,
            true,
            msgOf("""{"topic":"foo","topic2":"foo2","payload":{"foo":"bar","foo2":"bar"}}""")
        )
    }

    @Test fun `should use a nested message property to compare nested message property - no match`() = runTest {
        customFlowMessageSwitchTest(
            nestedNestedFlow,
            false,
            msgOf("""{"topic":"foo","topic2":"foo2","payload":{"foo":"bar","foo2":"none"}}""")
        )
    }

    private fun regexFlow(case: String) =
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":"regex","v":"onetwothree"$case}],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
            {"id":"helperNode1","type":"helper","wires":[]}]"""

    @Test fun `should match regex with ignore-case flag set true`() = runTest {
        customFlowSwitchTest(regexFlow(""","case":true"""), true, KgString("oneTWOthree"))
    }

    @Test fun `should not match regex with ignore-case flag unset`() = runTest {
        customFlowSwitchTest(regexFlow(""), false, KgString("oneTWOthree"))
    }

    @Test fun `should not match regex with ignore-case flag set false`() = runTest {
        customFlowSwitchTest(regexFlow(""","case":false"""), false, KgString("oneTWOthree"))
    }

    @Test fun `should return nothing when the payload doesn't match regex`() = runTest {
        genericSwitchTest("regex", "\\d+", true, false, "This is not a digit")
    }

    @Test fun `should return nothing when the payload doesn't contain desired string 2`() = runTest {
        genericSwitchTest("cont", "Hello", true, false, "This is not a greeting!")
    }

    @Test fun `should check if input is true`() = runTest { singularSwitchTest(true, true, true, true) }

    @Test fun `sends nothing when input is false and checking for true`() = runTest {
        singularSwitchTest(true, true, false, false)
    }

    @Test fun `should check if input is indeed false`() = runTest { singularSwitchTest(false, true, true, false) }

    @Test fun `sends nothing when input is false and checking for true 2`() = runTest {
        singularSwitchTest(false, true, false, true)
    }

    @Test fun `should check if payload is empty (string)`() = runTest { singularSwitchTest("empty", true, true, "") }

    @Test fun `should check if payload is empty (array)`() = runTest {
        singularSwitchTest("empty", true, true, emptyList<Any>())
    }

    @Test fun `should check if payload is empty (buffer)`() = runTest {
        singularSwitchTest("empty", true, true, KgBuffer(ByteArray(0)))
    }

    @Test fun `should check if payload is empty (object)`() = runTest {
        singularSwitchTest("empty", true, true, emptyMap<String, Any>())
    }

    @Test fun `should check if payload is empty (non-empty string)`() = runTest {
        singularSwitchTest("empty", true, false, "1")
    }

    @Test fun `should check if payload is empty (non-empty array)`() = runTest {
        singularSwitchTest("empty", true, false, listOf(1))
    }

    @Test fun `should check if payload is empty (non-empty buffer)`() = runTest {
        singularSwitchTest("empty", true, false, KgBuffer(ByteArray(1)))
    }

    @Test fun `should check if payload is empty (non-empty object)`() = runTest {
        singularSwitchTest("empty", true, false, mapOf("a" to 1))
    }

    @Test fun `should check if payload is empty (null)`() = runTest { singularSwitchTest("empty", true, false, null) }

    @Test fun `should check if payload is empty (undefined)`() = runTest {
        singularSwitchTest("empty", true, false, KgUndefined)
    }

    @Test fun `should check if payload is empty (0)`() = runTest { singularSwitchTest("empty", true, false, 0) }

    @Test fun `should check if payload is not empty (string)`() = runTest {
        singularSwitchTest("nempty", true, !true, "")
    }

    @Test fun `should check if payload is not empty (array)`() = runTest {
        singularSwitchTest("nempty", true, !true, emptyList<Any>())
    }

    @Test fun `should check if payload is not empty (buffer)`() = runTest {
        singularSwitchTest("nempty", true, !true, KgBuffer(ByteArray(0)))
    }

    @Test fun `should check if payload is not empty (object)`() = runTest {
        singularSwitchTest("nempty", true, !true, emptyMap<String, Any>())
    }

    @Test fun `should check if payload is not empty (non-empty string)`() = runTest {
        singularSwitchTest("nempty", true, !false, "1")
    }

    @Test fun `should check if payload is not empty (non-empty array)`() = runTest {
        singularSwitchTest("nempty", true, !false, listOf(1))
    }

    @Test fun `should check if payload is not empty (non-empty buffer)`() = runTest {
        singularSwitchTest("nempty", true, !false, KgBuffer(ByteArray(1)))
    }

    @Test fun `should check if payload is not empty (non-empty object)`() = runTest {
        singularSwitchTest("nempty", true, !false, mapOf("a" to 1))
    }

    @Test fun `should check if payload is not empty (null)`() = runTest {
        singularSwitchTest("nempty", true, false, null)
    }

    @Test fun `should check if payload is not empty (undefined)`() = runTest {
        singularSwitchTest("nempty", true, false, KgUndefined)
    }

    @Test fun `should check if payload is not empty (0)`() = runTest { singularSwitchTest("nempty", true, false, 0) }

    private suspend fun TestScope.receiveAll(flowRule: String, payloads: List<Int>): List<KgValue> {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[$flowRule],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        payloads.forEach { helper.getNode("switchNode1")!!.receive(payloadMsg(KgNumber(it.toDouble()))) }
        advanceUntilIdle()
        return helper.helperNode("helperNode1").messages.map { it["payload"] }.also { helper.unload() }
    }

    @Test
    fun `should check input against a previous value`() = runTest {
        receiveAll("""{ "t": "gt", "v": "", "vt": "prev" }""", listOf(1, 0, -2, 2)) shouldBe
            listOf(KgNumber(1.0), KgNumber(2.0))
    }

    @Test
    fun `should check input against a previous value (2nd option)`() = runTest {
        val out =
            receiveAll(
                """{"t": "btwn", "v": "10", "vt": "num", "v2": "", "v2t": "prev" }""",
                listOf(0, 20, 30, 20, 30, 25)
            )
        out.filter { it.isTruthy() } shouldBe listOf(KgNumber(20.0), KgNumber(25.0))
    }

    private val nullFlow =
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":"null"}],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
            {"id":"helperNode1","type":"helper","wires":[]}]"""

    @Test fun `should check if input is indeed null`() = runTest {
        customFlowSwitchTest(nullFlow, true, io.github.valtechmobility.knotengruen.core.model.KgNull)
    }

    @Test fun `should check if input is indeed undefined`() = runTest {
        customFlowSwitchTest(nullFlow, true, KgUndefined)
    }

    @Test
    fun `should treat non-existant msg property conditional as undefined`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","z":"feee1df.c3263e","name":"","property":"payload","propertyType":"msg","rules":[{"t":"eq","v":"this.does.not.exist","vt":"msg"}],"checkall":"true","outputs":1,"x":190,"y":440,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        val node = helper.getNode("switchNode1")!!
        node.receive(msgOf("""{"topic":"messageOne","payload":""}"""))
        node.receive(
            KgObject().also {
                it["topic"] = KgString("messageTwo")
                it["payload"] = KgUndefined
            }
        )
        advanceUntilIdle()
        val received = helper.helperNode("helperNode1").messages
        received.size shouldBe 1
        received[0]["topic"] shouldBe KgString("messageTwo")
        helper.unload()
    }

    @Test
    fun `should check if input is indeed not null`() = runTest {
        customFlowSwitchTest(
            """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":"nnull"}],"checkall":false,"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
            true,
            KgString("Anything here")
        )
    }

    @Test fun `sends a message when the else-otherwise statement is selected`() = runTest {
        singularSwitchTest("else", true, true, 123456)
    }

    private suspend fun TestScope.threeRules(checkall: String): List<List<KgObject>> {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":"eq","v":"Hello"},{"t":"cont","v":"ello"},{"t":"else"}],"checkall":$checkall,"outputs":3,"wires":[["helperNode1"],["helperNode2"],["helperNode3"]]},
                {"id":"helperNode1","type":"helper","wires":[]},{"id":"helperNode2","type":"helper","wires":[]},{"id":"helperNode3","type":"helper","wires":[]}]"""
        )
        helper.getNode("switchNode1")!!.receive(payloadMsg(KgString("Hello")))
        advanceUntilIdle()
        return listOf("helperNode1", "helperNode2", "helperNode3").map { helper.helperNode(it).messages.toList() }
            .also { helper.unload() }
    }

    @Test
    fun `handles more than one switch statement`() = runTest {
        val (h1, h2, h3) = threeRules("true")
        h1.map { it["payload"] } shouldBe listOf(KgString("Hello"))
        h2.map { it["payload"] } shouldBe listOf(KgString("Hello"))
        h3.size shouldBe 0
    }

    @Test
    fun `stops after first statement`() = runTest {
        val (h1, h2, h3) = threeRules("\"false\"")
        h1.map { it["payload"] } shouldBe listOf(KgString("Hello"))
        h2.size shouldBe 0
        h3.size shouldBe 0
    }

    @Test
    fun `should handle env var expression`() = runTest {
        customFlowSwitchTest(
            """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"VAR","propertyType":"env","rules":[{"t":"eq","v":"VAL"}],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
            true,
            KgString("OK"),
            NodeTestHelper(this, env = mapOf("VAR" to "VAL"))
        )
    }

    private fun seqFlow(rule: String, checkall: Boolean, repair: Boolean) =
        """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[$rule],"checkall":$checkall,"repair":$repair,"outputs":1,"wires":[["helperNode1"]]},
            {"id":"helperNode1","type":"helper","wires":[]}]"""

    @Test fun `should take head of message sequence (no repair)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"head","v":3}""", false, false),
            listOf(0, 1, 2, 3, 4),
            listOf(0, 1, 2),
            false
        )
    }

    @Test fun `should take head of message sequence (repair)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"head","v":3}""", false, true),
            listOf(0, 1, 2, 3, 4),
            listOf(0, 1, 2),
            true
        )
    }

    @Test fun `should take head of message sequence (w- context)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"head","v":"count","vt":"global"}""", false, true),
            listOf(0, 1, 2, 3, 4),
            listOf(0, 1, 2),
            true
        ) {
            it.context.global.set("count", KgNumber(3.0))
        }
    }

    @Test fun `should take tail of message sequence (no repair)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"tail","v":3}""", true, false),
            listOf(0, 1, 2, 3, 4),
            listOf(2, 3, 4),
            false
        )
    }

    @Test fun `should take tail of message sequence (repair)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"tail","v":3}""", true, true),
            listOf(0, 1, 2, 3, 4),
            listOf(2, 3, 4),
            true
        )
    }

    @Test fun `should take slice of message sequence (no repair)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"index","v":1,"v2":3}""", true, false),
            listOf(0, 1, 2, 3, 4),
            listOf(1, 2, 3),
            false
        )
    }

    @Test fun `should take slice of message sequence (repair)`() = runTest {
        customFlowSequenceSwitchTest(
            seqFlow("""{"t":"index","v":1,"v2":3}""", true, true),
            listOf(0, 1, 2, 3, 4),
            listOf(1, 2, 3),
            true
        )
    }

    private class Out(val port: Int, val vals: List<Int>, val vf: (Double) -> Boolean)

    private suspend fun TestScope.customFlowSequenceMultiSwitchTest(
        flow: String,
        seqIn: List<Int>,
        outs: Map<String, Out>,
        repair: Boolean,
    ) {
        val helper = NodeTestHelper(this)
        helper.load(types, flow)
        seqIn.forEachIndexed { i, v ->
            helper.getNode(
                "n1"
            )!!.receive(msgOf("""{"payload":$v,"xindex":$i,"parts":{"index":$i,"count":${seqIn.size},"id":222}}"""))
        }
        advanceUntilIdle()
        var sid: KgValue? = null
        for ((id, out) in outs) {
            val msgs = helper.helperNode(id).messages
            msgs.size shouldBe out.vals.size
            var portId: KgValue? = null
            msgs.forEachIndexed { count, msg ->
                val payload = (msg["payload"] as KgNumber).value
                assertTrue(out.vf(payload))
                val parts = msg["parts"] as KgObject
                if (repair) {
                    if (portId == null) portId = parts["id"] else parts["id"] shouldBe portId
                    parts["count"] shouldBe KgNumber(out.vals.size.toDouble())
                    parts["index"] shouldBe KgNumber(count.toDouble())
                } else {
                    if (sid == null) sid = parts["id"] else parts["id"] shouldBe sid
                    parts["count"] shouldBe KgNumber(seqIn.size.toDouble())
                    parts["index"] shouldBe msg["xindex"]
                }
                payload shouldBe out.vals[count].toDouble()
            }
        }
        helper.unload()
    }

    private fun multiFlow(rules: String, repair: Boolean) =
        """[{"id":"n1","type":"switch","name":"switchNode","property":"payload","rules":[$rules],"checkall":true,"repair":$repair,"outputs":3,"wires":[["n2"],["n3"],["n4"]]},
            {"id":"n2","type":"helper","wires":[]},{"id":"n3","type":"helper","wires":[]},{"id":"n4","type":"helper","wires":[]}]"""

    private val data = listOf(1, -2, 2, 0, -1)

    @Test
    fun `should not repair message sequence for each port`() = runTest {
        val outs = mapOf(
            "n2" to Out(0, listOf(1, 2)) { it > 0 },
            "n3" to Out(1, listOf(-2, -1)) { it < 0 },
            "n4" to Out(2, listOf(0)) { it == 0.0 }
        )
        customFlowSequenceMultiSwitchTest(
            multiFlow("""{"t":"gt","v":0},{"t":"lt","v":0},{"t":"else"}""", false),
            data,
            outs,
            false
        )
    }

    @Test
    fun `should repair message sequence for each port`() = runTest {
        val outs = mapOf(
            "n2" to Out(0, listOf(1, 2)) { it > 0 },
            "n3" to Out(1, listOf(-2, -1)) { it < 0 },
            "n4" to Out(2, listOf(0)) { it == 0.0 }
        )
        customFlowSequenceMultiSwitchTest(
            multiFlow("""{"t":"gt","v":0},{"t":"lt","v":0},{"t":"else"}""", true),
            data,
            outs,
            true
        )
    }

    @Test
    fun `should repair message sequence for each port (overlap)`() = runTest {
        val outs = mapOf(
            "n2" to Out(0, listOf(1, 2, 0)) { it >= 0 },
            "n3" to Out(1, listOf(-2, 0, -1)) { it <= 0 },
            "n4" to Out(2, listOf()) { false }
        )
        customFlowSequenceMultiSwitchTest(
            multiFlow("""{"t":"gte","v":0},{"t":"lte","v":0},{"t":"else"}""", true),
            data,
            outs,
            true
        )
    }

    @Test
    fun `should handle too many pending messages`() = runTest {
        val helper = NodeTestHelper(this, settings = KgJson.parse("""{"nodeMessageBufferMaxLength":2}""") as KgObject)
        helper.load(
            types,
            """[{"id":"n1","type":"switch","name":"switchNode","property":"payload","rules":[{"t":"tail","v":2}],"checkall":true,"repair":false,"outputs":3,"wires":[["n2"]]},
                {"id":"n2","type":"helper","wires":[]}]"""
        )
        val n1 = helper.getNode("n1")!!
        n1.receive(msgOf("""{"payload":3,"parts":{"index":2,"count":4,"id":222}}"""))
        n1.receive(msgOf("""{"payload":2,"parts":{"index":1,"count":4,"id":222}}"""))
        n1.receive(msgOf("""{"payload":4,"parts":{"index":3,"count":4,"id":222}}"""))
        n1.receive(msgOf("""{"payload":1,"parts":{"index":0,"count":4,"id":222}}"""))
        advanceUntilIdle()
        val evt = helper.logs.filter { it.type == "switch" }[0]
        evt.id shouldBe "n1"
        evt.type shouldBe "switch"
        evt.msg shouldBe "switch.errors.too-many"
        helper.unload()
    }

    @Test
    fun `should handle invalid jsonata expression`() = runTest {
        // Adapted: JSONata is deferred, so the node reports "unsupported: jsonata" instead of an invalid expression.
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"${'$'}invalidExpression(payload)","propertyType":"jsonata","rules":[{"t":"btwn","v":"${'$'}sqrt(16)","vt":"jsonata","v2":"${'$'}sqrt(36)","v2t":"jsonata"}],"checkall":true,"outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        helper.getNode("switchNode1")!!.receive(payloadMsg(KgNumber(1.0)))
        advanceUntilIdle()
        val evt = helper.logs.filter { it.type == "switch" }[0]
        evt.id shouldBe "switchNode1"
        evt.level shouldBe LogLevel.ERROR
        (evt.msg as Throwable).message shouldBe "unsupported: jsonata"
        helper.helperNode("helperNode1").messages.size shouldBe 0
        helper.unload()
    }

    @Test
    fun `should handle empty rule`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"switchNode1","type":"switch","name":"switchNode","property":"payload","rules":[],"checkall":true,"outputs":0,"wires":[]}]"""
        )
        helper.getNode("switchNode1")!!.receive(payloadMsg(KgNumber(1.0)))
        advanceUntilIdle()
        helper.logs.filter { it.type == "switch" }.size shouldBe 0
        helper.unload()
    }

    // Additional behaviour (not in the spec).

    @Test
    fun `regex rule accepts a typed-input re value`() = runTest {
        customFlowSwitchTest(
            """[{"id":"switchNode1","type":"switch","property":"payload","rules":[{"t":"regex","v":"^a.c${'$'}","vt":"re","case":true}],"checkall":"true","outputs":1,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
            true,
            KgString("AbC")
        )
    }
}
