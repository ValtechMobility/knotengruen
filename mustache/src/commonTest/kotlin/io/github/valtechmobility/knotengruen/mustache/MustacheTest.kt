package io.github.valtechmobility.knotengruen.mustache

import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** Expected values were produced by mustache.js 4.2.0 under Node.js. */
class MustacheTest {
    private fun render(template: String, json: String) = Mustache.render(template, KgJson.parse(json))
    private fun render(template: String, vararg pairs: Pair<String, KgValue>) =
        Mustache.render(template, KgObject().also { o -> pairs.forEach { (k, v) -> o[k] = v } })

    // --- escaping ---------------------------------------------------------------------------

    @Test fun escapesWithTheMustacheJsEntityTable() {
        render("{{a}}", """{"a":"<>&\"'/`="}""") shouldBe "&lt;&gt;&amp;&quot;&#39;&#x2F;&#x60;&#x3D;"
    }

    @Test fun tripleMustacheAndAmpersandAreUnescaped() {
        render("{{{a}}}{{&a}}", """{"a":"<b>"}""") shouldBe "<b><b>"
        render("{{ a }}|{{{ a }}}|{{& a }}", """{"a":"<"}""") shouldBe "&lt;|<|<"
    }

    @Test fun escapeHtmlIsExposed() {
        Mustache.escapeHtml("a/b=c") shouldBe "a&#x2F;b&#x3D;c"
    }

    // --- value to string --------------------------------------------------------------------

    @Test fun nullAndUndefinedRenderEmptyOtherValuesUseJsString() {
        render(
            "{{a}}|{{b}}|{{c}}|{{d}}",
            "a" to KgNull,
            "b" to KgUndefined,
            "c" to KgNumber(0.0),
            "d" to KgJson.parse("false")
        ) shouldBe
            "||0|false"
        render("{{a}}", """{"a":[1,null,"x",[2,3]]}""") shouldBe "1,,x,2,3"
        render("{{a}}", """{"a":{"x":1}}""") shouldBe "[object Object]"
        render("{{n}}", """{"n":1e21}""") shouldBe "1e+21"
        render("{{n}}", "n" to KgNumber(-0.0)) shouldBe "0"
        render("{{a}}", """{"a":"${'\u00A0'}"}""") shouldBe "\u00A0"
        render("", "{}") shouldBe ""
    }

    // --- JS property lookup -----------------------------------------------------------------

    @Test fun lengthAndIndicesOnArraysAndStrings() {
        render("{{a.length}}|{{a.0}}|{{b.length}}|{{b.1}}", """{"a":"str","b":[7,8]}""") shouldBe "3|s|2|8"
        render("{{a.1}}", """{"a":"xy"}""") shouldBe "y"
        render("{{a.01}}|{{a.1}}", """{"a":[1,2]}""") shouldBe "|2"
    }

    @Test fun lengthAsSectionTemplateNodeIdiom() {
        val t = "{{#items.length}}n={{items.length}}{{/items.length}}{{^items.length}}none{{/items.length}}"
        render(t, """{"items":[1,2,3]}""") shouldBe "n=3"
        render(t, """{"items":[]}""") shouldBe "none"
        render(t, """{"items":"ab"}""") shouldBe "n=2"
        render(t, """{"items":""}""") shouldBe "none"
    }

    @Test fun nonDottedLengthOnlyResolvesOnObjectViews() {
        // primitives only expose own properties to dotted names
        render("{{#a}}{{length}}{{/a}}", """{"a":"str","length":"outer"}""") shouldBe "outer"
        render("{{#a}}{{length}}{{/a}}", """{"a":[[1,2],[3]]}""") shouldBe "21"
        render("{{#a}}{{0}}{{/a}}", """{"a":[[1,2],[3]]}""") shouldBe "13"
    }

    @Test fun buffers() {
        val b = KgBuffer("hé".encodeToByteArray())
        render("{{b}}|{{b.length}}|{{b.0}}", "b" to b) shouldBe "hé|3|104"
        render("{{#b}}{{length}}{{/b}}", "b" to KgBuffer("ab".encodeToByteArray())) shouldBe "2"
    }

    @Test fun primitivesHaveNoOtherProperties() {
        render("{{a.x}}|{{a.length}}", """{"a":5,"x":1}""") shouldBe "|"
        render("{{a.b.c}}", """{"a":{"b":null}}""") shouldBe ""
        render("{{#a}}{{a.b}}{{/a}}", """{"a":{"c":1}}""") shouldBe ""
    }

    @Test fun ownUndefinedPropertyStopsTheLookup() {
        val a = KgObject().also { it["b"] = KgUndefined }
        render("{{a.b}}", "a" to a, "b" to KgNumber(1.0)) shouldBe ""
    }

    @Test fun nameStartingWithDotIsNotDotted() {
        render("{{.x}}", """{".x":3,"x":4}""") shouldBe "3"
    }

    @Test fun lookupOnNullViewThrowsTypeError() {
        shouldThrow<JsTypeError> { render("{{#a}}{{x}}{{/a}}", """{"a":[null]}""") }.message shouldBe
            "Cannot read properties of null (reading 'x')"
        shouldThrow<JsTypeError> {
            render("{{#a}}{{x}}{{/a}}", "a" to KgArray(mutableListOf(KgUndefined)))
        }.message shouldBe
            "Cannot read properties of undefined (reading 'x')"
        render("{{#a}}{{x.y}}{{/a}}", """{"a":[null],"x":{"y":2}}""") shouldBe "2"
    }

    // --- sections ---------------------------------------------------------------------------

    @Test fun sectionTruthiness() {
        val t = "{{#a}}yes{{/a}}{{^a}}no{{/a}}"
        render(t, """{"a":""}""") shouldBe "no"
        render(t, """{"a":0}""") shouldBe "no"
        render(t, "a" to KgNumber(Double.NaN)) shouldBe "no"
        render(t, """{"a":[]}""") shouldBe "no"
        render(t, """{"a":{}}""") shouldBe "yes"
        render("{{#a}}[{{.}}]{{/a}}", """{"a":[]}""") shouldBe ""
        render("{{^a}}empty{{/a}}", """{"a":[]}""") shouldBe "empty"
    }

    @Test fun sectionsPushStringsAndNumbersButNotTrue() {
        render("{{#a}}{{.}}{{/a}}", """{"a":"str"}""") shouldBe "str"
        render("{{#a}}{{.}}{{/a}}", """{"a":5}""") shouldBe "5"
        render("{{#a}}{{x}}{{/a}}", """{"a":true,"x":"outer"}""") shouldBe "outer"
    }

    // --- whitespace / delimiters ------------------------------------------------------------

    @Test fun standaloneLinesUseJsWhitespace() {
        render(" {{! c }} \n x", "{}") shouldBe " x"
        render("\u00A0{{#a}}\u00A0\nx\n{{/a}}", """{"a":1}""") shouldBe "x\n"
    }

    @Test fun setDelimiters() {
        render("{{=<% %>=}}<% a %>", """{"a":1}""") shouldBe "1"
    }

    @Test fun partialsWithoutHookRenderNothing() {
        render("x {{>p}} y", "{}") shouldBe "x  y"
    }

    // --- parse errors -----------------------------------------------------------------------

    @Test fun parseErrorsHaveMustacheJsMessages() {
        fun err(t: String) = shouldThrow<MustacheException> { Mustache.parse(t) }.message
        err("{{payload") shouldBe "Unclosed tag at 9"
        err("{{#a}}x") shouldBe "Unclosed section \"a\" at 7"
        err("{{/a}}") shouldBe "Unopened section \"a\" at 0"
        err("{{#a}}{{/b}}") shouldBe "Unclosed section \"a\" at 6"
        err("{{=<%=}}") shouldBe "Invalid tags: <%"
        err("{{= a b c =}}{{x}}a x c") shouldBe "Unclosed tag at 23"
    }

    // --- parsed template API ----------------------------------------------------------------

    @Test fun tagNamesCollectsNestedNamesLikeExtractTokens() {
        val t = Mustache.parse("{{a}}{{#flow.x}}{{global.y}}{{^z}}{{{env.Z}}}{{/z}}{{/flow.x}}{{! note }}{{a}}")
        t.tagNames() shouldBe linkedSetOf("a", "flow.x", "global.y", "z", "env.Z", "note")
    }

    @Test fun partialTokensCarryIndentation() {
        val tokens = Mustache.parse("a {{>p}}").tokens
        tokens.map { it.kind } shouldBe listOf(MustacheToken.Kind.TEXT, MustacheToken.Kind.PARTIAL)
        val p = tokens[1]
        p.value shouldBe "p"
        p.start shouldBe 2
        p.end shouldBe 8
        p.indentation shouldBe "  "
        p.lineHasNonSpace shouldBe true
    }

    @Test fun parsedTemplateCanBeRenderedRepeatedly() {
        val t = Mustache.parse("{{a}}")
        t.render(KgJson.parse("""{"a":1}""")) shouldBe "1"
        t.render(KgJson.parse("""{"a":2}""")) shouldBe "2"
    }
}
