package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JsSemanticsTest {
    private val emptyObj get() = KgObject()

    @Test
    fun typeOf() {
        assertEquals("undefined", KgUndefined.jsTypeOf())
        assertEquals("object", KgNull.jsTypeOf())
        assertEquals("number", KgNumber(1.0).jsTypeOf())
        assertEquals("string", KgString("").jsTypeOf())
        assertEquals("boolean", KgBool(true).jsTypeOf())
        assertEquals("object", KgArray().jsTypeOf())
        assertEquals("object", KgBuffer(ByteArray(0)).jsTypeOf())
    }

    @Test
    fun truthiness() {
        listOf(KgUndefined, KgNull, KgBool(false), KgNumber(0.0), KgNumber(-0.0), KgNumber(Double.NaN), KgString(""))
            .forEach { assertFalse(it.isTruthy(), "$it") }
        listOf(KgBool(true), KgNumber(-1.0), KgString("0"), KgArray(), emptyObj, KgBuffer(ByteArray(0)))
            .forEach { assertTrue(it.isTruthy(), "$it") }
    }

    @Test
    fun toJsString() {
        assertEquals("undefined", KgUndefined.toJsString())
        assertEquals("null", KgNull.toJsString())
        assertEquals("1.5", KgNumber(1.5).toJsString())
        assertEquals("[object Object]", emptyObj.toJsString())
        assertEquals("1,,a", KgArray(mutableListOf(KgNumber(1.0), KgNull, KgString("a"))).toJsString())
        assertEquals("ab", KgBuffer("ab".encodeToByteArray()).toJsString())
    }

    @Test
    fun toJsNumber() {
        assertEquals(0.0, KgString("  ").toJsNumber())
        assertEquals(12.5, KgString(" 12.5 ").toJsNumber())
        assertEquals(255.0, KgString("0xff").toJsNumber())
        assertTrue(KgString("12px").toJsNumber().isNaN())
        assertTrue(KgUndefined.toJsNumber().isNaN())
        assertEquals(0.0, KgNull.toJsNumber())
        assertEquals(1.0, KgBool(true).toJsNumber())
        assertEquals(Double.NEGATIVE_INFINITY, KgString("-Infinity").toJsNumber())
        assertEquals(3.0, KgArray(mutableListOf(KgString("3"))).toJsNumber())
    }

    @Test
    fun looseEquality() {
        assertTrue(KgNumber(1.0).looseEquals(KgString("1")))
        assertTrue(KgNull.looseEquals(KgUndefined))
        assertFalse(KgNull.looseEquals(KgNumber(0.0)))
        assertTrue(KgBool(true).looseEquals(KgString("1")))
        assertFalse(KgNumber(Double.NaN).looseEquals(KgNumber(Double.NaN)))
        val o = emptyObj
        assertTrue(o.looseEquals(o))
        assertFalse(o.looseEquals(emptyObj))
        assertTrue(o.looseEquals(KgString("[object Object]")))
    }

    @Test
    fun strictEquality() {
        assertFalse(KgNumber(1.0).strictEquals(KgString("1")))
        assertTrue(KgNumber(0.0).strictEquals(KgNumber(-0.0)))
        assertTrue(KgString("a").strictEquals(KgString("a")))
        assertFalse(KgArray().strictEquals(KgArray()))
    }
}
