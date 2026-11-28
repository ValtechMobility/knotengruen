// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.typed

import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.JsRegExp
import io.github.valtechmobility.knotengruen.core.model.JsSyntaxError
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.NodeContext
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.runtime.EnvSource
import io.github.valtechmobility.knotengruen.core.runtime.json
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A context scope answering only [key] (like the fake `node.context()` objects of util_spec.js). */
private class FakeScope(private val key: String, private val store: String? = null) : ContextScope {
    override suspend fun get(key: String, store: String?): KgValue =
        if (key == this.key && store == this.store) KgString("123") else KgNull
    override suspend fun set(key: String, value: KgValue, store: String?) = error("unused")
    override suspend fun keys(store: String?): List<String> = error("unused")
}

private class FakeNode(flow: ContextScope, global: ContextScope, private val env: Map<String, KgValue> = emptyMap()) :
    PropertyScope {
    override val context: NodeContext = object : NodeContext, ContextScope by FakeScope("-") {
        override val flow = flow
        override val global = global
    }
    override fun getSetting(name: String): KgValue = env[name] ?: KgUndefined
}

/** Port of the `evaluateNodeProperty` cases of test/unit/@node-red/util/lib/util_spec.js (`node` = null unless noted). */
class TypedInputEvaluatorTest {
    private val now = 1_700_000_000_123.0
    private val util = TypedInputEvaluator(
        KnotengruenClock { now.toLong() },
        KnotengruenTimeZone.of("+01:00"),
        EnvSource.of(mapOf("NR_TEST_A" to "foo", "NR_TEST_B" to "\${NR_TEST_A}"))
    )

    private suspend fun evaluate(value: KgValue, type: String, node: PropertyScope? = null, msg: KgObject? = null) =
        util.evaluate(value, type, node, msg)

    private suspend fun evaluate(value: String, type: String, node: PropertyScope? = null, msg: KgObject? = null) =
        evaluate(KgString(value), type, node, msg)

    @Test
    fun `returns string`() = runTest {
        evaluate("hello", "str") shouldBe KgString("hello")
    }

    @Test
    fun `returns number`() = runTest {
        evaluate("0123", "num") shouldBe KgNumber(123.0)
    }

    @Test
    fun `returns evaluated json`() = runTest {
        assertTrue(evaluate("""{"a":123}""", "json").deepEquals(json("""{"a":123}""")))
    }

    @Test
    fun `returns regex`() = runTest {
        val result = evaluate("^abc$", "re") as KgOpaque
        result.value.toString() shouldBe "/^abc$/"
        (result.value as JsRegExp).test("abc") shouldBe true
    }

    @Test
    fun `regex uses JS syntax and throws a SyntaxError for invalid patterns`() = runTest {
        // JS-only syntax (Annex B identity escape, lone `]`) is accepted like `new RegExp(value)`
        ((evaluate("a]\\-", "re") as KgOpaque).value as JsRegExp).test("a]-") shouldBe true
        assertFailsWith<JsSyntaxError> { evaluate("(", "re") }
    }

    @Test
    fun `returns boolean`() = runTest {
        evaluate("true", "bool") shouldBe KgBool(true)
        evaluate("TrUe", "bool") shouldBe KgBool(true)
        evaluate("false", "bool") shouldBe KgBool(false)
        evaluate("", "bool") shouldBe KgBool(false)
    }

    @Test
    fun `returns date - default format`() = runTest {
        evaluate("", "date") shouldBe KgNumber(now)
    }

    @Test
    fun `returns date - iso format`() = runTest {
        (evaluate("iso", "date") as KgString).value shouldMatch Regex("""^\d\d\d\d-\d\d-\d\dT\d\d:\d\d:\d\d\.\d+Z$""")
        evaluate("iso", "date") shouldBe KgString("2023-11-14T22:13:20.123Z")
    }

    @Test
    fun `returns bin`() = runTest {
        val result = evaluate("[1, 2]", "bin") as KgBuffer
        result.bytes[0] shouldBe 1.toByte()
        result.bytes[1] shouldBe 2.toByte()
    }

    @Test
    fun `throws an error if buffer data is not array or string`() = runTest {
        assertFailsWith<CodedException> { evaluate("12", "bin") }.code shouldBe "INVALID_BUFFER_DATA"
    }

    @Test
    fun `returns msg property`() = runTest {
        evaluate("foo.bar", "msg", msg = objOf("""{"foo":{"bar":"123"}}""")) shouldBe KgString("123")
    }

    @Test
    fun `throws an error if callback is not defined`() = runTest {
        assertFailsWith<InvalidExpressionException> { evaluate(" ", "msg", msg = objOf("""{"foo":{"bar":"123"}}""")) }
    }

    @Test
    fun `returns flow property`() = runTest {
        evaluate("foo.bar", "flow", FakeNode(FakeScope("foo.bar"), FakeScope("-")), KgObject()) shouldBe KgString("123")
    }

    @Test
    fun `returns global property`() = runTest {
        evaluate("foo.bar", "global", FakeNode(FakeScope("-"), FakeScope("foo.bar")), KgObject()) shouldBe
            KgString("123")
    }

    @Test
    fun `returns jsonata result`() = runTest {
        // JSONata is deferred (docs/project/DECISIONS.md): the type fails with a clear unsupported error
        assertFailsWith<UnsupportedFeatureException> { evaluate("\$abs(-1)", "jsonata", null, KgObject()) }
            .message shouldBe "unsupported: jsonata"
    }

    @Test
    fun `returns null`() = runTest {
        evaluate(KgNull, "null") shouldBe KgNull
    }

    @Test
    fun `environment variable - returns an environment variable - NR_TEST_A`() = runTest {
        evaluate("NR_TEST_A", "env") shouldBe KgString("foo")
    }

    @Test
    fun `environment variable - returns an environment variable - {NR_TEST_A}`() = runTest {
        evaluate("\${NR_TEST_A}", "env") shouldBe KgString("foo")
    }

    @Test
    fun `environment variable - returns an environment variable - {NR_TEST_A without brace`() = runTest {
        evaluate("\${NR_TEST_A", "env") shouldBe KgString("")
    }

    @Test
    fun `environment variable - returns an environment variable - foo{NR_TEST_A}bar`() = runTest {
        evaluate("123\${NR_TEST_A}456", "env") shouldBe KgString("123foo456")
    }

    @Test
    fun `environment variable - returns an environment variable - foo{NR_TEST_B}bar`() = runTest {
        evaluate("123\${NR_TEST_B}456", "env") shouldBe KgString("123\${NR_TEST_A}456")
    }

    // ---- additional cases (verified against Node-RED 5.0.8 util.js) ------------------------------------------------

    @Test
    fun `date object and moment formats use the clock and local offset`() = runTest {
        evaluate("object", "date") shouldBe KgDate(now)
        evaluate("YYYY-MM-DD HH:mm:ss.SSS Z", "date") shouldBe KgString("2023-11-14 23:13:20.123 +01:00")
    }

    @Test
    fun `bin converts strings and array elements like Buffer from`() = runTest {
        (evaluate("\"hé\"", "bin") as KgBuffer).bytes.toList() shouldBe listOf(0x68, 0xC3, 0xA9).map { it.toByte() }
        (evaluate("""[256, -1, "3", "x", 1.9, null]""", "bin") as KgBuffer).bytes.toList() shouldBe
            listOf(0, 255, 3, 0, 1, 0).map { it.toByte() }
    }

    @Test
    fun `other types, msg without message and context without node`() = runTest {
        evaluate("x", "cred") shouldBe KgString("x")
        evaluate("x", "node") shouldBe KgString("x")
        evaluate("payload", "msg") shouldBe KgString("payload")
        evaluate("k", "flow") shouldBe KgString("k")
        evaluate(KgNumber(1.0), "str") shouldBe KgString("1")
        evaluate("", "re").let { (it as KgOpaque).value.toString() } shouldBe "/(?:)/"
        assertFailsWith<JsSyntaxError> { evaluate("(", "re") }
    }

    @Test
    fun `flow and global keys with store and msg references`() = runTest {
        val node = FakeNode(FakeScope("a[\"b\"]", "file"), FakeScope("x"))
        evaluate("#:(file)::a[msg.k]", "flow", node, objOf("""{"k":"b"}""")) shouldBe KgString("123")
        evaluate("a", "flow", node, null) shouldBe KgNull
    }

    @Test
    fun `env reads the node scope, and context types fail without a context`() = runTest {
        val node = object : PropertyScope {
            override fun getSetting(name: String): KgValue = if (name == "A") KgNumber(1.0) else KgUndefined
            override val context: NodeContext? = null
        }
        evaluate("A", "env", node) shouldBe KgNumber(1.0)
        evaluate("NR_TEST_A", "env", node) shouldBe KgString("")
        assertFailsWith<JsTypeError> { evaluate("A", "flow", node) }.message shouldBe "node.context is not a function"
        assertFailsWith<JsTypeError> { util.evaluateSync(KgString("A"), "global", node, null) }
        val withContext = FakeNode(FakeScope("x"), FakeScope("x"))
        assertFailsWith<IllegalStateException> { util.evaluateSync(KgString("A"), "global", withContext, null) }
    }

    @Test
    fun `system clock and time zone are the defaults`() = runTest {
        val t = (TypedInputEvaluator().evaluate(KgString(""), "date", null, null) as KgNumber).value
        assertTrue(t > now)
    }
}
