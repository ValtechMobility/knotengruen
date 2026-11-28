// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Port of util_spec.js generateId, compareObjects, ensureString, ensureBuffer, cloneMessage, normaliseNodeTypeName. */
class UtilTest {
    private fun s(v: String) = KgString(v)
    private fun n(v: Int) = KgNumber(v.toDouble())
    private fun buf(v: String) = KgBuffer(v.encodeToByteArray())
    private fun cmp(a: KgValue, b: KgValue) = KgUtil.compareObjects(a, b)

    // ---- generateId ----

    @Test
    fun `generates an id`() {
        val id = KgUtil.generateId()
        val id2 = KgUtil.generateId()
        assertNotEquals(id, id2)
        assertTrue(Regex("[0-9a-f]{16}").matches(id), id)
    }

    // ---- compareObjects ----

    @Test
    fun numbers() {
        assertTrue(cmp(n(0), n(0)))
        assertFalse(cmp(n(0), n(1)))
        assertFalse(cmp(n(1000), n(1001)))
        assertTrue(cmp(n(1000), n(1000)))
        assertFalse(cmp(n(0), s("0")))
        assertFalse(cmp(n(1), s("1")))
        assertFalse(cmp(n(0), KgNull))
        assertFalse(cmp(n(0), KgUndefined))
    }

    @Test
    fun strings() {
        assertTrue(cmp(s(""), s("")))
        assertTrue(cmp(s("a"), s("a")))
        assertFalse(cmp(s(""), KgNull))
        assertFalse(cmp(s(""), KgUndefined))
    }

    @Test
    fun arrays() {
        assertTrue(cmp(kg("""["a"]"""), kg("""["a"]""")))
        assertFalse(cmp(kg("""["a"]"""), kg("""["a","b"]""")))
        assertFalse(cmp(kg("""["a","b"]"""), kg("""["b"]""")))
        assertFalse(cmp(kg("""["a"]"""), s("a")))
        assertTrue(cmp(kg("""[[1],["a"]]"""), kg("""[[1],["a"]]""")))
        assertFalse(cmp(kg("""[[1],["a"]]"""), kg("""[["a"],[1]]""")))
    }

    @Test
    fun objects() {
        assertFalse(cmp(kg("""{"a":1}"""), kg("""{"a":1,"b":1}""")))
        assertTrue(cmp(kg("""{"a":1,"b":1}"""), kg("""{"a":1,"b":1}""")))
        assertTrue(cmp(kg("""{"b":1,"a":1}"""), kg("""{"a":1,"b":1}""")))
    }

    @Test
    fun `Buffer`() {
        assertTrue(cmp(buf("hello"), buf("hello")))
        assertFalse(cmp(buf("hello"), buf("hello ")))
        assertFalse(cmp(buf("hello"), s("hello")))
    }

    @Test
    fun compareObjectsQuirks() {
        // Golden values from Node-RED 5.0.8: no NaN special case, Dates have no own keys.
        assertFalse(cmp(KgNumber(Double.NaN), KgNumber(Double.NaN)))
        assertTrue(cmp(KgDate(1.0), KgDate(2.0)))
        assertTrue(cmp(KgNull, KgNull))
        assertFalse(cmp(KgNull, KgUndefined))
        assertTrue(
            cmp(
                kg("""{"a":1}""").also { (it as KgObject)["a"] = KgUndefined },
                KgObject().also {
                    it["b"] =
                        KgUndefined
                }
            )
        )
        assertFalse(cmp(kg("""{"a":1}"""), kg("""[1]""")))
        assertFalse(cmp(buf("a"), kg("""[97]""")))
        assertFalse(cmp(KgBool(true), KgBool(false)))
        assertTrue(cmp(KgBool(true), KgBool(true)))
        assertFalse(cmp(kg("""{"a":{"b":1}}"""), kg("""{"a":{"b":2}}""")))
        val opaque = Any()
        assertTrue(cmp(KgOpaque(opaque), KgOpaque(opaque)))
    }

    // ---- ensureString ----

    @Test
    fun `strings are preserved`() {
        assertEquals("string", KgUtil.ensureString(s("string")))
    }

    @Test
    fun `Buffer is converted`() {
        assertEquals("foo", KgUtil.ensureString(buf("foo")))
    }

    @Test
    fun `Object is converted to JSON`() {
        assertEql(kg("""{"foo":"bar"}"""), KgJson.parse(KgUtil.ensureString(kg("""{"foo":"bar"}"""))))
    }

    @Test
    fun `stringifies other things`() {
        assertEquals("123", KgUtil.ensureString(n(123)))
        assertEquals("null", KgUtil.ensureString(KgNull))
        assertEquals("undefined", KgUtil.ensureString(KgUndefined))
        assertEquals("true", KgUtil.ensureString(KgBool(true)))
    }

    // ---- ensureBuffer ----

    @Test
    fun `Buffers are preserved`() {
        val b = buf("")
        assertSame(b, KgUtil.ensureBuffer(b))
    }

    @Test
    fun `string is converted`() {
        assertEquals("foo".encodeToByteArray().toList(), KgUtil.ensureBuffer(s("foo")).bytes.toList())
        assertEquals(listOf(0xE2, 0x82, 0xAC), KgUtil.ensureBuffer(s("€")).bytes.map { it.toInt() and 0xff })
    }

    @Test
    fun `Object is converted to JSON dup2`() {
        val o = kg("""{"foo":"bar"}""")
        assertEql(o, KgJson.parse(KgUtil.ensureBuffer(o).bytes.decodeToString()))
    }

    @Test
    fun `stringifies other things dup2`() {
        assertEquals("123".encodeToByteArray().toList(), KgUtil.ensureBuffer(n(123)).bytes.toList())
        assertEquals("null".encodeToByteArray().toList(), KgUtil.ensureBuffer(KgNull).bytes.toList())
    }

    @Test
    fun ensureBufferEncodesLoneSurrogatesLikeNode() {
        val lone = KgString("a" + Char(0xD800) + "b")
        assertEquals(listOf(0x61, 0xEF, 0xBF, 0xBD, 0x62), KgUtil.ensureBuffer(lone).bytes.map { it.toInt() and 0xff })
        val pair = KgString("😀")
        assertEquals(listOf(0xF0, 0x9F, 0x98, 0x80), KgUtil.ensureBuffer(pair).bytes.map { it.toInt() and 0xff })
    }

    // ---- cloneMessage ----

    @Test
    fun `clones a simple message`() {
        val msg = kgObj("""{"string":"hi","array":[1,2,3],"object":{"a":1,"subobject":{"b":2}}}""")
        val cloned = KgUtil.cloneMessage(msg) as KgObject
        assertEql(msg, cloned)
        assertNotSame(msg, cloned)
        assertNotSame(msg["array"], cloned["array"])
        assertNotSame(msg["object"], cloned["object"])
        assertNotSame((msg["object"] as KgObject)["subobject"], (cloned["object"] as KgObject)["subobject"])
        assertFalse(cloned.containsKey("req"))
        assertFalse(cloned.containsKey("res"))
    }

    @Test
    fun `does not clone http req_res properties`() {
        val msg = kgObj("""{"req":{"a":1},"res":{"b":2}}""")
        val cloned = KgUtil.cloneMessage(msg) as KgObject
        assertEql(msg, cloned)
        assertNotSame(msg, cloned)
        assertSame(msg["req"], cloned["req"])
        assertSame(msg["res"], cloned["res"])
    }

    @Test
    fun `handles undefined values without throwing an error`() {
        assertEquals(KgUndefined, KgUtil.cloneMessage(KgUndefined))
        assertEquals(KgNull, KgUtil.cloneMessage(KgNull))
    }

    @Test
    fun cloneMessageQuirks() {
        // Golden: a falsy req is dropped from both messages, req/res move to the end of the key order.
        val msg = kgObj("""{"req":null,"res":{"x":1},"b":1}""")
        val cloned = KgUtil.cloneMessage(msg) as KgObject
        assertEquals(listOf("b", "res"), msg.keys())
        assertEquals(listOf("b", "res"), cloned.keys())
        val arr = kg("""[1,[2]]""")
        val arrClone = KgUtil.cloneMessage(arr)
        assertEql(arr, arrClone)
        assertNotSame((arr as KgArray)[1], (arrClone as KgArray)[1])
        assertEql(s("x"), KgUtil.cloneMessage(s("x")))
    }

    // ---- normaliseNodeTypeName ----

    private fun normalise(input: String, expected: String) = assertEquals(expected, KgUtil.normaliseNodeTypeName(input))

    @Test fun `pass blank`() = normalise("", "")

    @Test fun `pass ab1`() = normalise("ab1", "ab1")

    @Test fun `pass AB1`() = normalise("AB1", "aB1")

    @Test fun `pass a b 1`() = normalise("a b 1", "aB1")

    @Test fun `pass a-b-1`() = normalise("a-b-1", "aB1")

    @Test fun `pass  ab1 `() = normalise(" ab1 ", "ab1")

    @Test fun `pass _a_b_1_`() = normalise("_a_b_1_", "aB1")

    @Test fun `pass http request`() = normalise("http request", "httpRequest")

    @Test fun `pass HttpRequest`() = normalise("HttpRequest", "httpRequest")

    // ---- parseContextStore (no spec cases; golden values from Node-RED 5.0.8) ----

    @Test
    fun parseContextStore() {
        assertEquals(ContextStoreKey("file", "foo.bar"), KgUtil.parseContextStore("#:(file)::foo.bar"))
        assertEquals(ContextStoreKey(null, "foo"), KgUtil.parseContextStore("foo"))
        assertEquals(ContextStoreKey(null, "#:(fi le)::foo"), KgUtil.parseContextStore("#:(fi le)::foo"))
        assertEquals(ContextStoreKey("a", "b)::c"), KgUtil.parseContextStore("#:(a)::b)::c"))
        assertEquals(ContextStoreKey(null, "#:()::c"), KgUtil.parseContextStore("#:()::c"))
        assertEquals(ContextStoreKey(null, "#:(a)::b\nc"), KgUtil.parseContextStore("#:(a)::b\nc"))
        assertEquals(ContextStoreKey(null, "#:(a)::b)::c\n"), KgUtil.parseContextStore("#:(a)::b)::c\n"))
        assertEquals(ContextStoreKey(null, "#:(a\u00a0b)::c"), KgUtil.parseContextStore("#:(a\u00a0b)::c"))
    }
}
