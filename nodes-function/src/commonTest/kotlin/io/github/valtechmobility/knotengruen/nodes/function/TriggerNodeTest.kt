// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Port of test/nodes/core/function/89-trigger_spec.js. `basicTest` generates two cases per type (16 in total); the
 * JS spec's real timers become exact virtual times. Tests that stub `RED.util.evaluateNodeProperty` to return the
 * raw value instead store that value in the flow/global context.
 */
class TriggerNodeTest {
    private val types = listOf(TriggerNode.type)

    private fun s(v: String): KgValue = KgString(v)
    private fun n(v: Number): KgValue = KgNumber(v.toDouble())

    private suspend fun TestScope.loaded(props: String): TriggerNode {
        val helper = NodeTestHelper(this)
        helper.load(types, """[{"id":"n1","type":"trigger","name":"triggerNode",$props"wires":[[]]}]""")
        val node = helper.getNode("n1") as TriggerNode
        helper.unload()
        return node
    }

    @Test
    fun `should be loaded with correct defaults`() = runTest {
        val n1 = loaded("")
        n1.name shouldBe "triggerNode"
        n1.op1 shouldBe s("1")
        n1.op2 shouldBe s("0")
        n1.op1type shouldBe "str"
        n1.op2type shouldBe "str"
        n1.extend shouldBe s("false")
        n1.units shouldBe "ms"
        n1.duration shouldBe 250.0
    }

    @Test fun `should be able to set delay in seconds`() = runTest {
        loaded(""""units":"s","duration":"1",""").duration shouldBe
            1000.0
    }

    @Test fun `should be able to set delay in minutes`() = runTest {
        loaded(""""units":"min","duration":"1",""").duration shouldBe
            60000.0
    }

    @Test fun `should be able to set delay in hours`() = runTest {
        loaded(""""units":"hr","duration":"1",""").duration shouldBe
            3600000.0
    }

    /** Loads trigger `n1` with [props] wired to helper `n2` (and `n3` on a second output). */
    private suspend fun TestScope.load(
        props: String,
        helper: NodeTestHelper = NodeTestHelper(this),
        z: String? = null,
    ): NodeTestHelper {
        val zp = z?.let { ""","z":"$it"""" } ?: ""
        helper.load(
            types,
            """[{"id":"n1","type":"trigger","name":"triggerNode",$props,"wires":[["n2"],["n3"]]$zp},
                {"id":"n2","type":"helper"$zp},{"id":"n3","type":"helper"$zp}]"""
        )
        return helper
    }

    private fun NodeTestHelper.send(json: String) = getNode("n1")!!.receive(timedMsg(json))

    private fun TestScope.after(ms: Long, action: () -> Unit) {
        launch {
            delay(ms)
            action()
        }
    }

    // ---- basicTest ----------------------------------------------------------------------------------------------

    private suspend fun TestScope.firstValue(
        type: String,
        value: String,
        env: Map<String, String> = emptyMap(),
    ): KgValue {
        val helper =
            load(
                """"op1":$value,"op1type":"$type","op2":"","op2type":"null","duration":"20"""",
                NodeTestHelper(this, env = env)
            )
        helper.send("""{"payload":null}""")
        val msg = helper.helperNode("n2").awaitMessage()
        helper.unload()
        return msg["payload"]
    }

    private suspend fun TestScope.secondValue(
        type: String,
        value: String,
        env: Map<String, String> = emptyMap(),
    ): KgValue {
        val helper =
            load(
                """"op1":"foo","op1type":"str","op2":$value,"op2type":"$type","duration":"20"""",
                NodeTestHelper(this, env = env)
            )
        helper.send("""{"payload":null}""")
        val msgs = helper.helperNode("n2").awaitMessages(2)
        helper.unload()
        msgs[0]["payload"] shouldBe s("foo")
        return msgs[1]["payload"]
    }

    private val jsonValue = """{ "x":"vx", "y":"vy", "z":"vz" }"""
    private fun jsonPayload() = KgJson.parse(jsonValue)
    private fun buffer() = KgBuffer(byteArrayOf(1, 2, 3, 4, 5))
    private fun assertNow(v: KgValue) =
        assertTrue(abs(v.toJsNumber() - KnotengruenClock.System.nowMillis()) < 60_000, "$v")
    private fun assertIsoNow(v: KgValue) = (v as KgString).value.substring(0, 11) shouldBe
        io.github.valtechmobility.knotengruen.core.model.formatIsoDate(
            KnotengruenClock.System.nowMillis().toDouble()
        ).substring(0, 11)

    @Test fun `should output 1st value when triggered (num)`() = runTest { firstValue("num", "10") shouldBe n(10) }

    @Test fun `should output 2st value when triggered (num)`() = runTest { secondValue("num", "10") shouldBe n(10) }

    @Test fun `should output 1st value when triggered (str)`() = runTest {
        firstValue("str", "\"10\"") shouldBe s("10")
    }

    @Test fun `should output 2st value when triggered (str)`() = runTest {
        secondValue("str", "\"10\"") shouldBe s("10")
    }

    @Test fun `should output 1st value when triggered (bool)`() = runTest {
        firstValue("bool", "true") shouldBe
            KgBool(true)
    }

    @Test fun `should output 2st value when triggered (bool)`() = runTest {
        secondValue("bool", "true") shouldBe
            KgBool(true)
    }

    @Test
    fun `should output 1st value when triggered (json)`() = runTest {
        assertTrue(firstValue("json", KgJson.stringify(s(jsonValue))).deepEquals(jsonPayload()))
    }

    @Test
    fun `should output 2st value when triggered (json)`() = runTest {
        assertTrue(secondValue("json", KgJson.stringify(s(jsonValue))).deepEquals(jsonPayload()))
    }

    @Test fun `should output 1st value when triggered (bin)`() = runTest {
        assertTrue(firstValue("bin", "\"[1,2,3,4,5]\"").deepEquals(buffer()))
    }

    @Test fun `should output 2st value when triggered (bin)`() = runTest {
        assertTrue(secondValue("bin", "\"[1,2,3,4,5]\"").deepEquals(buffer()))
    }

    @Test
    fun `should output 1st value when triggered (env)`() = runTest {
        firstValue("env", "\"NR-TEST\"", mapOf("NR-TEST" to "env-val")) shouldBe s("env-val")
    }

    @Test
    fun `should output 2st value when triggered (env)`() = runTest {
        secondValue("env", "\"NR-TEST\"", mapOf("NR-TEST" to "env-val")) shouldBe s("env-val")
    }

    @Test fun `should output 1st value when triggered (date)`() = runTest { assertNow(firstValue("date", "\"1\"")) }

    @Test fun `should output 2st value when triggered (date)`() = runTest { assertNow(secondValue("date", "\"0\"")) }

    @Test fun `should output 1st value when triggered (date) 2`() = runTest {
        assertIsoNow(firstValue("date", "\"iso\""))
    }

    @Test fun `should output 2st value when triggered (date) 2`() = runTest {
        assertIsoNow(secondValue("date", "\"iso\""))
    }

    // ---- default behaviour --------------------------------------------------------------------------------------

    @Test
    fun `should output 1 then 0 when triggered (default)`() = runTest {
        val helper = load(""""duration":"20"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":null}""")
        advanceTimeBy(100)
        arrivals.map { "${it.payload}@${it.time}" } shouldBe listOf("${s("1")}@0", "${s("0")}@20")
        helper.unload()
    }

    @Test
    fun `should ignore any other inputs while triggered if extend is false`() = runTest {
        val helper = load(""""duration":"50"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":null}""")
        after(10) { helper.send("""{"payload":null}""") }
        after(30) { helper.send("""{"payload":null}""") }
        advanceTimeBy(100)
        arrivals.map { "${it.payload}@${it.time}" } shouldBe listOf("${s("1")}@0", "${s("0")}@50")
        helper.unload()
    }

    @Test
    fun `should ignore msg_delay if overrideDelay not set`() = runTest {
        val helper = load(""""duration":"50"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":null,"delay":300}""")
        advanceTimeBy(500)
        arrivals.map { it.time } shouldBe listOf(0L, 50L)
        helper.unload()
    }

    @Test
    fun `should use msg_delay if overrideDelay is set`() = runTest {
        val helper = load(""""overrideDelay":true,"duration":"50"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":null,"delay":300}""")
        advanceTimeBy(500)
        arrivals.map { it.time } shouldBe listOf(0L, 300L)
        helper.unload()
    }

    @Test
    fun `should handle true and false as strings and delay of 0`() = runTest {
        val helper = load(""""op1":"true","op1type":"val","op2":"false","op2type":"val","duration":"30"""")
        helper.send("""{"payload":null}""")
        helper.helperNode("n2").awaitMessages(2).map { it["payload"] } shouldBe listOf(KgBool(true), KgBool(false))
        helper.unload()
    }

    // ---- topics -------------------------------------------------------------------------------------------------

    private fun Arrival.summary(key: String = "topic") =
        "${payload.toJsNumber().toInt()}${(msg[key] as KgString).value}@$time"

    @Test
    fun `should handle multiple topics as one if not asked to handle`() = runTest {
        val helper = load(""""bytopic":"all","op1":"1","op2":"0","op1type":"num","op2type":"num","duration":"30"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":1,"topic":"A"}""")
        helper.send("""{"payload":2,"topic":"B"}""")
        helper.send("""{"payload":3,"topic":"C"}""")
        advanceTimeBy(100)
        arrivals.map { it.summary() } shouldBe listOf("1A@0", "0A@30")
        helper.unload()
    }

    @Test
    fun `should handle multiple topics individually if asked to do so`() = runTest {
        val helper = load(""""bytopic":"topic","op1":"1","op2":"0","op1type":"num","op2type":"num","duration":"30"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":1,"topic":"A"}""")
        helper.send("""{"payload":2,"topic":"B"}""")
        helper.send("""{"payload":3,"topic":"C"}""")
        advanceTimeBy(100)
        arrivals.map { it.summary() } shouldBe listOf("1A@0", "1B@0", "1C@0", "0A@30", "0B@30", "0C@30")
        helper.unload()
    }

    @Test
    fun `should handle multiple topics individually, and extend one, if asked to do so`() = runTest {
        val helper =
            load(
                """"bytopic":"topic","extend":"true","op1":"1","op2":"0","op1type":"num","op2type":"num","duration":"30""""
            )
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":1,"topic":"A"}""")
        helper.send("""{"payload":2,"topic":"B"}""")
        helper.send("""{"payload":3,"topic":"C"}""")
        after(20) { helper.send("""{"payload":2,"topic":"B"}""") }
        advanceTimeBy(100)
        arrivals.map { it.summary() } shouldBe listOf("1A@0", "1B@0", "1C@0", "0A@30", "0C@30", "0B@50")
        helper.unload()
    }

    @Test
    fun `should handle multiple other properties individually if asked to do so`() = runTest {
        val helper =
            load(
                """"bytopic":"topic","topic":"foo","op1":"1","op2":"0","op1type":"num","op2type":"num","duration":"30""""
            )
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":1,"foo":"A"}""")
        helper.send("""{"payload":2,"foo":"B"}""")
        helper.send("""{"payload":3,"foo":"C"}""")
        advanceTimeBy(100)
        arrivals.map { it.summary("foo") } shouldBe listOf("1A@0", "1B@0", "1C@0", "0A@30", "0B@30", "0C@30")
        helper.unload()
    }

    // ---- context ------------------------------------------------------------------------------------------------

    private val contextStorage = KgJson.parse(
        """{"contextStorage":{"memory0":{"module":"memory"},"memory1":{"module":"memory"},"memory2":{"module":"memory"}}}"""
    ) as KgObject

    @Test
    fun `should be able to return things from flow and global context variables`() = runTest {
        val helper = load(""""op1":"foo","op1type":"flow","op2":"bar","op2type":"global","duration":"20"""", z = "flow")
        val node = helper.getNode("n1")!!
        node.context.flow.set("foo", s("foo"))
        node.context.global.set("bar", s("bar"))
        helper.send("""{"payload":null}""")
        helper.helperNode("n2").awaitMessages(2).map { it["payload"] } shouldBe listOf(s("foo"), s("bar"))
        helper.unload()
    }

    private suspend fun TestScope.persistable(
        op1: String,
        op2: String,
        setup: suspend (io.github.valtechmobility.knotengruen.core.model.KgNode) -> Unit,
    ): List<KgValue> {
        val helper =
            load(
                """"duration":"20","op1":"${op1.substringAfter(
                    ':'
                )}","op1type":"${op1.substringBefore(
                    ':'
                )}","op2":"${op2.substringAfter(':')}","op2type":"${op2.substringBefore(':')}"""",
                NodeTestHelper(this, contextStorage),
                z = "flow"
            )
        setup(helper.getNode("n1")!!)
        helper.send("""{"payload":null}""")
        val payloads = helper.helperNode("n2").awaitMessages(2).map { it["payload"] }
        helper.unload()
        return payloads
    }

    @Test
    fun `should be able to return things from persistable flow and global context variables`() = runTest {
        persistable("flow:#:(memory1)::foo", "global:#:(memory1)::bar") { n1 ->
            n1.context.flow.set("foo", s("foo"), "memory1")
            n1.context.global.set("bar", s("bar"), "memory1")
        } shouldBe listOf(s("foo"), s("bar"))
    }

    @Test
    fun `should be able to return things from multiple persistable global context variables`() = runTest {
        persistable("global:#:(memory1)::val", "global:#:(memory2)::val") { n1 ->
            n1.context.global.set("val", s("foo"), "memory1")
            n1.context.global.set("val", s("bar"), "memory2")
        } shouldBe listOf(s("foo"), s("bar"))
    }

    @Test
    fun `should be able to return things from multiple persistable flow context variables`() = runTest {
        persistable("flow:#:(memory1)::val", "flow:#:(memory2)::val") { n1 ->
            n1.context.flow.set("val", s("foo"), "memory1")
            n1.context.flow.set("val", s("bar"), "memory2")
        } shouldBe listOf(s("foo"), s("bar"))
    }

    /** As in the spec, the second value is (mistakenly) stored in the flow context, so only the first is checked. */
    @Test
    fun `should be able to return things from multiple persistable flow & global context variables`() = runTest {
        persistable("flow:#:(memory1)::val", "global:#:(memory2)::val") { n1 ->
            n1.context.flow.set("val", s("foo"), "memory1")
            n1.context.flow.set("val", s("bar"), "memory2")
        }[0] shouldBe s("foo")
    }

    // ---- nul / extend / payl ------------------------------------------------------------------------------------

    @Test
    fun `should be able to not output anything on first trigger`() = runTest {
        val helper = load(""""op1type":"nul","op1":"true","op2":"false","op2type":"val","duration":"30"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":null}""")
        advanceTimeBy(100)
        arrivals.map { "${it.payload}@${it.time}" } shouldBe listOf("${KgBool(false)}@30")
        helper.unload()
    }

    @Test
    fun `should be able to not output anything on second edge`() = runTest {
        val helper = load(""""op2type":"nul","op1":"true","op1type":"val","op2":"false","duration":"30"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":null}""")
        advanceTimeBy(90)
        arrivals.map { it.payload } shouldBe listOf(KgBool(true))
        helper.unload()
    }

    @Test
    fun `should be able to reset correctly having not output anything on second edge`() = runTest {
        val helper = load(""""op2type":"nul","op1":"true","op1type":"val","op2":"false","duration":"100"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":1,"topic":"pass"}""")
        after(50) { helper.send("""{"payload":2,"topic":"should-block"}""") }
        after(200) { helper.send("""{"payload":3,"topic":"pass"}""") }
        after(250) { helper.send("""{"payload":2,"topic":"should-block"}""") }
        advanceTimeBy(350)
        arrivals.map { "${(it.msg["topic"] as KgString).value}:${it.payload}@${it.time}" } shouldBe
            listOf("pass:${KgBool(true)}@0", "pass:${KgBool(true)}@200")
        helper.unload()
    }

    @Test
    fun `should be able to extend the delay`() = runTest {
        val helper =
            load(
                """"extend":"true","op1type":"flow","op1":"foo","op2":"bar","op2type":"global","duration":"100"""",
                z = "flow"
            )
        val node = helper.getNode("n1")!!
        node.context.flow.set("foo", s("foo"))
        node.context.global.set("bar", s("bar"))
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":"Hello"}""")
        after(50) { helper.send("""{"payload":null}""") }
        advanceTimeBy(500)
        arrivals.map { "${it.payload}@${it.time}" } shouldBe listOf("${s("foo")}@0", "${s("bar")}@150")
        helper.unload()
    }

    @Test
    fun `should be able to extend the delay (but with no 2nd output)`() = runTest {
        val helper =
            load(""""extend":"true","op1type":"pay","op2type":"nul","op1":"false","op2":"true","duration":"200"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":"Hello"}""")
        after(50) { helper.send("""{"payload":"Error"}""") }
        after(100) { helper.send("""{"payload":"Error"}""") }
        after(330) { helper.send("""{"payload":"World"}""") }
        advanceTimeBy(600)
        arrivals.map { "${it.payload}@${it.time}" } shouldBe listOf("${s("Hello")}@0", "${s("World")}@330")
        helper.unload()
    }

    @Test
    fun `should be able to extend the delay and output the most recent payload`() = runTest {
        val helper =
            load(""""extend":"true","op1type":"nul","op2type":"payl","op1":"false","op2":"true","duration":"60"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":"Hello"}""")
        after(40) { helper.send("""{"payload":"Goodbye"}""") }
        after(80) { helper.send("""{"payload":"World"}""") }
        advanceTimeBy(300)
        arrivals.map { "${it.payload}@${it.time}" } shouldBe listOf("${s("World")}@140")
        helper.unload()
    }

    @Test
    fun `should be able output the 2nd payload`() = runTest {
        val helper =
            load(""""extend":"false","op1type":"nul","op2type":"payl","op1":"false","op2":"true","duration":"50"""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":"Hello","topic":"test1"}""")
        after(20) { helper.send("""{"payload":"Goodbye","topic":"test2"}""") }
        after(80) { helper.send("""{"payload":"World","topic":"test3"}""") }
        advanceTimeBy(300)
        arrivals.map { "${(it.payload as KgString).value}/${(it.msg["topic"] as KgString).value}@${it.time}" } shouldBe
            listOf("Goodbye/test2@50", "World/test3@130")
        helper.unload()
    }

    @Test
    fun `should be able output the 2nd payload and handle multiple topics`() = runTest {
        val helper =
            load(
                """"extend":"false","op1type":"nul","op2type":"payl","op1":"false","op2":"true","duration":"80","bytopic":"topic""""
            )
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.send("""{"payload":"Hello1","topic":"test1"}""")
        after(20) { helper.send("""{"payload":"Hello2","topic":"test2"}""") }
        after(20) { helper.send("""{"payload":"Goodbye2","topic":"test2"}""") }
        after(20) { helper.send("""{"payload":"Goodbye1","topic":"test1"}""") }
        advanceTimeBy(300)
        arrivals.map { "${(it.payload as KgString).value}/${(it.msg["topic"] as KgString).value}@${it.time}" } shouldBe
            listOf("Goodbye1/test1@80", "Goodbye2/test2@100")
        helper.unload()
    }

    @Test
    fun `should be able to apply mustache templates to payloads`() = runTest {
        val helper = load(""""op1type":"val","op2type":"val","op1":"{{payload}}","op2":"{{topic}}","duration":"50"""")
        helper.send("""{"payload":"Hello","topic":"World"}""")
        helper.helperNode("n2").awaitMessages(2).map { it["payload"] } shouldBe listOf(s("Hello"), s("World"))
        helper.unload()
    }

    @Test
    fun `should be able to send 2nd message to a 2nd output`() = runTest {
        val helper = load(""""op1type":"val","op2type":"val","op1":"hello","op2":"world","duration":"50","outputs":2""")
        val first = recordArrivals(helper.helperNode("n2"))
        val second = recordArrivals(helper.helperNode("n3"))
        helper.send("""{"payload":"go","topic":"test"}""")
        advanceTimeBy(100)
        first.map { "${it.payload}/${it.msg["topic"]}@${it.time}" } shouldBe listOf("${s("hello")}/${s("test")}@0")
        second.map { "${it.payload}/${it.msg["topic"]}@${it.time}" } shouldBe listOf("${s("world")}/${s("test")}@50")
        helper.unload()
    }

    @Test
    fun `should handle string null as null`() = runTest {
        val helper = load(""""op1type":"val","op2type":"pay","op1":"null","op2":"null","duration":"40"""")
        helper.send("""{"payload":"World"}""")
        helper.helperNode("n2").awaitMessages(2).map { it["payload"] } shouldBe listOf(KgNull, s("World"))
        helper.unload()
    }

    @Test
    fun `should handle string null as null on op2`() = runTest {
        val helper = load(""""op1type":"val","op2type":"val","op1":"null","op2":"null","duration":"40"""")
        helper.send("""{"payload":"null"}""")
        helper.helperNode("n2").awaitMessages(2).map { it["payload"] } shouldBe listOf(KgNull, KgNull)
        helper.unload()
    }

    // ---- infinite timeout / reset / repeat ----------------------------------------------------------------------

    private suspend fun TestScope.infinite(props: String, vararg inputs: String, waitMs: Long = 20): List<KgValue> {
        val helper = load(props)
        val arrivals = recordArrivals(helper.helperNode("n2"))
        inputs.forEach { helper.send(it) }
        advanceTimeBy(waitMs)
        val result = arrivals.map { it.payload }
        helper.unload()
        return result
    }

    @Test
    fun `should be able to set infinite timeout, and clear timeout`() = runTest {
        infinite(
            """"duration":"0","extend":false""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"reset":true}""",
            """{"payload":null}"""
        ) shouldBe listOf(s("1"), s("1"))
    }

    @Test
    fun `should be able to set infinite timeout, and clear timeout by message`() = runTest {
        infinite(
            """"reset":"boo","duration":"0"""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":"foo"}""",
            """{"payload":"boo"}""",
            """{"payload":null}""",
            waitMs = 50
        ) shouldBe listOf(s("1"), s("1"))
    }

    @Test
    fun `should be able to set infinite timeout, and clear timeout by boolean true`() = runTest {
        infinite(
            """"reset":"true","duration":"0"""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":false}""",
            """{"payload":true}""",
            """{"payload":null}"""
        ) shouldBe listOf(s("1"), s("1"))
    }

    @Test
    fun `should be able to set infinite timeout, and clear timeout by boolean false`() = runTest {
        infinite(
            """"reset":"false","duration":"0"""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":null}""",
            """{"payload":"foo"}""",
            """{"payload":false}""",
            """{"payload":null}"""
        ) shouldBe listOf(s("1"), s("1"))
    }

    @Test
    fun `should be able to set a repeat, and clear loop by reset`() = runTest {
        val helper = load(""""reset":"boo","op1":"","op1type":"pay","duration":-25""")
        val arrivals = recordArrivals(helper.helperNode("n2"))
        helper.helperNode("n2").onMessage { it["payload"] = s("bar") } // try to provoke pass by reference error
        helper.send("""{"payload":"foo"}""")
        helper.send("""{"payload":"foo"}""")
        after(90) { helper.send("""{"reset":true}""") }
        advanceTimeBy(180)
        arrivals.map { it.time } shouldBe listOf(0L, 0L, 25L, 50L, 75L)
        helper.unload()
    }

    // ---- messaging API ------------------------------------------------------------------------------------------

    private suspend fun TestScope.mapiDone(props: String, msg: String): List<Arrival> {
        val settings = KgObject().also { it["nodeMessageBufferMaxLength"] = KgNumber(3.0) }
        val helper = NodeTestHelper(this, settings)
        helper.load(
            listOf(TriggerNode.type, ForwardingNodes.complete, ForwardingNodes.catch),
            """[{"id":"triggerNode1","type":"trigger",$props,"wires":[[]]},
                {"id":"completeNode1","type":"complete","scope":["triggerNode1"],"uncaught":false,"wires":[["helperNode1"]]},
                {"id":"catchNode1","type":"catch","scope":["triggerNode1"],"uncaught":false,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[[]]}]"""
        )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.getNode("triggerNode1")!!.receive(timedMsg(msg))
        advanceTimeBy(2000)
        val result = arrivals.toList()
        helper.unload()
        return result
    }

    @Test
    fun `should call done() when first message has been processed`() = runTest {
        val result = mapiDone(""""units":"s","duration":"1"""", """{"seq":0,"payload":"A"}""")
        result.map { it.time } shouldBe listOf(0L)
        result[0].msg.containsKey("complete") shouldBe true
    }

    @Test
    fun `should call done() when it receives reset message`() = runTest {
        val result = mapiDone(""""units":"s","duration":"1"""", """{"seq":0,"payload":"A","reset":true}""")
        result.map { "${it.payload}@${it.time}" } shouldBe listOf("${s("A")}@0")
        result[0].msg.containsKey("complete") shouldBe true
    }
}
