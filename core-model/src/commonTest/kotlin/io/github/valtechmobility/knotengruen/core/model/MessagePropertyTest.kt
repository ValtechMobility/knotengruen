// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Port of util_spec.js `getObjectProperty`, `getMessageProperty`, `setObjectProperty` and `setMessageProperty`.
 * Test names keep the original `it(...)` text (`.` mapped to `_`); duplicate names get a ` dupN` suffix.
 */
class MessagePropertyTest {
    private fun obj(m: KgValue) = m as KgObject

    // ---- getObjectProperty ----

    @Test
    fun `getObjectProperty gets a property beginning with "msg_"`() {
        val o = kg("""{"msg":{"a":"foo"},"a":"bar"}""")
        assertEql(KgString("foo"), KgUtil.getObjectProperty(o, "msg.a"))
    }

    // ---- getMessageProperty ----

    @Test
    fun `retrieves a simple property`() {
        assertEql(KgString("foo"), MessageProperty.get(kg("""{"a":"foo"}"""), "msg.a"))
        assertEql(KgString("foo"), MessageProperty.get(kg("""{"a":"foo"}"""), "a"))
    }

    @Test
    fun `retrieves a nested property`() {
        assertEql(KgNumber(1.0), MessageProperty.get(kg("""{"a":"foo","b":{"foo":1,"bar":2}}"""), "msg.b[msg.a]"))
        assertEql(KgNumber(2.0), KgUtil.getMessageProperty(kg("""{"a":"bar","b":{"foo":1,"bar":2}}"""), "b[msg.a]"))
    }

    @Test
    fun `should return undefined if property does not exist`() {
        assertEquals(KgUndefined, MessageProperty.get(kg("""{"a":"foo"}"""), "msg.b"))
    }

    @Test
    fun `should throw error if property parent does not exist`() {
        val e = assertFailsWith<JsTypeError> { MessageProperty.get(kg("""{"a":"foo"}"""), "msg.a.b.c") }
        assertEquals("Cannot read properties of undefined (reading 'c')", e.message)
    }

    @Test
    fun `retrieves a property with array syntax`() {
        assertEql(KgString("foo"), MessageProperty.get(kg("""{"a":["foo","bar"]}"""), "msg.a[0]"))
        assertEql(KgString("foo"), MessageProperty.get(kg("""{"a":[null,{"b":"foo"}]}"""), "a[1].b"))
        assertEql(KgString("foo"), MessageProperty.get(kg("""{"a":[[["foo"]]]}"""), "a[0][0][0]"))
    }

    @Test
    fun getFollowsJsPropertyAccess() {
        assertEquals(
            "Cannot read properties of null (reading 'c')",
            assertFailsWith<JsTypeError> { MessageProperty.get(kg("""{"a":{"b":null}}"""), "a.b.c") }.message
        )
        assertEquals(
            "Cannot read properties of undefined (reading 'x')",
            assertFailsWith<JsTypeError> { MessageProperty.get(kg("""{"a":[1]}"""), "a[3].x") }.message
        )
        assertFailsWith<JsTypeError> { MessageProperty.get(KgUndefined, "a") }
        assertFailsWith<JsTypeError> { MessageProperty.get(KgNumber(5.0), "a.b") }
        assertEql(KgNumber(2.0), MessageProperty.get(kg("""{"a":[1,2]}"""), "a.length"))
        assertEql(KgNumber(3.0), MessageProperty.get(kg("""{"a":"abc"}"""), "a.length"))
        assertEql(KgString("b"), MessageProperty.get(kg("""{"a":"abc"}"""), "a[1]"))
        assertEquals(KgUndefined, MessageProperty.get(kg("""{"a":"abc"}"""), "a[5]"))
        assertEql(KgNumber(5.0), MessageProperty.get(kg("""{"a":[5]}"""), "a[\"0\"]"))
        assertEquals(KgUndefined, MessageProperty.get(kg("""{"a":{"b":1}}"""), "a[\"0\"]"))
        val buf = KgObject().apply { this["a"] = KgBuffer("ab".encodeToByteArray()) }
        assertEql(KgNumber(98.0), MessageProperty.get(buf, "a[1]"))
        assertEql(KgNumber(2.0), MessageProperty.get(buf, "a.length"))
        assertEquals(KgUndefined, MessageProperty.get(kg("""{"a":true}"""), "a.b"))
    }

    @Test
    fun nestedReferencesResolveAgainstTheMessageLikeReference() {
        // "msg[msg.b]" does not start with "msg." so it reads msg.msg[...]
        assertEquals(KgUndefined, MessageProperty.get(kg("""{"msg":{"b":"q"},"b":"x","q":5}"""), "msg[msg.b]"))
        assertEql(KgNumber(7.0), MessageProperty.get(kg("""{"msg":{"x":"q"},"b":"x","a":{"q":7}}"""), "a[msg[msg.b]]"))
    }

    // ---- setObjectProperty ----

    @Test
    fun `set a property beginning with "msg_"`() {
        val o = KgObject()
        assertTrue(KgUtil.setObjectProperty(o, "msg.a", KgString("bar")))
        assertEql(kg("""{"msg":{"a":"bar"}}"""), o)
    }

    @Test
    fun `does not set a property beneath a null array element`() {
        val o = kg("""{"a":[null]}""")
        assertFalse(KgUtil.setObjectProperty(o, "a[0].b.c", KgString("bar")))
        assertEql(kg("""{"a":[null]}"""), o)
    }

    @Test
    fun `does not set a property beneath a primitive array element`() {
        val o = kg("""{"a":[123]}""")
        assertFalse(KgUtil.setObjectProperty(o, "a[0].b.c", KgString("bar")))
        assertEql(kg("""{"a":[123]}"""), o)
    }

    @Test
    fun `does not delete a property beneath a null array element`() {
        val o = kg("""{"a":[null]}""")
        assertFalse(KgUtil.setObjectProperty(o, "a[0].b", KgUndefined))
        assertEql(kg("""{"a":[null]}"""), o)
    }

    // ---- setMessageProperty ----

    @Test
    fun `sets a property`() {
        val msg = kg("""{"a":"foo"}""")
        assertTrue(MessageProperty.set(msg, "msg.a", KgString("bar")))
        assertEql(KgString("bar"), obj(msg)["a"])
    }

    @Test
    fun `sets a deep level property`() {
        val msg = kg("""{"a":{"b":{"c":"foo"}}}""")
        assertTrue(MessageProperty.set(msg, "msg.a.b.c", KgString("bar")))
        assertEql(kg("""{"a":{"b":{"c":"bar"}}}"""), msg)
    }

    @Test
    fun `creates missing parent properties by default`() {
        val msg = kg("""{"a":{}}""")
        assertTrue(MessageProperty.set(msg, "msg.a.b.c", KgString("bar")))
        assertEql(kg("""{"a":{"b":{"c":"bar"}}}"""), msg)
    }

    @Test
    fun `does not create missing parent properties`() {
        val msg = kg("""{"a":{}}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b.c", KgString("bar"), false))
        assertEql(kg("""{"a":{}}"""), msg)
    }

    @Test
    fun `does not create missing parent properties of array`() {
        val msg = kg("""{"a":{}}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b[1].c", KgString("bar"), false))
        assertEql(kg("""{"a":{}}"""), msg)
    }

    @Test
    fun `does not create missing parent properties of string`() {
        val msg = kg("""{"a":"foo"}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b.c", KgString("bar"), false))
        assertEql(kg("""{"a":"foo"}"""), msg)
    }

    @Test
    fun `does not set property of existing string property`() {
        val msg = kg("""{"a":"foo"}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b", KgString("bar"), false))
        assertEql(kg("""{"a":"foo"}"""), msg)
    }

    @Test
    fun `does not set property of existing number property`() {
        val msg = kg("""{"a":123}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b", KgString("bar"), false))
        assertEql(kg("""{"a":123}"""), msg)
    }

    @Test
    fun `does not create missing parent properties of number`() {
        val msg = kg("""{"a":123}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b.c", KgString("bar"), false))
        assertEql(kg("""{"a":123}"""), msg)
    }

    @Test
    fun `does not set property of existing boolean property`() {
        val msg = kg("""{"a":true}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b", KgString("bar"), false))
        assertEql(kg("""{"a":true}"""), msg)
    }

    @Test
    fun `does not create missing parent properties of boolean`() {
        val msg = kg("""{"a":true}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b.c", KgString("bar"), false))
        assertEql(kg("""{"a":true}"""), msg)
    }

    @Test
    fun `deletes property if value is undefined`() {
        val msg = kg("""{"a":{"b":{"c":"foo"}}}""")
        assertTrue(MessageProperty.set(msg, "msg.a.b.c", KgUndefined))
        assertEql(kg("""{"a":{"b":{}}}"""), msg)
    }

    @Test
    fun `does not create missing parent properties if value is undefined`() {
        val msg = kg("""{"a":{}}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b.c", KgUndefined))
        assertEql(kg("""{"a":{}}"""), msg)
    }

    @Test
    fun `sets a property with array syntax`() {
        val msg = kg("""{"a":{"b":["foo",{"c":["",""]}]}}""")
        assertTrue(MessageProperty.set(msg, "msg.a.b[1].c[1]", KgString("bar")))
        assertEql(kg("""{"a":{"b":["foo",{"c":["","bar"]}]}}"""), msg)
    }

    @Test
    fun `creates missing array elements - final property`() {
        val msg = kg("""{"a":[]}""")
        assertTrue(MessageProperty.set(msg, "msg.a[2]", KgString("bar")))
        val a = obj(msg)["a"] as KgArray
        assertEquals(3, a.size)
        assertEql(KgString("bar"), a[2])
    }

    @Test
    fun `creates missing array elements - mid property`() {
        val msg = KgObject()
        assertTrue(MessageProperty.set(msg, "msg.a[2].b", KgString("bar")))
        val a = msg["a"] as KgArray
        assertEquals(3, a.size)
        assertEql(KgString("bar"), (a[2] as KgObject)["b"])
    }

    @Test
    fun `creates missing array elements - multi-arrays`() {
        val msg = KgObject()
        assertTrue(MessageProperty.set(msg, "msg.a[2][2]", KgString("bar")))
        val a = msg["a"] as KgArray
        assertEquals(3, a.size)
        val inner = a[2] as KgArray
        assertEquals(3, inner.size)
        assertEql(KgString("bar"), inner[2])
    }

    @Test
    fun `does not create missing array elements - mid property`() {
        val msg = kg("""{"a":[]}""")
        assertFalse(MessageProperty.set(msg, "msg.a[1][1]", KgString("bar"), false))
        assertEquals(0, (obj(msg)["a"] as KgArray).size)
    }

    @Test
    fun `does not create missing array elements - final property`() {
        val msg = kg("""{"a":{}}""")
        assertFalse(MessageProperty.set(msg, "msg.a.b[2]", KgString("bar"), false))
        val a = obj(msg)["a"] as KgObject
        assertFalse(a.containsKey("b"))
        assertFalse(a.containsKey("b[2]"))
    }

    @Test
    fun `deletes property inside array if value is undefined`() {
        val msg = kg("""{"a":[1,2,3]}""")
        assertTrue(MessageProperty.set(msg, "msg.a[1]", KgUndefined))
        assertEql(kg("""{"a":[1,3]}"""), msg)
    }

    @Test
    fun `handles nested message property references`() {
        val o = kg("""{"a":"foo","b":{}}""")
        assertTrue(KgUtil.setObjectProperty(o, "b[msg.a]", KgString("bar")))
        assertEql(KgString("bar"), (obj(o)["b"] as KgObject)["foo"])
    }

    @Test
    fun `handles nested message property references dup2`() {
        val o = kg("""{"a":"foo","b":{"foo":[0,0,0]}}""")
        assertTrue(KgUtil.setObjectProperty(o, "b[msg.a][2]", KgString("bar")))
        assertEql(kg("""[0,0,"bar"]"""), (obj(o)["b"] as KgObject)["foo"])
    }

    // ---- Additional golden cases (outputs captured from Node-RED 5.0.8 util.js) ----

    @Test
    fun setFollowsJsSemantics() {
        kg("""{"a":[1,2,3],"x":-1}""").let {
            assertTrue(MessageProperty.set(it, "a[msg.x]", KgUndefined))
            assertEql(kg("""{"a":[1,2],"x":-1}"""), it)
        }
        kg("""{"a":[]}""").let {
            assertTrue(MessageProperty.set(it, "a.length", KgNumber(2.0)))
            assertEquals(2, ((it as KgObject)["a"] as KgArray).size)
        }
        kg("""{"a":[1,2]}""").let {
            // a.b becomes an invisible expando property of the array in JS
            assertTrue(MessageProperty.set(it, "a.b.c", KgNumber(2.0)))
            assertEql(kg("""{"a":[1,2]}"""), it)
        }
        kg("""{"a":[1,2]}""").let {
            // delete with a string key leaves a hole instead of splicing
            assertTrue(MessageProperty.set(it, "a.0", KgUndefined))
            assertEql(KgArray(mutableListOf(KgUndefined, KgNumber(2.0))), (it as KgObject)["a"])
        }
        kg("""{"a":{}}""").let {
            assertTrue(MessageProperty.set(it, "a.0.x", KgNumber(1.0)))
            assertEql(kg("""{"a":{"0":{"x":1}}}"""), it)
        }
        kg("""{"a":"foo"}""").let { assertFalse(MessageProperty.set(it, "a.b", KgString("x"))) }
        assertFalse(MessageProperty.set(KgNumber(1.0), "a", KgString("x")))
        assertFalse(MessageProperty.set(KgNull, "a.b", KgString("x")))
    }

    @Test
    fun setOnBuffersWritesBytes() {
        val msg = KgObject().apply { this["a"] = KgBuffer(byteArrayOf(1, 2)) }
        assertTrue(MessageProperty.set(msg, "a[1]", KgNumber(258.0)))
        assertTrue(MessageProperty.set(msg, "a[5]", KgNumber(9.0)))
        assertEquals(listOf<Byte>(1, 2), (msg["a"] as KgBuffer).bytes.toList())
        assertTrue(MessageProperty.set(msg, "a[0]", KgNumber(-1.0)))
        assertEquals(listOf<Byte>(-1, 2), (msg["a"] as KgBuffer).bytes.toList())
    }

    @Test
    fun normaliseMapsToPathParts() {
        assertEquals(
            listOf(PathPart.Key("a"), PathPart.Index(0), PathPart.Key("b c"), PathPart.Key("0")),
            MessageProperty.normalise("a[0]['b c'].0")
        )
        assertEquals(
            listOf(PathPart.Key("a"), PathPart.Key("x")),
            MessageProperty.normalise("a[msg.b]", kgObj("""{"b":"x"}"""))
        )
        assertEquals(
            listOf(PathPart.Key("a"), PathPart.Index(2), PathPart.Key("1.5"), PathPart.Key("-1")),
            MessageProperty.normalise("a[msg.i][msg.f][msg.n]", kgObj("""{"i":2,"f":1.5,"n":-1}"""))
        )
        // Without msg a nested reference is coerced to its JS property key (Array#toString)
        assertEquals(listOf(PathPart.Key("a"), PathPart.Key("msg,b")), MessageProperty.normalise("a[msg.b]"))
        assertEquals("a[\"x\"]", MessageProperty.normaliseToString("a[msg.b]", kgObj("""{"b":"x"}""")))
        assertEquals("a[\"b\"][0]", MessageProperty.normaliseToString("a.b[0]"))
    }
}
