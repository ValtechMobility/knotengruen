package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KgJsonTest {
    @Test
    fun roundTripPreservesStructureAndOrder() {
        val text = """{"b":1,"a":[true,null,"x",1.5,{"c":-2}],"s":"q\"\\\n"}"""
        assertEquals(text, KgJson.stringify(KgJson.parse(text)))
    }

    @Test
    fun integerLikeKeysComeFirstInAscendingOrderLikeJs() {
        assertEquals("""{"1":"b","10":"c","z":"a"}""", KgJson.stringify(KgJson.parse("""{"z":"a","10":"c","1":"b"}""")))
    }

    @Test
    fun parseRejectsWhatJsonParseRejects() {
        // inputs of conformance case function/template/json-output: all throw a SyntaxError in Node.js
        listOf(
            "{not json", "{\"a\":1,}", "[1,2", "[1,2,]", "{\"a\" 1}", "\"abc", "-", "1.", "01", "tru", "x",
            "{\"a\":1} x", "undefined", "", "[+1]", "[.5]", "\"a\tb\"", "\"\\x\"", "\"\\u12\""
        )
            .forEach { assertFailsWith<KgJsonException>(it) { KgJson.parse(it) } }
        assertEquals(
            listOf(-0.0, 2500.0, 0.1),
            (KgJson.parse(" [-0, 2.5e3, 1E-1] ") as KgArray).items.map {
                (it as KgNumber).value
            }
        )
    }

    @Test
    fun numbersAreDoubles() {
        val v = KgJson.parse("[1, 1.0, 1e3, -0.5]") as KgArray
        assertEquals(listOf(1.0, 1.0, 1000.0, -0.5), v.items.map { (it as KgNumber).value })
        assertEquals("[1,1,1000,-0.5]", KgJson.stringify(v))
    }

    @Test
    fun undefinedAndNonFiniteFollowJsonStringify() {
        val obj = KgObject().apply {
            this["u"] = KgUndefined
            this["n"] = KgNumber(Double.NaN)
            this["i"] = KgNumber(Double.POSITIVE_INFINITY)
        }
        assertEquals("""{"n":null,"i":null}""", KgJson.stringify(obj))
        assertEquals("[null]", KgJson.stringify(KgArray(mutableListOf(KgUndefined))))
        assertEquals(null, KgJson.stringifyOrNull(KgUndefined))
    }

    @Test
    fun bufferAndDateSerialiseLikeNode() {
        assertEquals("""{"type":"Buffer","data":[1,255]}""", KgJson.stringify(KgBuffer(byteArrayOf(1, -1))))
        assertEquals("\"1970-01-01T00:00:01.500Z\"", KgJson.stringify(KgDate(1500.0)))
    }

    @Test
    fun escapesControlCharsAndLoneSurrogates() {
        // Lone surrogate built at runtime: Kotlin/JS replaces it with '?' inside string literals.
        assertEquals(
            "\"\\u0001\\b\\t\\u001f\\ud800€\"",
            KgJson.stringify(KgString("\u0001\b\t\u001f" + Char(0xD800) + "€"))
        )
    }

    @Test
    fun indentation() {
        val v = KgJson.parse("""{"a":[1,{}],"b":[]}""")
        assertEquals("{\n  \"a\": [\n    1,\n    {}\n  ],\n  \"b\": []\n}", KgJson.stringify(v, indent = 2))
    }

    @Test
    fun invalidJsonThrows() {
        assertFailsWith<KgJsonException> { KgJson.parse("{a:1}") }
        assertFailsWith<KgJsonException> { KgJson.parse("") }
    }

    @Test
    fun parsesPrimitivesAtTopLevel() {
        assertIs<KgNull>(KgJson.parse("null"))
        assertEquals(KgString("x"), KgJson.parse("\"x\""))
        assertEquals(KgBool(false), KgJson.parse("false"))
        assertTrue((KgJson.parse("  7 ") as KgNumber).value == 7.0)
    }
}
