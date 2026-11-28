// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of test/nodes/core/function/80-template_spec.js (all 25 cases), plus extra node behaviour. */
class TemplateNodeTest {
    private val types = listOf(TemplateNode.type)

    private val contextStorage = KgJson.parse(
        """{"contextStorage":{"memory0":{"module":"memory"},"memory1":{"module":"memory"},"memory2":{"module":"memory"}}}"""
    ) as KgObject

    private fun msgOf(text: String) = KgJson.parse(text) as KgObject
    private fun s(v: String) = KgString(v)

    /** Flow of template node n1 (with [props]) wired to helper n2, both on tab [z] if given. */
    private fun flow(props: String, z: String? = "t1"): String {
        val zp = z?.let { ""","z":"$it"""" } ?: ""
        return """[{"id":"n1","type":"template"$zp,$props,"wires":[["n2"]]},{"id":"n2","type":"helper"$zp}]"""
    }

    private fun tpl(template: String) = """"template":${KgJson.stringify(s(template))}"""

    /** Loads [flow], runs [before], sends [input] to n1 and returns what n2 receives. */
    private suspend fun TestScope.single(
        flow: String,
        input: String,
        helper: NodeTestHelper = NodeTestHelper(this),
        before: suspend (TemplateNode) -> Unit = {},
        check: suspend (msg: KgObject, node: TemplateNode) -> Unit,
    ) {
        helper.load(types, flow)
        val node = helper.getNode("n1") as TemplateNode
        before(node)
        node.receive(msgOf(input))
        check(helper.helperNode("n2").awaitMessage(), node)
        helper.unload()
    }

    @Test
    fun `should modify payload using node-configured template`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{payload}}")}""", z = null),
            """{"payload":"foo","topic":"bar","template":"this should be ignored as the node has its own template {{payload}}"}"""
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo")
            msg["template"] shouldBe s("this should be ignored as the node has its own template {{payload}}")
        }
    }

    @Test
    fun `should modify the configured property using msg template`() = runTest {
        single(
            flow(""""field":"randomProperty","template":""""", z = null),
            """{"payload":"foo","topic":"bar","template":"payload={{payload}}"}"""
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("foo")
            msg["template"] shouldBe s("payload={{payload}}")
            msg["randomProperty"] shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should be able to overwrite msg template using the template from msg template`() = runTest {
        single(
            flow(""""field":"payload","template":""""", z = null),
            """{"payload":"foo","topic":"bar","template":"topic={{topic}}"}"""
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("topic=bar")
            msg["template"] shouldBe s("topic={{topic}}")
        }
    }

    @Test
    fun `should modify payload from msg template`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, flow(""""field":"payload","template":""""", z = null))
        val n1 = helper.getNode("n1")!!
        n1.receive(msgOf("""{"payload":"foo","topic":"bar","template":"topic={{topic}}"}"""))
        n1.receive(msgOf("""{"payload":"foo","topic":"another bar","template":"topic={{topic}}"}"""))
        n1.receive(msgOf("""{"payload":"foo","topic":"bar","template":"payload={{payload}}"}"""))
        val received = helper.helperNode("n2").awaitMessages(3)
        received[0]["topic"] shouldBe s("bar")
        received[0]["payload"] shouldBe s("topic=bar")
        received[0]["template"] shouldBe s("topic={{topic}}")
        received[1]["topic"] shouldBe s("another bar")
        received[1]["payload"] shouldBe s("topic=another bar")
        received[1]["template"] shouldBe s("topic={{topic}}")
        received[2]["topic"] shouldBe s("bar")
        received[2]["payload"] shouldBe s("payload=foo")
        received[2]["template"] shouldBe s("payload={{payload}}")
        helper.unload()
    }

    @Test
    fun `env var - should modify payload from env variable`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{env.TEST}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, env = mapOf("TEST" to "xyzzy"))
        ) { msg, _ -> msg["payload"] shouldBe s("payload=xyzzy") }
    }

    @Test
    fun `should modify payload from flow context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{flow.value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            before = { it.context.flow.set("value", s("foo")) }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should modify payload from persistable flow context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{flow[memory1].value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage),
            before = { it.context.flow.set("value", s("foo"), "memory1") }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo")
        }
    }

    private val nested = "{{#flow.time}}time={{flow.time}}{{/flow.time}}{{^flow.time}}!time{{/flow.time}}" +
        "{{#flow.random}}random={{flow.random}}randomtime={{flow.randomtime}}{{/flow.random}}{{^flow.random}}!random{{/flow.random}}"

    @Test
    fun `should handle nested context tags - property not set`() = runTest {
        single(
            flow(""""field":"payload",${tpl(nested)}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage)
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("!time!random")
        }
    }

    @Test
    fun `should handle nested context tags - property set`() = runTest {
        single(
            flow(""""field":"payload",${tpl(nested)}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.flow.set("time", s("123"))
                it.context.flow.set("random", s("456"))
                it.context.flow.set("randomtime", s("789"))
            }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("time=123random=456randomtime=789")
        }
    }

    @Test
    fun `should modify payload from two persistable flow context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{flow[memory1].value}}/{{flow[memory2].value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.flow.set("value", s("foo"), "memory1")
                it.context.flow.set("value", s("bar"), "memory2")
            }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo/bar")
        }
    }

    @Test
    fun `should modify payload from global context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{global.value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            before = { it.context.global.set("value", s("foo")) }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should modify payload from persistable global context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{global[memory1].value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage),
            before = { it.context.global.set("value", s("foo"), "memory1") }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should modify payload from two persistable global context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{global[memory1].value}}/{{global[memory2].value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.global.set("value", s("foo"), "memory1")
                it.context.global.set("value", s("bar"), "memory2")
            }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo/bar")
        }
    }

    @Test
    fun `should modify payload from persistable flow & global context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{flow[memory1].value}}/{{global[memory1].value}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage),
            before = {
                it.context.flow.set("value", s("foo"), "memory1")
                it.context.global.set("value", s("bar"), "memory1")
            }
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo/bar")
        }
    }

    @Test
    fun `should handle missing node context`() = runTest {
        single(
            flow(""""field":"payload",${tpl("payload={{flow.value}},{{global.value}}")}""", z = null),
            """{"payload":"foo","topic":"bar"}"""
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=,")
        }
    }

    @Test
    fun `should handle escape characters in Mustache format and JSON output mode`() = runTest {
        val payload = "line\t1\nline\\2\r\nline\b3\u000c"
        single(
            flow(
                """"field":"payload","syntax":"mustache",${tpl("{\"data\":\"{{payload}}\"}")},"output":"json"""",
                z = null
            ),
            KgJson.stringify(KgObject().also { it["payload"] = s(payload) })
        ) { msg, _ -> (msg["payload"] as KgObject)["data"] shouldBe s(payload) }
    }

    @Test
    fun `should modify payload in plain text mode`() = runTest {
        single(
            flow(""""field":"payload","syntax":"plain",${tpl("payload={{payload}}")}""", z = null),
            """{"payload":"foo","topic":"bar"}"""
        ) { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload={{payload}}")
        }
    }

    @Test
    fun `should modify flow context`() = runTest {
        single(
            flow(""""field":"payload","fieldType":"flow",${tpl("payload={{payload}}")}"""),
            """{"payload":"foo","topic":"bar"}"""
        ) { msg, node ->
            // message is intact
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("foo")
            // result is in flow context
            node.context.flow.get("payload") shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should modify persistable flow context`() = runTest {
        single(
            flow(""""field":"#:(memory1)::payload","fieldType":"flow",${tpl("payload={{payload}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage)
        ) { msg, node ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("foo")
            node.context.flow.get("payload", "memory1") shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should modify global context`() = runTest {
        single(
            flow(""""field":"payload","fieldType":"global",${tpl("payload={{payload}}")}"""),
            """{"payload":"foo","topic":"bar"}"""
        ) { msg, node ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("foo")
            node.context.global.get("payload") shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should modify persistable global context`() = runTest {
        single(
            flow(""""field":"#:(memory1)::payload","fieldType":"global",${tpl("payload={{payload}}")}"""),
            """{"payload":"foo","topic":"bar"}""",
            helper = NodeTestHelper(this, settings = contextStorage)
        ) { msg, node ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("foo")
            node.context.global.get("payload", "memory1") shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should handle if the field isn't set`() = runTest {
        single(flow(tpl("payload={{payload}}"), z = null), """{"payload":"foo","topic":"bar"}""") { msg, _ ->
            msg["topic"] shouldBe s("bar")
            msg["payload"] shouldBe s("payload=foo")
        }
    }

    @Test
    fun `should handle deeper objects`() = runTest {
        single(
            flow(""""field":"topic.foo.bar",${tpl("payload={{payload.doh.rei.me}}")}""", z = null),
            """{"payload":{"doh":{"rei":{"me":"foo"}}}}"""
        ) { msg, _ -> KgJson.stringify(msg["topic"]) shouldBe """{"foo":{"bar":"payload=foo"}}""" }
    }

    @Test
    fun `should handle block contexts objects`() = runTest {
        single(flow(tpl("A{{#payload.A}}{{payload.A}}{{.}}{{/payload.A}}B"), z = null), """{"payload":{"A":"abc"}}""") {
                msg,
                _,
            ->
            msg["payload"] shouldBe s("AabcabcB")
        }
    }

    @Test
    fun `should raise error if passed bad template`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, flow(""""field":"payload",${tpl("payload={{payload")}""", z = null))
        helper.getNode("n1")!!.receive(msgOf("""{"payload":"foo"}"""))
        advanceUntilIdle()
        val logEvents = helper.logs.filter { it.type == "template" }
        logEvents.size shouldBe 1
        logEvents[0].msg.toString() shouldStartWith "Unclosed tag at "
        helper.helperNode("n2").messages.size shouldBe 0
        helper.unload()
    }

    // --- behaviour not covered by the spec (verified against Node-RED 5.0.8) ---

    private suspend fun TestScope.errorOf(props: String, input: String = """{"payload":"foo"}"""): String {
        val helper = NodeTestHelper(this)
        helper.load(types, flow(props))
        helper.getNode("n1")!!.receive(msgOf(input))
        advanceUntilIdle()
        helper.helperNode("n2").messages.size shouldBe 0
        return helper.calls("n1").errors.single().message.also { helper.unload() }
    }

    @Test
    fun `templates containing partials fail like Node-RED`() = runTest {
        errorOf(tpl("a{{>part}}b")) shouldBe "tokens.forEach is not a function"
        errorOf(tpl("{{#payload}}{{>part}}{{/payload}}")) shouldBe "tokens.forEach is not a function"
    }

    @Test
    fun `non-string templates fail like mustache js`() = runTest {
        errorOf(tpl(""), """{"template":[]}""") shouldBe "this.tail.search is not a function"
        errorOf(""""template":null""", """{"template":false}""") shouldBe
            "Invalid template! Template should be a \"string\" but \"boolean\" was given as the first argument for mustache#render(template, view, partials)"
        errorOf(""""x":1""") shouldBe
            "Invalid template! Template should be a \"string\" but \"undefined\" was given as the first argument for mustache#render(template, view, partials)"
        errorOf(tpl(""), """{"template":0}""") shouldBe
            "Invalid template! Template should be a \"string\" but \"number\" was given as the first argument for mustache#render(template, view, partials)"
    }

    @Test
    fun `invalid JSON output reports the JSON parse error`() = runTest {
        // D26: the parser's own text instead of V8's "Expected property name or '}' in JSON at position 1 ..."
        errorOf(""""syntax":"plain",${tpl("{not json")},"output":"json"""") shouldStartWith
            "Unexpected JSON token at offset 1"
        errorOf(""""syntax":"plain",${tpl("01")},"output":"json"""") shouldStartWith "Unexpected JSON token"
    }

    @Test
    fun `yaml output parses the supported subset and reports the rest as unsupported`() = runTest {
        single(
            flow(""""output":"yaml",${tpl("key: {{topic}}\nvalue: {{payload}}")}"""),
            """{"payload":"Hello, World!","topic":"t"}"""
        ) {
                msg,
                _,
            ->
            KgJson.stringify(msg["payload"]) shouldBe """{"key":"t","value":"Hello, World!"}"""
        }
        errorOf(""""output":"yaml",${tpl("a: [1, 2\nb: {{payload}}")}""") shouldBe "unsupported: yaml '[' indicators"
    }

    @Test
    fun `plain syntax with non-string template passes the value through`() = runTest {
        single(flow(""""syntax":"plain",${tpl("")}"""), """{"template":{"a":1}}""") { msg, _ ->
            KgJson.stringify(msg["payload"]) shouldBe
                """{"a":1}"""
        }
    }

    @Test
    fun `msg values shadow context and env names, unknown names render empty`() = runTest {
        single(
            flow(tpl("{{flow.x}}|{{env.E}}|{{nope}}|{{global.y}}")),
            """{"flow":{"x":"fromMsg"},"payload":1}""",
            helper = NodeTestHelper(this, env = mapOf("E" to "e")),
            before = { it.context.global.set("y", KgValue.of(2)) }
        ) { msg, _ -> msg["payload"] shouldBe s("fromMsg|e||2") }
    }

    @Test
    fun `unknown field types neither send nor complete`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, flow(""""fieldType":"env",${tpl("x")}"""))
        helper.getNode("n1")!!.receive(msgOf("{}"))
        advanceUntilIdle()
        helper.helperNode("n2").messages.size shouldBe 0
        helper.calls("n1").errors.size shouldBe 0
        helper.unload()
    }
}
