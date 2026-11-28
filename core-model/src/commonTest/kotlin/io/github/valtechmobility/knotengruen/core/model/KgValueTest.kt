package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KgValueTest {
    @Test
    fun deepCloneCopiesContainersAndKeepsOpaqueReferences() {
        val host = Any()
        val inner = KgArray(mutableListOf(KgNumber(1.0)))
        val src = KgObject().apply {
            this["a"] = inner
            this["buf"] = KgBuffer(byteArrayOf(1))
            this["req"] = KgOpaque(host)
        }
        val copy = src.deepClone() as KgObject
        assertNotSame(src, copy)
        assertNotSame(inner, copy["a"])
        assertTrue(src.deepEquals(copy))
        (copy["a"] as KgArray).items.add(KgNull)
        assertEquals(1, inner.items.size)
        assertNotSame((src["buf"] as KgBuffer).bytes, (copy["buf"] as KgBuffer).bytes)
        assertSame(host, (copy["req"] as KgOpaque).value)
    }

    @Test
    fun deepEqualsComparesStructure() {
        assertTrue(KgJson.parse("""{"a":[1,"x",null]}""").deepEquals(KgJson.parse("""{"a":[1,"x",null]}""")))
        assertFalse(KgJson.parse("""{"a":1}""").deepEquals(KgJson.parse("""{"a":1,"b":2}""")))
        assertTrue(KgBuffer(byteArrayOf(1, 2)).deepEquals(KgBuffer(byteArrayOf(1, 2))))
        assertTrue(KgNumber(Double.NaN).deepEquals(KgNumber(Double.NaN)))
    }

    @Test
    fun objectGetMissingKeyIsUndefinedAndKeysFollowJsOrder() {
        val o = KgObject()
        assertSame(KgUndefined, o["missing"])
        o["b"] = KgNumber(1.0)
        o["2"] = KgNumber(2.0)
        o["a"] = KgNumber(3.0)
        o["1"] = KgNumber(4.0)
        assertEquals(listOf("1", "2", "b", "a"), o.keys())
        o.remove("2")
        assertEquals(listOf("1", "b", "a"), o.keys())
    }

    @Test
    fun conversionsFromKotlin() {
        assertTrue(
            KgValue.of(mapOf("a" to listOf(1, "x", null, true))).deepEquals(KgJson.parse("""{"a":[1,"x",null,true]}"""))
        )
        assertSame(KgUndefined, KgValue.of(KgUndefined))
    }
}
