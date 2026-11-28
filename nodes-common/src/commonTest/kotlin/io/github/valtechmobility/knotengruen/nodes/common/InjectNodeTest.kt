// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.github.valtechmobility.knotengruen.testkit.asKnotengruenClock
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Port of `test/nodes/core/common/20-inject_spec.js` (timers run in virtual time).
 * Skipped: `should inject multiple properties` (its `y` property is JSONata), `should report invalid JSONata
 * expression` and the JSONata property of `should inject custom properties in posted message` are adapted to the
 * "unsupported: jsonata" error.
 */
class InjectNodeTest {
    private val contextSettings = KgJson.parse(
        """{"contextStorage":{"memory0":{"module":"memory"},"memory1":{"module":"memory"}}}"""
    ) as KgObject

    private suspend fun TestScope.load(
        flow: String,
        env: Map<String, String> = emptyMap(),
        settings: KgObject = KgObject(),
    ): NodeTestHelper = NodeTestHelper(this, settings, env).also { it.load(listOf(InjectNode.type), flow) }

    private suspend fun TestScope.basicTest(type: String, value: String, expected: KgValue) {
        val helper = load(
            """[{"id":"flow","type":"tab"},{"id":"n1","type":"inject","topic":"t1","payload":$value,"payloadType":"$type",
               "wires":[["n2"]],"z":"flow"},{"id":"n2","type":"helper","z":"flow"}]"""
        )
        helper.getNode("n1")!!.receive()
        val msg = helper.helperNode("n2").awaitMessage()
        msg["topic"] shouldBe KgString("t1")
        assertTrue(msg["payload"].deepEquals(expected), "payload ${msg["payload"]}")
        helper.unload()
    }

    @Test
    fun `inject value (num)`() = runTest { basicTest("num", "10", KgNumber(10.0)) }

    @Test
    fun `inject value (str)`() = runTest { basicTest("str", "\"10\"", KgString("10")) }

    @Test
    fun `inject value (bool)`() = runTest { basicTest("bool", "true", KgBool(true)) }

    @Test
    fun `inject value (json)`() = runTest {
        basicTest(
            "json",
            "\"{ \\\"x\\\":\\\"vx\\\", \\\"y\\\":\\\"vy\\\", \\\"z\\\":\\\"vz\\\" }\"",
            KgJson.parse("""{"x":"vx","y":"vy","z":"vz"}""")
        )
    }

    @Test
    fun `inject value (bin)`() = runTest { basicTest("bin", "\"[1,2,3,4,5]\"", KgBuffer(byteArrayOf(1, 2, 3, 4, 5))) }

    private suspend fun TestScope.envTest(
        payload: String,
        type: String,
        expected: String,
        extra: String = "",
        g: String = "",
    ) {
        val helper = load(
            """[{"id":"n1","type":"inject","name":"NAME","topic":"t1","payload":"$payload","payloadType":"$type",
               "wires":[["n2"]],"z":"flow"$g},{"id":"n2","type":"helper","z":"flow"}$extra]""",
            env = mapOf("NR_TEST" to "foo")
        )
        helper.getNode("n1")!!.receive()
        val msg = helper.helperNode("n2").awaitMessage()
        msg["payload"] shouldBe KgString(expected)
        helper.unload()
    }

    private val tab = """,{"id":"flow","type":"tab","label":"FLOW"}"""
    private val group = """,{"id":"flow","type":"tab"},{"id":"g0","type":"group","name":"GROUP","z":"flow"}"""

    @Test
    fun `inject value of environment variable `() = runTest { envTest("NR_TEST", "env", "foo") }

    @Test
    fun `inject name of node as environment variable `() = runTest { envTest("NR_NODE_NAME", "env", "NAME") }

    @Test
    fun `inject id of node as environment variable `() = runTest { envTest("NR_NODE_ID", "env", "n1") }

    @Test
    fun `inject path of node as environment variable `() = runTest { envTest("NR_NODE_PATH", "env", "flow/n1") }

    @Test
    fun `inject name of flow as environment variable `() = runTest { envTest("NR_FLOW_NAME", "env", "FLOW", tab) }

    @Test
    fun `inject id of flow as environment variable `() = runTest { envTest("NR_FLOW_ID", "env", "flow", tab) }

    @Test
    fun `inject name of group as environment variable `() = runTest {
        envTest("NR_GROUP_NAME", "env", "GROUP", group, ""","g":"g0"""")
    }

    @Test
    fun `inject id of group as environment variable `() = runTest {
        envTest("NR_GROUP_ID", "env", "g0", group, ""","g":"g0"""")
    }

    @Test
    fun `inject name of node as environment variable by substitution `() = runTest {
        envTest("\${NR_NODE_NAME}", "str", "NAME", tab)
    }

    @Test
    fun `inject id of node as environment variable by substitution `() = runTest {
        envTest("\${NR_NODE_ID}", "str", "n1")
    }

    @Test
    fun `inject path of node as environment variable by substitution `() = runTest {
        envTest("\${NR_NODE_PATH}", "str", "flow/n1")
    }

    @Test
    fun `inject name of flow as environment variable by substitution `() = runTest {
        envTest("\${NR_FLOW_NAME}", "str", "FLOW", tab)
    }

    // the spec has a second case with the same name ('inject id of flow as environment variable ') using substitution
    @Test
    fun `inject id of flow as environment variable (substitution)`() = runTest {
        envTest("\${NR_FLOW_ID}", "str", "flow", tab)
    }

    @Test
    fun `inject name of group as environment variable by substitution `() = runTest {
        envTest("\${NR_GROUP_NAME}", "str", "GROUP", group, ""","g":"g0"""")
    }

    @Test
    fun `inject id of group as environment variable by substitution `() = runTest {
        envTest("\${NR_GROUP_ID}", "str", "g0", group, ""","g":"g0"""")
    }

    private suspend fun TestScope.contextTest(
        // id, payload, payloadType
        injects: List<Triple<String, String, String>>,
        setup: suspend (NodeTestHelper) -> Unit,
        // topic -> payload
        expected: Map<String, String>,
    ) {
        val nodes = injects.joinToString(",") { (id, payload, type) ->
            """{"id":"$id","z":"flow","type":"inject","topic":"t${id.last()}","payload":"$payload","payloadType":"$type","wires":[["n2"]]}"""
        }
        val helper = load("""[$nodes,{"id":"n2","z":"flow","type":"helper"}]""", settings = contextSettings)
        setup(helper)
        injects.forEach { helper.getNode(it.first)!!.receive() }
        val msgs = helper.helperNode("n2").awaitMessages(injects.size)
        msgs.associate { it["topic"].toString() to it["payload"] } shouldBe
            expected.entries.associate { KgString(it.key).toString() to KgString(it.value) }
        helper.unload()
    }

    @Test
    fun `sets the value of flow context property`() = runTest {
        contextTest(listOf(Triple("n1", "flowValue", "flow")), {
            it.getNode("n1")!!.context.flow.set("flowValue", KgString("changeMe"))
        }, mapOf("t1" to "changeMe"))
    }

    @Test
    fun `sets the value of persistable flow context property`() = runTest {
        contextTest(
            listOf(Triple("n1", "#:(memory0)::flowValue", "flow")),
            { it.getNode("n1")!!.context.flow.set("flowValue", KgString("changeMe"), "memory0") },
            mapOf("t1" to "changeMe")
        )
    }

    @Test
    fun `sets the value of two persistable flow context property`() = runTest {
        contextTest(
            listOf(Triple("n0", "#:(memory0)::val", "flow"), Triple("n1", "#:(memory1)::val", "flow")),
            { h ->
                val flow = h.getNode("n0")!!.context.flow
                flow.set("val", KgString("foo"), "memory0")
                flow.set("val", KgString("bar"), "memory1")
            },
            mapOf("t0" to "foo", "t1" to "bar")
        )
    }

    @Test
    fun `sets the value of global context property`() = runTest {
        contextTest(listOf(Triple("n1", "globalValue", "global")), {
            it.getNode("n1")!!.context.global.set("globalValue", KgString("changeMe"))
        }, mapOf("t1" to "changeMe"))
    }

    @Test
    fun `sets the value of persistable global context property`() = runTest {
        contextTest(
            listOf(Triple("n1", "#:(memory1)::val", "global")),
            { it.getNode("n1")!!.context.global.set("val", KgString("foo"), "memory1") },
            mapOf("t1" to "foo")
        )
    }

    @Test
    fun `sets the value of two persistable global context property`() = runTest {
        contextTest(
            listOf(Triple("n0", "#:(memory0)::val", "global"), Triple("n1", "#:(memory1)::val", "global")),
            { h ->
                val global = h.getNode("n0")!!.context.global
                global.set("val", KgString("foo"), "memory0")
                global.set("val", KgString("bar"), "memory1")
            },
            mapOf("t0" to "foo", "t1" to "bar")
        )
    }

    @Test
    fun `sets the value of persistable flow & global context property`() = runTest {
        contextTest(
            listOf(Triple("n0", "#:(memory0)::val", "flow"), Triple("n1", "#:(memory1)::val", "global")),
            { h ->
                val context = h.getNode("n0")!!.context
                context.flow.set("val", KgString("foo"), "memory0")
                context.global.set("val", KgString("bar"), "memory1")
            },
            mapOf("t0" to "foo", "t1" to "bar")
        )
    }

    @Test
    fun `should inject once with default delay property`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","topic":"t1","payload":"","payloadType":"date","once":true,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
            )
        (helper.getNode("n1") as InjectNode).onceDelay shouldBe 100.0
        helper.unload()
    }

    @Test
    fun `should inject once with default delay`() = runTest {
        val timestamp = KnotengruenClock.System.nowMillis() + 1000
        val helper =
            load(
                """[{"id":"n1","type":"inject","topic":"t1","payload":"","payloadType":"date","once":true,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
            )
        val msg = helper.helperNode("n2").awaitMessage()
        currentTime shouldBe 100
        msg["topic"] shouldBe KgString("t1")
        assertTrue((msg["payload"] as KgNumber).value < timestamp)
        helper.unload()
    }

    @Test
    fun `should inject once with 500 msec- delay`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","topic":"t1","payload":"","payloadType":"date","once":true,"onceDelay":0.5,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
            )
        (helper.getNode("n1") as InjectNode).onceDelay shouldBe 500.0
        helper.unload()
    }

    // Adapted: virtual time; the date payload uses the wall clock, so only its type is checked.
    @Test
    fun `should inject once with delay of two seconds`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","topic":"t1","payload":"","payloadType":"date","once":true,"onceDelay":2,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
            )
        val msg = helper.helperNode("n2").awaitMessage()
        currentTime shouldBe 2000
        msg["topic"] shouldBe KgString("t1")
        msg["payload"].shouldBeInstanceOf<KgNumber>()
        helper.unload()
    }

    @Test
    fun `should inject repeatedly`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","payload":"payload","topic":"t2","repeat":0.2,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
            )
        val msgs = helper.helperNode("n2").awaitMessages(3)
        currentTime shouldBe 600
        msgs.forEach {
            it["topic"] shouldBe KgString("t2")
            it["payload"] shouldBe KgString("payload")
        }
        helper.unload()
    }

    @Test
    fun `should inject once with delay of two seconds and repeatedly`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"inject","topic":"t1","payload":"","payloadType":"date","repeat":0.2,"once":true,"onceDelay":1.2,
               "wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        val msgs = helper.helperNode("n2").awaitMessages(3)
        currentTime shouldBe 1600
        msgs.forEach {
            it["topic"] shouldBe KgString("t1")
            it["payload"].shouldBeInstanceOf<KgNumber>()
        }
        helper.unload()
    }

    @Test
    fun `should inject with cron`() = runTest {
        val helper = NodeTestHelper(this, clock = testScheduler.asKnotengruenClock(1_700_000_000_500))
        helper.load(
            listOf(InjectNode.type(KnotengruenTimeZone.UTC)),
            """[{"id":"n1","type":"inject","payloadType":"date","topic":"t3","crontab":"* * * * * *","wires":[["n3"]]},{"id":"n3","type":"helper"}]"""
        )
        val msg = helper.helperNode("n3").awaitMessage()
        currentTime shouldBe 500
        msg["topic"] shouldBe KgString("t3")
        msg["payload"].shouldBeInstanceOf<KgNumber>()
        helper.unload()
    }

    // Adapted: the JSONata property `y` reports "unsupported: jsonata" instead of being evaluated.
    @Test
    fun `should inject multiple properties `() = runTest {
        val helper = load(
            """[{"id":"n1","type":"inject","props":[{"p":"topic","v":"t1","vt":"str"},{"p":"payload","v":"foo","vt":"str"},
               {"p":"x","v":10,"vt":"num"},{"p":"y","v":"x+2","vt":"jsonata"}],"wires":[["n2"]],"z":"flow"},{"id":"n2","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive()
        advanceUntilIdle()
        helper.helperNode("n2").messages.size shouldBe 0
        helper.errorCalls.map { it.second.message } shouldBe listOf("unsupported: jsonata")
        helper.unload()
    }

    @Test
    fun `should inject custom properties in message`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"inject","props":[{"p":"payload","v":"static","vt":"str"},{"p":"topic","v":"static","vt":"str"},
               {"p":"bool1","v":"true","vt":"bool"},{"p":"str1","v":"1","vt":"str"}],"wires":[["n2"]],"z":"flow"},{"id":"n2","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive(
            msgOf(
                """{"__user_inject_props__":[{"p":"topic","v":"t_override","vt":"str"},{"p":"str1","v":"1","vt":"num"},
                   {"p":"num1","v":"1","vt":"num"},{"p":"bool1","v":"false","vt":"bool"}]}"""
            )
        )
        val msg = helper.helperNode("n2").awaitMessage()
        msg.containsKey("payload") shouldBe false
        msg["topic"] shouldBe KgString("t_override")
        msg["str1"] shouldBe KgNumber(1.0)
        msg["num1"] shouldBe KgNumber(1.0)
        msg["bool1"] shouldBe KgBool(false)
        msg.containsKey("__user_inject_props__") shouldBe false
        helper.unload()
    }

    @Test
    fun `should inject multiple properties using legacy props if needed`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"inject","payload":"123","payloadType":"num","topic":"foo","props":[{"p":"topic","vt":"str"},{"p":"payload"}],
               "wires":[["n2"]],"z":"flow"},{"id":"n2","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive()
        val msg = helper.helperNode("n2").awaitMessage()
        msg["topic"] shouldBe KgString("foo")
        msg["payload"] shouldBe KgNumber(123.0)
        helper.unload()
    }

    // Adapted: JSONata is unsupported; the node reports it with done(err) (routed to error).
    @Test
    fun `should report invalid JSONata expression`() = runTest {
        val helper = load(
            """[{"id":"n1","type":"inject","props":[{"p":"topic","v":"t1","vt":"str"},{"p":"payload","v":"@","vt":"jsonata"}],
               "wires":[["n2"]],"z":"flow"},{"id":"n2","type":"helper"}]"""
        )
        helper.getNode("n1")!!.receive()
        advanceUntilIdle()
        helper.errorCalls.size shouldBe 1
        helper.unload()
    }

    @Test
    fun `post - should inject message`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","payloadType":"str","topic":"t4","payload":"hello","wires":[["n4"]]},{"id":"n4","type":"helper"}]"""
            )
        helper.adminRequest("POST", "/inject/n1").status shouldBe 200
        val msg = helper.helperNode("n4").awaitMessage()
        msg["topic"] shouldBe KgString("t4")
        msg["payload"] shouldBe KgString("hello")
        helper.unload()
    }

    // Adapted: the JSONata property is replaced by an env property ("unsupported: jsonata" is covered above).
    @Test
    fun `post - should inject custom properties in posted message`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","payloadType":"str","topic":"t4","payload":"hello","wires":[["n4"]]},{"id":"n4","type":"helper"}]"""
            )
        val body = msgOf(
            """{"__user_inject_props__":[{"p":"topic","v":"t_override","vt":"str"},{"p":"str1","v":"1","vt":"str"},
               {"p":"num1","v":"1","vt":"num"},{"p":"bool1","v":"true","vt":"bool"}]}"""
        )
        helper.adminRequest("POST", "/inject/n1", body).status shouldBe 200
        val msg = helper.helperNode("n4").awaitMessage()
        msg.containsKey("payload") shouldBe false
        msg["topic"] shouldBe KgString("t_override")
        msg["str1"] shouldBe KgString("1")
        msg["num1"] shouldBe KgNumber(1.0)
        msg["bool1"] shouldBe KgBool(true)
        helper.unload()
    }

    @Test
    fun `post - should fail for invalid node`() = runTest {
        val helper = load("""[{"id":"n1","type":"inject","wires":[]}]""")
        helper.adminRequest("POST", "/inject/invalid").status shouldBe 404
        helper.unload()
    }

    // ---- additional cases (not in the spec) --------------------------------------------------------------------

    @Test
    fun `cron at a specific local time fires at the next match`() = runTest {
        // 2023-11-13 is a Monday; start at 10:59:00Z = 11:59:00 local time (UTC+60min)
        val start = 1_699_873_140_000L
        val helper = NodeTestHelper(this, clock = testScheduler.asKnotengruenClock(start))
        helper.load(
            listOf(InjectNode.type(KnotengruenTimeZone.of("+01:00"))),
            """[{"id":"n1","type":"inject","payload":"x","payloadType":"str","crontab":"00 12 * * 1","wires":[["h"]]},{"id":"h","type":"helper"}]"""
        )
        helper.helperNode("h").awaitMessage(120_000)
        currentTime shouldBe 60_000
        helper.unload()
    }

    @Test
    fun `reports too long repeat intervals and stops timers on close`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","repeat":"2147484","wires":[["h"]]},{"id":"n2","type":"inject","repeat":"1","wires":[["h"]]},{"id":"h","type":"helper"}]"""
            )
        helper.errorCalls.map { it.first to it.second.message } shouldBe listOf("n1" to "inject.errors.toolong")
        helper.calls("n2").logs.map { it.second } shouldBe listOf("inject.repeat")
        advanceTimeBy(1001)
        helper.helperNode("h").messages.size shouldBe 1
        helper.unload()
        advanceTimeBy(5000)
        runCurrent()
    }

    @Test
    fun `an invalid crontab prevents the node from starting`() = runTest {
        val helper = load("""[{"id":"n1","type":"inject","crontab":"* *","wires":[]}]""")
        helper.getNode("n1") shouldBe null
        helper.logs.any { it.msg.toString().contains("at least 5 fields") } shouldBe true
        helper.unload()
    }

    @Test
    fun `reports evaluation errors`() = runTest {
        val helper =
            load(
                """[{"id":"n1","type":"inject","props":[{"p":"payload","v":"{bad","vt":"json"},{"p":""}],"wires":[["h"]]},{"id":"h","type":"helper"}]"""
            )
        helper.getNode("n1")!!.receive()
        advanceUntilIdle()
        helper.errorCalls.size shouldBe 1
        helper.helperNode("h").messages.size shouldBe 0
        helper.unload()
    }

    // ---- never-matching crontab and wall-clock jumps (D42) -----------------------------------------------------------

    private class JumpingClock(private val scope: TestScope, private val base: Long) : KnotengruenClock {
        var offset = 0L

        override fun nowMillis(): Long = base + scope.testScheduler.currentTime + offset
    }

    // 2023-11-13T00:00:00Z
    private val midnight = 1_699_833_600_000L
    private val hourMs = 3_600_000L

    private suspend fun TestScope.loadCron(clock: KnotengruenClock, crontab: String): NodeTestHelper =
        NodeTestHelper(this, clock = clock).also {
            it.load(
                listOf(InjectNode.type(KnotengruenTimeZone.UTC)),
                """[{"id":"n1","type":"inject","payload":"x","payloadType":"str","crontab":"$crontab","wires":[["h"]]},
                   {"id":"h","type":"helper"}]"""
            )
            runCurrent()
        }

    @Test
    fun `crontab that never fires reports an error`() = runTest {
        val helper = loadCron(testScheduler.asKnotengruenClock(midnight), "0 0 31 2 *")
        helper.errorCalls.map { it.first to it.second.message } shouldBe
            listOf("n1" to "crontab \"0 0 31 2 *\" never fires")
        helper.unload()
    }

    @Test
    fun `crontab follows a forward wall-clock jump`() = runTest {
        val clock = JumpingClock(this, midnight + 6 * hourMs)
        val helper = loadCron(clock, "0 8 * * *")
        clock.offset = 2 * hourMs - 60_000 // wall clock jumps from 06:00 to 07:59
        helper.helperNode("h").awaitMessage(3 * hourMs)
        currentTime shouldBe 60_000
        helper.unload()
    }

    @Test
    fun `crontab skips a fire time crossed by a large forward jump`() = runTest {
        val clock = JumpingClock(this, midnight + 6 * hourMs)
        val helper = loadCron(clock, "0 8 * * *")
        clock.offset = 5 * hourMs // 06:00 -> 11:00: 08:00 is missed, next is 08:00 tomorrow
        helper.helperNode("h").awaitMessage(30 * hourMs)
        clock.nowMillis() shouldBe midnight + 32 * hourMs
        helper.unload()
    }

    @Test
    fun `crontab follows a backward wall-clock jump`() = runTest {
        val clock = JumpingClock(this, midnight + 7 * hourMs)
        val helper = loadCron(clock, "0 8 * * *")
        clock.offset = -hourMs // wall clock jumps from 07:00 back to 06:00
        helper.helperNode("h").awaitMessage(3 * hourMs)
        currentTime shouldBe 2 * hourMs
        clock.nowMillis() shouldBe midnight + 8 * hourMs
        helper.unload()
    }
}
