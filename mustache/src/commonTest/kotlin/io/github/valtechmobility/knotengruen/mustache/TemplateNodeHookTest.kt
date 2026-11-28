// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.mustache

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/**
 * Port of `NodeContext` from Node-RED 5.0.8 `80-template.js`, as the template node is expected
 * to implement it on top of [MustacheContext]: msg first, then pre-resolved `env.X` / `flow.x` / `global.x`
 * tokens (resolved before rendering from [MustacheTemplate.tagNames]), otherwise "".
 */
private class TemplateHookContext(
    msg: KgValue,
    private val hasNodeContext: Boolean,
    parent: ViewContext?,
    private val escapeStrings: Boolean,
    private val resolved: Map<String, KgValue>,
) : MustacheContext {
    private val msgContext = ViewContext(msg, parent)

    override fun lookup(name: String): KgValue {
        val value = msgContext.lookup(name)
        if (value != KgUndefined) {
            if (escapeStrings && value is KgString) {
                return KgString(
                    value.value.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")
                        .replace("\r", "\\r").replace("\u000c", "\\f").replace("\b", "\\b")
                )
            }
            return value
        }
        if (Regex("^env\\.(.+)").containsMatchIn(name)) return resolved[name] ?: KgUndefined
        if (Regex("^(flow|global)(\\[(\\w+)\\])?\\.(.+)").containsMatchIn(name) && hasNodeContext) {
            return resolved[name] ?: KgUndefined
        }
        return KgString("")
    }

    // like 80-template.js, pushed contexts never escape strings
    override fun push(view: KgValue): MustacheContext =
        TemplateHookContext(view, hasNodeContext, msgContext, false, resolved)
}

/** Mustache behaviour exercised by test/nodes/core/function/80-template_spec.js, as pure render tests. */
class TemplateNodeHookTest {
    private fun render(
        template: String,
        msg: String = """{"payload":"foo","topic":"bar"}""",
        resolved: Map<String, String?> = emptyMap(),
        json: Boolean = false,
        hasNodeContext: Boolean = true,
    ): String {
        val parsed = Mustache.parse(template)
        val tokens = resolved.mapValues { (_, v) -> v?.let { KgString(it) } ?: KgUndefined }
        parsed.tagNames().filter { it.startsWith("flow") || it.startsWith("global") || it.startsWith("env.") }
            .forEach { check(!hasNodeContext || it in tokens) { "unresolved $it" } }
        return parsed.render(TemplateHookContext(KgJson.parse(msg), hasNodeContext, null, json, tokens))
    }

    @Test fun `should modify payload using node-configured template`() {
        render("payload={{payload}}") shouldBe "payload=foo"
    }

    @Test fun `should be able to overwrite msg template using the template from msg template`() {
        render("topic={{topic}}") shouldBe "topic=bar"
    }

    @Test fun `should modify payload from env variable`() {
        render("payload={{env.TEST}}", resolved = mapOf("env.TEST" to "xyzzy")) shouldBe "payload=xyzzy"
    }

    @Test fun `should modify payload from flow context`() {
        render("payload={{flow.value}}", resolved = mapOf("flow.value" to "foo")) shouldBe "payload=foo"
    }

    @Test fun `should modify payload from two persistable flow and global context`() {
        render(
            "payload={{flow[memory1].value}}/{{global[memory2].value}}",
            resolved = mapOf("flow[memory1].value" to "foo", "global[memory2].value" to "bar")
        ) shouldBe "payload=foo/bar"
    }

    private val nested = "{{#flow.time}}time={{flow.time}}{{/flow.time}}{{^flow.time}}!time{{/flow.time}}" +
        "{{#flow.random}}random={{flow.random}}randomtime={{flow.randomtime}}{{/flow.random}}" +
        "{{^flow.random}}!random{{/flow.random}}"

    @Test fun `should handle nested context tags - property not set`() {
        render(nested, resolved = mapOf("flow.time" to null, "flow.random" to null, "flow.randomtime" to null)) shouldBe
            "!time!random"
    }

    @Test fun `should handle nested context tags - property set`() {
        render(
            nested,
            resolved = mapOf("flow.time" to "123", "flow.random" to "456", "flow.randomtime" to "789")
        ) shouldBe
            "time=123random=456randomtime=789"
    }

    @Test fun `should handle missing node context`() {
        render("payload={{flow.value}},{{global.value}}", hasNodeContext = false) shouldBe "payload=,"
    }

    @Test fun `should handle escape characters in Mustache format and JSON output mode`() {
        val payload = "line\t1\nline\\2\r\nline\b3\u000c"
        val msg = KgObject().also { it["payload"] = KgString(payload) }
        val out = Mustache.render(
            "{\"data\":\"{{payload}}\"}",
            TemplateHookContext(msg, true, null, true, emptyMap())
        )
        (KgJson.parse(out) as KgObject)["data"] shouldBe KgString(payload)
    }

    @Test fun `should handle deeper objects`() {
        render("payload={{payload.doh.rei.me}}", msg = """{"payload":{"doh":{"rei":{"me":"foo"}}}}""") shouldBe
            "payload=foo"
    }

    @Test fun `should handle block contexts objects`() {
        render("A{{#payload.A}}{{payload.A}}{{.}}{{/payload.A}}B", msg = """{"payload":{"A":"abc"}}""") shouldBe
            "AabcabcB"
    }

    @Test fun `should raise error if passed bad template`() {
        shouldThrow<MustacheException> { render("payload={{payload") }.message!! shouldStartWith "Unclosed tag at "
    }

    @Test fun unknownNamesRenderEmpty() {
        render("[{{nope}}][{{#nope}}x{{/nope}}]") shouldBe "[][]"
    }
}
