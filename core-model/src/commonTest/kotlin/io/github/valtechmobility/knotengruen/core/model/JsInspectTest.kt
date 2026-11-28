// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** Expected strings generated with Node.js `util.inspect(value)` (default depth 2) or `util.inspect(value, {depth: 10})`. */
class JsInspectTest {
    private fun inspect(json: String) = JsInspect.inspect(KgJson.parse(json), depth = 10)
    private fun inspectDefault(json: String) = JsInspect.inspect(KgJson.parse(json))

    @Test
    fun `groups long number arrays in aligned columns`() {
        inspect((1..30).joinToString(",", "[", "]")) shouldBe
            "[\n   1,  2,  3,  4,  5,  6,  7,  8,  9,\n  10, 11, 12, 13, 14, 15, 16, 17, 18,\n  19, 20, 21, 22, 23, 24, 25, 26, 27,\n  28, 29, 30\n]"
    }

    @Test
    fun `breaks deeply nested objects`() {
        inspect("""{"a":{"b":{"c":{"d":1}}}}""") shouldBe "{\n  a: { b: { c: { d: 1 } } }\n}"
        inspect("""{"a":"${"x".repeat(130)}"}""") shouldBe "{\n  a: '${"x".repeat(130)}'\n}"
        inspect("""["aaaa","bbbbbbb","c","dddddddddd","e","f","g","hh"]""") shouldBe
            "[ 'aaaa', 'bbbbbbb', 'c', 'dddddddddd', 'e', 'f', 'g', 'hh' ]"
    }

    @Test
    fun `quotes keys and strings, formats buffers and long arrays`() {
        val o = KgJson.parse("""{"key with space":1,"it's":"a\"b'c"}""") as KgObject
        o["n"] = KgNumber(-0.0)
        o["buf"] = KgBuffer(byteArrayOf(1, 2))
        o["list"] = KgArray(MutableList(120) { KgNumber(0.0) })
        val rows = List(8) { "    " + List(12) { "0" }.joinToString(", ") + "," }.joinToString("\n")
        JsInspect.inspect(o, 10) shouldBe
            "{\n  'key with space': 1,\n  \"it's\": `a\"b'c`,\n  n: -0,\n  buf: <Buffer 01 02>,\n" +
            "  list: [\n$rows\n    0, 0, 0, 0,\n    ... 20 more items\n  ]\n}"
    }

    @Test
    fun `splits long multi-line strings`() {
        val long = "line2 is a long line that goes on and on and on and on and on and on and on and on and on and on " +
            "and on and on"
        inspect("""{"s":"line1\n$long"}""") shouldBe "{\n  s: 'line1\\n' +\n    '$long'\n}"
    }

    @Test
    fun `formats special values`() {
        val o = KgObject()
        o["self"] = o
        o["u"] = KgUndefined
        JsInspect.inspect(o) shouldBe "<ref *1> { self: [Circular *1], u: undefined }"
        JsInspect.inspect(KgJson.parse("""{"a":{"b":{"c":{"d":{}}}}}""")) shouldBe "{ a: { b: { c: [Object] } } }"
        JsInspect.inspect(KgJson.parse("[[[[[]]]]]")) shouldBe "[ [ [ [Array] ] ] ]"
        JsInspect.inspect(KgDate(0.0)) shouldBe "1970-01-01T00:00:00.000Z"
        JsInspect.inspect(KgDate(Double.NaN)) shouldBe "Invalid Date"
        JsInspect.inspect(KgBuffer(ByteArray(0))) shouldBe "<Buffer >"
        JsInspect.inspect(KgBuffer(ByteArray(52))) shouldBe
            "<Buffer ${List(50) { "00" }.joinToString(" ")} ... 2 more bytes>"
        JsInspect.inspect(KgOpaque({ 1 })) shouldBe "[Function (anonymous)]"
        JsInspect.inspect(KgOpaque(StringBuilder("sb"))) shouldBe "sb"
        JsInspect.inspect(KgString("a\tb\u0001'\"`")) shouldBe "'a\\tb\\x01\\'\"`'"
        JsInspect.inspect(KgJson.parse("[]")) shouldBe "[]"
    }

    @Test
    fun `formats values like util inspect`() {
        inspectDefault("5") shouldBe "5"
        inspectDefault("true") shouldBe "true"
        inspectDefault("null") shouldBe "null"
        inspectDefault("[1,2,3]") shouldBe "[ 1, 2, 3 ]"
        inspectDefault("[1,2,3,4,5,6,7]") shouldBe "[\n  1, 2, 3, 4,\n  5, 6, 7\n]"
        inspectDefault("""{"a":1}""") shouldBe "{ a: 1 }"
        inspectDefault("""{"a":"x","b":[1,2]}""") shouldBe "{ a: 'x', b: [ 1, 2 ] }"
        inspectDefault("""{"a-b":1}""") shouldBe "{ 'a-b': 1 }"
        inspectDefault("""["it's"]""") shouldBe "[ \"it's\" ]"
        inspectDefault("[[1,[2,[3,[4]]]]]") shouldBe "[ [ 1, [ 2, [Array] ] ] ]"
        inspectDefault("""{"a":{"b":{"c":{"d":1}}}}""") shouldBe "{ a: { b: { c: [Object] } } }"
        inspectDefault("[]") shouldBe "[]"
        inspectDefault("{}") shouldBe "{}"
        inspectDefault("""["aaaaaaaaaaaaaaaaaaaa","bbbbbbbbbbbbbbbbbbbbbbbbbb","cccccccccccccccccccccccc"]""") shouldBe
            "[\n  'aaaaaaaaaaaaaaaaaaaa',\n  'bbbbbbbbbbbbbbbbbbbbbbbbbb',\n  'cccccccccccccccccccccccc'\n]"
        inspectDefault("""{"a":"012345678901234567890123456789"}""") shouldBe "{ a: '012345678901234567890123456789' }"
        JsInspect.inspect(KgArray((0 until 30).mapTo(mutableListOf()) { KgNumber(it.toDouble()) })) shouldBe
            "[\n   0,  1,  2,  3,  4,  5,  6,  7,  8,\n   9, 10, 11, 12, 13, 14, 15, 16, 17,\n  18, 19, 20, 21, 22, 23, 24, 25, 26,\n  27, 28, 29\n]"
        JsInspect.inspect(KgArray(mutableListOf(KgNumber(1.5), KgString("a"), KgNull, KgUndefined))) shouldBe
            "[ 1.5, 'a', null, undefined ]"
        JsInspect.inspect(KgObject().also { it["x"] = KgUndefined }) shouldBe "{ x: undefined }"
        JsInspect.inspect(KgBuffer(byteArrayOf(1, 2, 3))) shouldBe "<Buffer 01 02 03>"
        JsInspect.inspect(KgDate(0.0)) shouldBe "1970-01-01T00:00:00.000Z"
        JsInspect.inspect(KgNumber(-0.0)) shouldBe "-0"
    }

    @Test
    fun `groups long string arrays with padEnd and limits arrays to 100 items`() {
        inspectDefault("""["a","bb","c","dd","e","ff","g","hh"]""") shouldBe
            "[\n  'a',  'bb', 'c',\n  'dd', 'e',  'ff',\n  'g',  'hh'\n]"
        JsInspect.inspect(KgArray((0 until 102).mapTo(mutableListOf()) { KgNumber(0.0) })).let {
            it.endsWith("... 2 more items\n]") shouldBe true
        }
        JsInspect.inspect(KgBuffer(ByteArray(52))).endsWith(" ... 2 more bytes>") shouldBe true
        JsInspect.inspect(KgString("a'b\"c\n")) shouldBe "`a'b\"c\\n`"
    }

    @Test
    fun `pads number columns when only items beyond the shown 100 are not numbers`() {
        val items = MutableList<KgValue>(102) { KgNumber(if (it % 5 == 0) 333.0 else 1.0) }
        items += KgString("x")
        JsInspect.inspect(KgArray(items)).startsWith("[\n  333,   1,   1,   1,   1, 333,") shouldBe true
    }

    @Test
    fun `formats errors with their JS name and stack`() {
        JsInspect.inspect(KgOpaque(JsTypeError("t"))).lines().first() shouldBe "TypeError: t"
        JsInspect.inspect(KgOpaque(JsSyntaxError("s"))).lines().first() shouldBe "SyntaxError: s"
        JsInspect.inspect(KgOpaque(IllegalStateException())).lines().first() shouldBe "Error"
        jsErrorToString(KgJsonException("bad")) shouldBe "SyntaxError: bad" // like JSON.parse's SyntaxError
    }
}
