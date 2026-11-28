// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * Port of test/nodes/core/function/15-change_spec.js. JSONata cases are not ported (deferred).
 * Duplicate spec names get a numeric suffix.
 */
class ChangeNodeTest {
    private val types = listOf(ChangeNode.type)

    private val contextStorage = KgJson.parse(
        """{"contextStorage":{"memory0":{"module":"memory"},"memory1":{"module":"memory"}}}"""
    ) as KgObject

    private fun msgOf(text: String) = KgJson.parse(text) as KgObject
    private fun s(v: String) = KgString(v)
    private fun n(v: Number) = KgNumber(v.toDouble())

    /** A change node `changeNode1` with [props] wired to `helperNode1`. */
    private fun flow(props: String, z: String? = null) =
        """[{"id":"changeNode1","type":"change",$props,"name":"changeNode","wires":[["helperNode1"]]${z?.let {
            ",\"z\":\"$it\""
        } ?: ""}},
            {"id":"helperNode1","type":"helper","wires":[]${z?.let { ",\"z\":\"$it\"" } ?: ""}}]"""

    private fun legacy(action: String, property: String, from: String, to: String, reg: Boolean = false) = flow(
        """"action":"$action","property":"$property","from":${KgJson.stringify(
            s(from)
        )},"to":${KgJson.stringify(s(to))},"reg":$reg"""
    )

    private fun rules(vararg rules: String, z: String? = null) = flow(""""rules":[${rules.joinToString(",")}]""", z)

    /** Loads [flow], runs [before], sends [input] to changeNode1 and checks the message helperNode1 receives. */
    private suspend fun TestScope.single(
        flow: String,
        input: KgObject,
        helper: NodeTestHelper = NodeTestHelper(this),
        before: suspend (KgNode) -> Unit = {},
        check: suspend (msg: KgObject, node: KgNode) -> Unit,
    ) {
        helper.load(types, flow)
        val node = helper.getNode("changeNode1")!!
        before(node)
        node.receive(input)
        check(helper.helperNode("helperNode1").awaitMessage(), node)
        helper.unload()
    }

    private fun KgValue.path(vararg keys: String): KgValue = keys.fold(this) { v, k -> (v as KgObject)[k] }

    private suspend fun TestScope.defaults(action: String?): ChangeNode {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"c1","type":"change","name":"change1"${action?.let {
                ",\"action\":\"$it\""
            } ?: ""}}]"""
        )
        return (helper.getNode("c1") as ChangeNode).also {
            it.name shouldBe "change1"
            helper.unload()
        }
    }

    @Test
    fun `should load node with defaults`() = runTest {
        val rule = defaults(null).rules.single()
        rule.t shouldBe KgUndefined
        rule.p shouldBe s("")
        rule.pt shouldBe "msg"
        rule.tot shouldBe "str"
        rule.fromt shouldBe "str"
    }

    @Test
    fun `should load defaults if set to replace`() = runTest {
        val rule = defaults("replace").rules.single()
        rule.t shouldBe s("set")
        rule.p shouldBe s("")
        rule.pt shouldBe "msg"
        rule.to shouldBe s("")
        rule.tot shouldBe "str"
        rule.fromt shouldBe "str"
    }

    @Test
    fun `should load defaults if set to change`() = runTest {
        val rule = defaults("change").rules.single()
        rule.t shouldBe s("change")
        rule.p shouldBe s("")
        rule.from shouldBe s("")
        rule.fromRE!!.flags shouldBe "g"
        rule.fromRE!!.source shouldBe ""
        rule.to shouldBe s("")
        rule.tot shouldBe "str"
        rule.fromt shouldBe "str"
    }

    @Test
    fun `should no-op if there are no rules`() = runTest {
        val sent = msgOf("""{"payload":"leaveMeAlong"}""")
        single(
            """[{"id":"changeNode1","type":"change","rules":[],"action":"","property":"","from":"","to":"","reg":false,"name":"changeNode","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
            sent
        ) { msg, _ ->
            assertTrue(
                msg.deepEquals(
                    msgOf("""{"payload":"leaveMeAlong"}""").also {
                        it["_msgid"] =
                            msg["_msgid"]
                    }
                )
            )
        }
    }

    // ---- #set -------------------------------------------------------------------------------------------------------

    @Test fun `set - sets the value of the message property`() = runTest {
        single(legacy("replace", "payload", "", "changed"), msgOf("""{"payload":"changeMe"}""")) { msg, _ ->
            msg["payload"] shouldBe
                s("changed")
        }
    }

    @Test fun `set - sets the value of global context property`() = runTest {
        single(
            rules("""{ "t":"set","p":"globalValue","pt":"global","to":"changed","tot":"str"}"""),
            msgOf("""{"payload":""}"""),
            before = { it.context.global.set("globalValue", s("changeMe")) }
        ) { _, node -> node.context.global.get("globalValue") shouldBe s("changed") }
    }

    @Test fun `set - sets the value of persistable global context property`() = runTest {
        single(
            rules("""{ "t":"set","p":"#:(memory1)::globalValue","pt":"global","to":"changed","tot":"str"}"""),
            msgOf("""{"payload":""}"""),
            NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.global.set("globalValue", s("changeMe"), "memory1")
            }
        ) { _, node -> node.context.global.get("globalValue", "memory1") shouldBe s("changed") }
    }

    @Test fun `set - sets the value and type of the message property`() = runTest {
        single(
            rules("""{ "t": "set", "p": "payload", "pt": "msg", "to": "12345", "tot": "num" }"""),
            msgOf("""{"payload":"changeMe"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe n(12345)
        }
    }

    @Test fun `set - sets the value of an already set multi-level message property`() = runTest {
        single(legacy("replace", "foo.bar", "", "bar"), msgOf("""{"foo":{"bar":"foo"}}""")) { msg, _ ->
            msg.path("foo", "bar") shouldBe
                s("bar")
        }
    }

    @Test fun `set - sets the value of an empty multi-level message property`() = runTest {
        single(legacy("replace", "foo.bar", "", "bar"), msgOf("""{}""")) { msg, _ ->
            msg.path("foo", "bar") shouldBe
                s("bar")
        }
    }

    @Test fun `set - sets the value of a message property to another message property`() = runTest {
        single(legacy("replace", "foo", "", "msg.fred"), msgOf("""{"fred":"bar"}""")) { msg, node ->
            val rule = (node as ChangeNode).rules[0]
            rule.t shouldBe s("set")
            rule.tot shouldBe "msg"
            msg["foo"] shouldBe s("bar")
        }
    }

    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    @Test
    fun `set - sets the value of a multi-level message property to another multi-level message property`() = runTest {
        single(legacy("replace", "foo.bar", "", "msg.fred.red"), msgOf("""{"fred":{"red":"bar"}}""")) { msg, _ ->
            msg.path("foo", "bar") shouldBe
                s("bar")
        }
    }

    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    @Test
    fun `set - doesn't set the value of a message property when the 'to' message property does not exist`() = runTest {
        single(legacy("replace", "foo.bar", "", "msg.fred.red"), msgOf("""{}""")) { msg, _ ->
            msg["foo"] shouldBe
                KgUndefined
        }
    }

    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    @Test
    fun `set - overrides the value of a message property when the 'to' message property does not exist`() = runTest {
        single(legacy("replace", "payload", "", "msg.foo"), msgOf("""{"payload":"Hello"}""")) { msg, _ ->
            msg["payload"] shouldBe
                KgUndefined
        }
    }

    @Test fun `set - sets the message property to null when the 'to' message property equals null`() = runTest {
        single(legacy("replace", "payload", "", "msg.foo"), msgOf("""{"payload":"Hello","foo":null}""")) { msg, _ ->
            msg["payload"] shouldBe
                KgNull
        }
    }

    @Test fun `set - does not set other properties using = inside to property`() = runTest {
        single(legacy("replace", "payload", "", "msg.otherProp=10"), msgOf("""{"payload":"changeMe"}""")) { msg, _ ->
            msg["payload"] shouldBe
                KgUndefined
        }
    }

    @Test fun `set - splits dot delimited properties into objects`() = runTest {
        single(legacy("replace", "pay.load", "", "10"), msgOf("""{"pay":{"load":"changeMe"}}""")) { msg, _ ->
            msg.path("pay", "load") shouldBe
                s("10")
        }
    }

    @Test fun `set - changes the value to flow context property`() = runTest {
        single(
            rules("""{"t":"set","p":"payload","to":"flowValue","tot":"flow"}""", z = "flow"),
            msgOf("""{"payload":""}"""),
            before = { it.context.flow.set("flowValue", s("Hello World!")) }
        ) { msg, _ -> msg["payload"] shouldBe s("Hello World!") }
    }

    @Test fun `set - changes the value to persistable flow context property`() = runTest {
        single(
            rules("""{"t":"set","p":"payload","to":"#:(memory1)::flowValue","tot":"flow"}""", z = "flow"),
            msgOf("""{"payload":""}"""),
            NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.flow.set("flowValue", s("Hello World!"), "memory1")
            }
        ) { msg, _ -> msg["payload"] shouldBe s("Hello World!") }
    }

    @Test fun `set - changes the value to global context property`() = runTest {
        single(
            rules("""{"t":"set","p":"payload","to":"globalValue","tot":"global"}"""),
            msgOf("""{"payload":""}"""),
            before = { it.context.global.set("globalValue", s("Hello World!")) }
        ) { msg, _ -> msg["payload"] shouldBe s("Hello World!") }
    }

    @Test fun `set - changes the value to persistable global context property`() = runTest {
        single(
            rules("""{"t":"set","p":"payload","to":"#:(memory1)::globalValue","tot":"global"}"""),
            msgOf("""{"payload":""}"""),
            NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.global.set("globalValue", s("Hello World!"), "memory1")
            }
        ) { msg, _ -> msg["payload"] shouldBe s("Hello World!") }
    }

    @Test fun `set - changes the value to a number`() = runTest {
        single(rules("""{"t":"set","p":"payload","to":"123","tot":"num"}"""), msgOf("""{"payload":""}""")) { msg, _ ->
            msg["payload"] shouldBe
                n(123)
        }
    }

    @Test fun `set - changes the value to a boolean value`() = runTest {
        single(rules("""{"t":"set","p":"payload","to":"true","tot":"bool"}"""), msgOf("""{"payload":""}""")) { msg, _ ->
            msg["payload"] shouldBe
                KgBool(true)
        }
    }

    @Test fun `set - changes the value to a js object`() = runTest {
        single(rules("""{"t":"set","p":"payload","to":"{\"a\":123}","tot":"json"}"""), msgOf("""{"payload":""}""")) {
                msg,
                _,
            ->
            assertTrue(msg["payload"].deepEquals(msgOf("""{"a":123}""")))
        }
    }

    @Test fun `set - changes the value to a buffer object`() = runTest {
        single(
            rules("""{"t":"set","p":"payload","to":"[72,101,108,108,111,32,87,111,114,108,100]","tot":"bin"}"""),
            msgOf("""{"payload":""}""")
        ) {
                msg,
                _,
            ->
            assertTrue(msg["payload"].deepEquals(KgBuffer("Hello World".encodeToByteArray())))
        }
    }

    @Test fun `set - sets the value of the message property to the current timestamp`() = runTest {
        single(rules("""{"t":"set","p":"ts","pt":"msg","to":"","tot":"date"}"""), msgOf("""{"payload":0}""")) {
                msg,
                _,
            ->
            val now = KnotengruenClock.System.nowMillis().toDouble()
            assertTrue(kotlin.math.abs(now - (msg["ts"] as KgNumber).value) < 1000)
        }
    }

    private fun envHelper(scope: TestScope) = NodeTestHelper(scope, env = mapOf("NR_TEST_A" to "foo"))

    @Test fun `set - env var - sets the value using env property`() = runTest {
        single(
            rules("""{"t":"set","p":"payload","pt":"msg","to":"NR_TEST_A","tot":"env"}"""),
            msgOf("""{"payload":"123","topic":"ABC"}"""),
            envHelper(this)
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("foo")
        }
    }

    private val envRule = """"rules":[{"t":"set","p":"payload","pt":"msg","to":"NR_TEST_A","tot":"env"}],"name":"ch""" +
        """angeNode","wires":[["helperNode1"]]"""

    @Test fun `set - env var - sets the value using env property from tab`() = runTest {
        single(
            """[{"id":"tab1","type":"tab","env":[{"name":"NR_TEST_A", "value":"bar", "type": "str"}]},
                {"id":"changeNode1","type":"change","z":"tab1",$envRule},
                {"id":"helperNode1","type":"helper","wires":[]}]""",
            msgOf("""{"payload":"123","topic":"ABC"}"""),
            envHelper(this)
        ) { msg, _ -> msg["payload"] shouldBe s("bar") }
    }

    @Test fun `set - env var - sets the value using env property from group`() = runTest {
        single(
            """[{"id":"flow","type":"tab"},
                {"id":"group1","type":"group","env":[{"name":"NR_TEST_A", "value":"bar", "type": "str"}],"z":"flow"},
                {"id":"changeNode1","type":"change","g":"group1",$envRule,"z":"flow"},
                {"id":"helperNode1","type":"helper","wires":[],"z":"flow"}]""",
            msgOf("""{"payload":"123","topic":"ABC"}"""),
            envHelper(this)
        ) { msg, _ -> msg["payload"] shouldBe s("bar") }
    }

    @Test fun `set - env var - sets the value using env property from nested group`() = runTest {
        single(
            """[{"id":"flow","type":"tab"},
                {"id":"group1","type":"group","env":[{"name":"NR_TEST_A", "value":"bar", "type": "str"}],"z":"flow"},
                {"id":"group2","type":"group","g":"group1","env":[],"z":"flow"},
                {"id":"changeNode1","type":"change","g":"group2",$envRule,"z":"flow"},
                {"id":"helperNode1","type":"helper","wires":[],"z":"flow"}]""",
            msgOf("""{"payload":"123","topic":"ABC"}"""),
            envHelper(this)
        ) { msg, _ -> msg["payload"] shouldBe s("bar") }
    }

    @Test
    fun `set - reports invalid jsonata expression`() = runTest {
        // Adapted: JSONata is deferred, so the node reports "unsupported: jsonata" and passes no message.
        val helper = NodeTestHelper(this)
        helper.load(types, rules("""{"t":"set","p":"payload","to":"${'$'}invalid(payload)","tot":"jsonata"}"""))
        helper.getNode("changeNode1")!!.receive(msgOf("""{"payload":"Hello World!"}"""))
        advanceUntilIdle()
        helper.calls("changeNode1").errors.single().message shouldBe "Error: unsupported: jsonata"
        helper.helperNode("helperNode1").messages.size shouldBe 0
        helper.unload()
    }

    @Test fun `set - sets the value of a message property using a nested property`() = runTest {
        single(
            flow(
                """"rules":[{"t":"set","p":"payload","pt":"msg","to":"lookup[msg.topic]","tot":"msg"}],"action":"","property":"","from":"","to":"","reg":false"""
            ),
            msgOf("""{"payload":"","lookup":{"a":1,"b":2},"topic":"b"}""")
        ) { msg, _ -> msg["payload"] shouldBe n(2) }
    }

    @Test fun `set - sets the value of a nested message property using a message property`() = runTest {
        single(
            flow(
                """"rules":[{"t":"set","p":"lookup[msg.topic]","pt":"msg","to":"payload","tot":"msg"}],"action":"","property":"","from":"","to":"","reg":false"""
            ),
            msgOf("""{"payload":"newValue","lookup":{"a":1,"b":2},"topic":"b"}""")
        ) { msg, _ -> msg.path("lookup", "b") shouldBe s("newValue") }
    }

    private suspend fun TestScope.nestedFlowLookup() = single(
        flow(
            """"rules":[{"t":"set","p":"payload","pt":"msg","to":"lookup[msg.topic]","tot":"flow"}],"action":"","property":"","from":"","to":"","reg":false""",
            z = "flow"
        ),
        msgOf("""{"payload":"","topic":"b"}"""),
        before = { it.context.flow.set("lookup", msgOf("""{"a":1,"b":2}""")) }
    ) { msg, _ -> msg["payload"] shouldBe n(2) }

    @Test fun `set - sets the value of a message property using a nested property in flow context`() = runTest {
        nestedFlowLookup()
    }

    @Test fun `set - sets the value of a message property using a nested property in flow context 2`() = runTest {
        nestedFlowLookup()
    }

    @Test fun `set - sets the value of a nested flow context property using a message property`() = runTest {
        single(
            flow(
                """"rules":[{"t":"set","p":"lookup[msg.topic]","pt":"flow","to":"payload","tot":"msg"}],"action":"","property":"","from":"","to":"","reg":false""",
                z = "flow"
            ),
            msgOf("""{"payload":"newValue","topic":"b"}"""),
            before = { it.context.flow.set("lookup", msgOf("""{"a":1,"b":2}""")) }
        ) { msg, node ->
            msg["payload"] shouldBe s("newValue")
            node.context.flow.get("lookup.b") shouldBe s("newValue")
        }
    }

    @Test fun `set - deep copies the property if selected`() = runTest {
        val originalObject = msgOf("""{"a":{"b":2}}""")
        single(
            rules("""{"t":"set","p":"payload","pt":"msg","to":"source","tot":"msg","dc":true}"""),
            KgObject().also { it["source"] = originalObject }
        ) { msg, _ ->
            KgJson.stringify(msg["payload"]) shouldBe KgJson.stringify(originalObject)
            assertNotSame(originalObject, msg["payload"])
            (originalObject["a"] as KgObject)["c"] = n(3)
            (msg.path("payload", "a") as KgObject).containsKey("c") shouldBe false
        }
    }

    // ---- #change ----------------------------------------------------------------------------------------------------

    @Test fun `change - changes the value of the message property`() = runTest {
        single(legacy("change", "payload", "Hello", "Goodbye"), msgOf("""{"payload":"Hello World!"}""")) { msg, _ ->
            msg["payload"] shouldBe
                s("Goodbye World!")
        }
    }

    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    @Test
    fun `change - changes the value and doesnt change type of the message property for partial match`() = runTest {
        single(
            rules(
                """{ "t": "change", "p": "payload", "pt": "msg", "from": "123", "fromt": "str", "to": "456", "tot": "num" }"""
            ),
            msgOf("""{"payload":"Change123Me"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("Change456Me")
        }
    }

    @Test fun `change - changes the value and type of the message property if a complete match - number`() = runTest {
        single(
            rules(
                """{ "t": "change", "p": "payload", "pt": "msg", "from": "123", "fromt": "str", "to": "456", "tot": "num" }"""
            ),
            msgOf("""{"payload":"123"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe n(456)
        }
    }

    @Test fun `change - changes the value and type of the message property if a complete match - boolean`() = runTest {
        single(
            rules(
                """{ "t": "change", "p": "payload.a", "pt": "msg", "from": "123", "fromt": "str", "to": "true", "tot": "bool" }""",
                """{ "t": "change", "p": "payload.b", "pt": "msg", "from": "456", "fromt": "str", "to": "false", "tot": "bool" }"""
            ),
            msgOf("""{"payload": { "a": "123", "b": "456" }}""")
        ) { msg, _ ->
            msg.path("payload", "a") shouldBe KgBool(true)
            msg.path("payload", "b") shouldBe KgBool(false)
        }
    }

    @Test fun `change - changes the value of a multi-level message property`() = runTest {
        single(legacy("change", "foo.bar", "Hello", "Goodbye"), msgOf("""{"foo":{"bar":"Hello World!"}}""")) { msg, _ ->
            msg.path("foo", "bar") shouldBe
                s("Goodbye World!")
        }
    }

    @Test fun `change - sends unaltered message if the changed message property does not exist`() = runTest {
        single(legacy("change", "foo", "Hello", "Goodbye"), msgOf("""{"payload":"Hello World!"}""")) { msg, _ ->
            msg["payload"] shouldBe
                s("Hello World!")
        }
    }

    @Test fun `change - sends unaltered message if a changed multi-level message property does not exist`() = runTest {
        single(legacy("change", "foo.bar", "Hello", "Goodbye"), msgOf("""{"payload":"Hello World!"}""")) { msg, _ ->
            msg["payload"] shouldBe
                s("Hello World!")
        }
    }

    @Test fun `change - changes the value of the message property based on a regex`() = runTest {
        single(
            rules(
                """{ "t": "change", "p": "payload.a", "pt": "msg", "from": "\\d+", "fromt": "re", "to": "NUMBER", "tot": "str" }""",
                """{ "t": "change", "p": "payload.b", "pt": "msg", "from": "on", "fromt": "re", "to": "true", "tot": "bool" }""",
                """{ "t": "change", "p": "payload.c", "pt": "msg", "from": "off", "fromt": "re", "to": "false", "tot": "bool" }"""
            ),
            msgOf("""{"payload":{ "a": "Replace all numbers 12 and 14", "b": "on", "c": "off" } }""")
        ) { msg, _ ->
            msg.path("payload", "a") shouldBe s("Replace all numbers NUMBER and NUMBER")
            msg.path("payload", "b") shouldBe KgBool(true)
            msg.path("payload", "c") shouldBe KgBool(false)
        }
    }

    @Test fun `change - supports regex groups`() = runTest {
        single(legacy("change", "payload", "(Hello)", "$1-$1-$1", reg = true), msgOf("""{"payload":"Hello World"}""")) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("Hello-Hello-Hello World")
        }
    }

    @Test fun `change - reports invalid regex`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, legacy("change", "payload", "\\+**+", "NUMBER", reg = true))
        val logEvents = helper.logs.filter { it.type == "change" }
        logEvents.size shouldBe 1
        logEvents[0].level shouldBe LogLevel.ERROR
        logEvents[0].id shouldBe "changeNode1"
        helper.unload()
    }

    @Test fun `change - supports regex groups - new rule format`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"(Hello)","to":"$1-$1-$1","fromt":"re","tot":"str"}"""),
            msgOf("""{"payload":"Hello World"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("Hello-Hello-Hello World")
        }
    }

    @Test fun `change - changes the value - new rule format`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"ABC","to":"123","fromt":"str","tot":"str"}"""),
            msgOf("""{"payload":"abcABCabc"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("abc123abc")
        }
    }

    @Test fun `change - changes the value using msg property`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"topic","to":"123","fromt":"msg","tot":"str"}"""),
            msgOf("""{"payload":"abcABCabc","topic":"ABC"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("abc123abc")
        }
    }

    private suspend fun TestScope.changeFromContext(
        from: String,
        fromt: String,
        value: KgValue,
        payload: KgValue,
        expected: KgValue,
        store: String? = null,
        z: String? = null,
        to: String = "123",
    ) = single(
        rules("""{"t":"change","p":"payload","from":"$from","to":"$to","fromt":"$fromt","tot":"str"}""", z = z),
        KgObject().also { it["payload"] = payload },
        if (store == null) NodeTestHelper(this) else NodeTestHelper(this, settings = contextStorage),
        before = { (if (fromt == "flow") it.context.flow else it.context.global).set("topic", value, store) }
    ) { msg, _ -> msg["payload"] shouldBe expected }

    @Test fun `change - changes the value using flow context property`() = runTest {
        changeFromContext("topic", "flow", s("ABC"), s("abcABCabc"), s("abc123abc"), z = "flow")
    }

    @Test fun `change - changes the value using persistable flow context property`() = runTest {
        changeFromContext("#:(memory1)::topic", "flow", s("ABC"), s("abcABCabc"), s("abc123abc"), "memory1", z = "flow")
    }

    @Test fun `change - changes the value using global context property`() = runTest {
        changeFromContext("topic", "global", s("ABC"), s("abcABCabc"), s("abc123abc"))
    }

    @Test fun `change - changes the value using persistable global context property`() = runTest {
        changeFromContext("#:(memory1)::topic", "global", s("ABC"), s("abcABCabc"), s("abc123abc"), "memory1")
    }

    @Test fun `change - changes the number using global context property`() = runTest {
        changeFromContext("topic", "global", n(123), n(123), s("ABC"), to = "ABC")
    }

    @Test fun `change - changes the number using persistable global context property`() = runTest {
        changeFromContext("#:(memory1)::topic", "global", n(123), n(123), s("ABC"), "memory1", to = "ABC")
    }

    @Test fun `change - changes the value using number - string payload`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"123","to":"456","fromt":"num","tot":"str"}"""),
            msgOf("""{"payload":"123"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe
                s("456")
        }
    }

    @Test fun `change - changes the value using number - number payload`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"123","to":"abc","fromt":"num","tot":"str"}"""),
            msgOf("""{"payload":123}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe
                s("abc")
        }
    }

    @Test fun `change - changes the value using boolean - string payload`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"true","to":"xxx","fromt":"bool","tot":"str"}"""),
            msgOf("""{"payload":"true"}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe
                s("xxx")
        }
    }

    @Test fun `change - changes the value using boolean - boolean payload`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"true","to":"xxx","fromt":"bool","tot":"str"}"""),
            msgOf("""{"payload":true}""")
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe
                s("xxx")
        }
    }

    /** A change rule on context `payload` (pt = flow/global); checks the context value afterwards. */
    private suspend fun TestScope.changeContext(
        pt: String,
        from: String,
        fromt: String,
        to: String,
        tot: String,
        initial: KgValue,
        expected: KgValue,
        persistable: Boolean,
    ) {
        val p = if (persistable) "#:(memory1)::payload" else "payload"
        val store = if (persistable) "memory1" else null
        single(
            """[{"id":"changeNode1","type":"change","rules":[{ "t": "change", "p": "$p", "pt": "$pt", "from": "$from", "fromt": "$fromt", "to": "$to", "tot": "$tot" }],"reg":false,"name":"changeNode","wires":[["helperNode1"]],"z":"flow"},
                {"id":"helperNode1","type":"helper","wires":[],"z":"flow"}]""",
            msgOf("""{"payload":""}"""),
            if (persistable) NodeTestHelper(this, settings = contextStorage) else NodeTestHelper(this),
            before = { (if (pt == "flow") it.context.flow else it.context.global).set("payload", initial, store) }
        ) { _, node ->
            (if (pt == "flow") node.context.flow else node.context.global).get("payload", store) shouldBe
                expected
        }
    }

    @Test fun `change - changes the value of the global context`() = runTest {
        changeContext("global", "Hello", "str", "Goodbye", "str", s("Hello World!"), s("Goodbye World!"), false)
    }

    @Test fun `change - changes the value of the persistable global context`() = runTest {
        changeContext("global", "Hello", "str", "Goodbye", "str", s("Hello World!"), s("Goodbye World!"), true)
    }

    @Test fun `change - changes the value and doesnt change type of the flow context for partial match`() = runTest {
        changeContext("flow", "123", "str", "456", "num", s("Change123Me"), s("Change456Me"), false)
    }

    @Test fun `change - changes the value and doesnt change type of the persistable flow context for partial match`() =
        runTest {
            changeContext("flow", "123", "str", "456", "num", s("Change123Me"), s("Change456Me"), true)
        }

    @Test fun `change - changes the value and type of the flow context if a complete match`() = runTest {
        changeContext("flow", "123", "str", "456", "num", s("123"), n(456), false)
    }

    @Test fun `change - changes the value and type of the persistable flow context if a complete match`() = runTest {
        changeContext("flow", "123", "str", "456", "num", s("123"), n(456), true)
    }

    @Test fun `change - changes the value using number - number flow context`() = runTest {
        changeContext("flow", "123", "num", "abc", "str", n(123), s("abc"), false)
    }

    @Test fun `change - changes the value using number - number persistable flow context`() = runTest {
        changeContext("flow", "123", "num", "abc", "str", n(123), s("abc"), true)
    }

    @Test fun `change - changes the value using boolean - boolean flow context`() = runTest {
        changeContext("flow", "true", "bool", "abc", "str", KgBool(true), s("abc"), false)
    }

    @Test fun `change - changes the value using boolean - boolean persistable flow context`() = runTest {
        changeContext("flow", "true", "bool", "abc", "str", KgBool(true), s("abc"), true)
    }

    @Test fun `change - reports invalid fromValue`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, rules("""{"t":"change","p":"payload","from":"null","fromt":"msg","to":"abc","tot":"str"}"""))
        helper.getNode("changeNode1")!!.receive(msgOf("""{"payload":"","null":null}"""))
        advanceUntilIdle()
        val logEvents = helper.logs.filter { it.type == "change" }
        logEvents.size shouldBe 1
        logEvents[0].level shouldBe LogLevel.ERROR
        logEvents[0].id shouldBe "changeNode1"
        helper.unload()
    }

    @Test fun `change - env var - changes the value using env property`() = runTest {
        single(
            rules("""{"t":"change","p":"payload","from":"topic","to":"NR_TEST_A","fromt":"msg","tot":"env"}"""),
            msgOf("""{"payload":"abcABCabc","topic":"ABC"}"""),
            envHelper(this)
        ) {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("abcfooabc")
        }
    }

    // ---- #delete ----------------------------------------------------------------------------------------------------

    @Test fun `delete - deletes the value of the message property`() = runTest {
        single(legacy("delete", "payload", "", ""), msgOf("""{"payload":"This won't get through!"}""")) { msg, _ ->
            msg.containsKey("payload") shouldBe
                false
        }
    }

    @Test fun `delete - deletes the value of global context property`() = runTest {
        single(
            rules("""{ "t": "delete", "p": "globalValue", "pt": "global"}"""),
            msgOf("""{"payload":""}"""),
            before = { it.context.global.set("globalValue", s("Hello World!")) }
        ) { _, node -> node.context.global.get("globalValue") shouldBe KgUndefined }
    }

    @Test fun `delete - deletes the value of persistable global context property`() = runTest {
        single(
            rules("""{ "t": "delete", "p": "#:(memory1)::globalValue", "pt": "global"}"""),
            msgOf("""{"payload":""}"""),
            NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.global.set("globalValue", s("Hello World!"), "memory1")
            }
        ) { _, node -> node.context.global.get("globalValue", "memory1") shouldBe KgUndefined }
    }

    @Test fun `delete - deletes the value of a multi-level message property`() = runTest {
        single(
            legacy("delete", "foo.bar", "", ""),
            msgOf("""{"payload":"This won't get through!", "foo":{"bar":"This will be deleted!"}}""")
        ) {
                msg,
                _,
            ->
            (msg["foo"] as KgObject).containsKey("bar") shouldBe false
        }
    }

    @Test fun `delete - sends unaltered message if the deleted message property does not exist`() = runTest {
        single(legacy("delete", "foo", "", ""), msgOf("""{"payload":"payload"}""")) { msg, _ ->
            msg.containsKey("foo") shouldBe false
            msg["payload"] shouldBe s("payload")
        }
    }

    @Test fun `delete - sends unaltered message if a deleted multi-level message property does not exist`() = runTest {
        single(legacy("delete", "foo.bar", "", ""), msgOf("""{"payload":"payload"}""")) { msg, _ ->
            msg.containsKey("foo") shouldBe false
            msg["payload"] shouldBe s("payload")
        }
    }

    // ---- #move ------------------------------------------------------------------------------------------------------

    private fun move(p: String, to: String) = rules("""{"t":"move","p":"$p","pt":"msg","to":"$to","tot":"msg"}""")

    @Test fun `move - moves the value of the message property`() = runTest {
        single(
            move("topic", "payload"),
            msgOf("""{"topic":"You've got to move it move it.", "payload":{"foo":"bar"}}""")
        ) {
                msg,
                _,
            ->
            msg.containsKey("topic") shouldBe false
            msg["payload"] shouldBe s("You've got to move it move it.")
        }
    }

    @Test fun `move - moves the value of a message property object`() = runTest {
        single(move("topic", "payload"), msgOf("""{"topic":{"foo":{"bar":1}}, "payload":"String"}""")) { msg, _ ->
            msg.containsKey("topic") shouldBe false
            msg.path("payload", "foo", "bar") shouldBe n(1)
        }
    }

    @Test fun `move - moves the value of a message property object to itself`() = runTest {
        single(move("payload", "payload"), msgOf("""{"payload":"bar"}""")) { msg, _ ->
            msg["payload"] shouldBe s("bar")
        }
    }

    @Test fun `move - moves the value of a message property object to a sub-property`() = runTest {
        single(move("payload", "payload.foo"), msgOf("""{"payload":"bar"}""")) { msg, _ ->
            msg.path("payload", "foo") shouldBe
                s("bar")
        }
    }

    @Test fun `move - moves the value of a message sub-property object to a property`() = runTest {
        single(move("payload.foo", "payload"), msgOf("""{"payload":{"foo":"bar"}}""")) { msg, _ ->
            msg["payload"] shouldBe
                s("bar")
        }
    }

    // ---- multiple rules ---------------------------------------------------------------------------------------------

    @Test fun `multiple rules - handles multiple rules`() = runTest {
        single(
            rules(
                """{"t":"set","p":"payload","to":"newValue"}""",
                """{"t":"change","p":"changeProperty","from":"this","to":"that"}""",
                """{"t":"delete","p":"deleteProperty"}"""
            ),
            msgOf(
                """{"payload":"changeMe","changeProperty":"change this value","deleteProperty":"delete this value"}"""
            )
        ) { msg, _ ->
            msg["payload"] shouldBe s("newValue")
            msg["changeProperty"] shouldBe s("change that value")
            msg["deleteProperty"] shouldBe KgUndefined
        }
    }

    @Test fun `multiple rules - applies multiple rules in order`() = runTest {
        single(
            rules(
                """{"t":"set","p":"payload","to":"a this (hi)"}""",
                """{"t":"change","p":"payload","from":"this","to":"that"}""",
                """{"t":"change","p":"payload","from":"\\(.*\\)","to":"[new]","re":true}"""
            ),
            msgOf("""{"payload":"changeMe"}""")
        ) { msg, _ -> msg["payload"] shouldBe s("a that [new]") }
    }

    private suspend fun TestScope.twoStores(tot0: String, tot1: String) = single(
        """[{"id":"changeNode1","z":"t1","type":"change","wires":[["helperNode1"]],"rules":[
              {"t":"set","p":"val0","to":"#:(memory0)::val","tot":"$tot0"},{"t":"set","p":"val1","to":"#:(memory1)::val","tot":"$tot1"}]},
            {"id":"helperNode1","z":"t1","type":"helper","wires":[]}]""",
        msgOf("""{"payload":""}"""),
        NodeTestHelper(this, settings = contextStorage),
        before = {
            (if (tot0 == "flow") it.context.flow else it.context.global).set("val", s("foo"), "memory0")
            (if (tot1 == "flow") it.context.flow else it.context.global).set("val", s("bar"), "memory1")
        }
    ) { msg, _ ->
        msg["val0"] shouldBe s("foo")
        msg["val1"] shouldBe s("bar")
    }

    @Test fun `multiple rules - can access two persistable flow context property`() = runTest {
        twoStores("flow", "flow")
    }

    @Test fun `multiple rules - can access two persistable global context property`() = runTest {
        twoStores("global", "global")
    }

    @Test fun `multiple rules - can access persistable global & flow context property`() = runTest {
        twoStores("flow", "global")
    }
}
