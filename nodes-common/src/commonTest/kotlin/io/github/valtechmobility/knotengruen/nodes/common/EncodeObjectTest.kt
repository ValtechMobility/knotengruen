// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.formatJsDateString
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/**
 * Expected texts with small maxLength values were verified against the reference `util.encodeObject` (the
 * replacer also truncates strings such as `"type":"Bu..."`).
 *
 * Port of the `encodeObject` cases of `test/unit/@node-red/util/lib/util_spec.js`. Skipped cases (see task log):
 * typed arrays and BigInt (no Kotlin message representation), custom JS constructors (`MyErrorObj`,
 * `IncomingMessage`, `ServerResponse`, `Socket`), `toJSON` throwing, and `Buffer.prototype.toJSON` restoring.
 */
class EncodeObjectTest {
    private fun encode(value: KgValue, maxLength: Int? = null): KgObject {
        val msg = KgObject().also { it["msg"] = value }
        return if (maxLength == null) EncodeObject.encode(msg) else EncodeObject.encode(msg, maxLength)
    }

    private val KgObject.format get() = (this["format"] as KgString).value
    private val KgObject.text get() = (this["msg"] as KgString).value
    private val KgObject.parsed get() = KgJson.parse(text)
    private operator fun KgValue.get(key: String): KgValue = (this as KgObject)[key]
    private operator fun KgValue.get(index: Int): KgValue = (this as KgArray)[index]

    // Adapted: Kotlin exceptions cannot be renamed; name is "Error".
    @Test
    fun `encodes Error with message`() {
        val result = encode(KgOpaque(Exception("encode error")))
        result.format shouldBe "error"
        val json = result.parsed
        json["__enc__"] shouldBe KgBool(true)
        json["type"] shouldBe KgString("error")
        json["data"]["name"] shouldBe KgString("Error")
        json["data"]["message"] shouldBe KgString("encode error")
        (json["data"]["stack"] as KgString).value shouldStartWith "Error: encode error"
    }

    // Adapted: without a message the message is the error's toString().
    @Test
    fun `encodes Error without message`() {
        val json = encode(KgOpaque(JsTypeError(""))).parsed
        json["data"]["name"] shouldBe KgString("TypeError")
        json["data"]["message"] shouldBe KgString("")
        val noMessage = encode(KgOpaque(RuntimeException())).parsed
        noMessage["data"]["message"] shouldBe KgString("Error")
        noMessage["data"].let { (it as KgObject).containsKey("stack") } shouldBe true
    }

    @Test
    fun `encodes Error with code and cause`() {
        val json = encode(KgOpaque(IllegalStateException("outer", InvalidExpressionException("inner")))).parsed
        json["data"]["cause"] shouldBe KgString("Error: inner")
        (json["data"] as KgObject).containsKey("code") shouldBe false
        encode(KgOpaque(InvalidExpressionException("bad"))).parsed["data"]["code"] shouldBe KgString("INVALID_EXPR")
    }

    @Test
    fun `encodes Buffer`() {
        val result = encode(KgBuffer("abc".encodeToByteArray()), 4)
        result.format shouldBe "buffer[3]"
        result.text shouldBe "6162"
    }

    @Test
    fun `encodes long Buffer without converting all of it`() {
        val result = encode(KgBuffer(ByteArray(100) { 0xab.toByte() }), 5)
        result.format shouldBe "buffer[100]"
        result.text shouldBe "ababa"
    }

    @Test
    fun `encodes function`() {
        val result = encode(KgOpaque({ x: Int -> x }))
        result.format shouldBe "function"
        result.text shouldBe "[function]"
    }

    @Test
    fun `encodes boolean`() {
        val result = encode(KgBool(true))
        result.format shouldBe "boolean"
        result.text shouldBe "true"
    }

    @Test
    fun `encodes number`() {
        val result = encode(KgNumber(123.0))
        result.format shouldBe "number"
        result.text shouldBe "123"
    }

    @Test
    fun `encodes 0`() {
        val result = encode(KgNumber(0.0))
        result.format shouldBe "number"
        result.text shouldBe "0"
    }

    @Test
    fun `encodes null`() {
        val result = encode(KgNull)
        result.format shouldBe "null"
        result.text shouldBe "(undefined)"
    }

    @Test
    fun `encodes undefined`() {
        val result = encode(KgUndefined)
        result.format shouldBe "undefined"
        result.text shouldBe "(undefined)"
    }

    @Test
    fun `encodes string`() {
        val result = encode(KgString("1234567890"), 6)
        result.format shouldBe "string[10]"
        result.text shouldBe "123456..."
    }

    @Test
    fun `encodes Map`() {
        val result = encode(KgOpaque(linkedMapOf("a" to 1, "b" to 2)))
        result.format shouldBe "map"
        result.text shouldBe """{"__enc__":true,"type":"map","data":{"a":1,"b":2},"length":2}"""
    }

    @Test
    fun `encodes Set`() {
        val result = encode(KgOpaque(linkedSetOf("a", "b")))
        result.format shouldBe "set[2]"
        result.text shouldBe """{"__enc__":true,"type":"set","data":["a","b"],"length":2}"""
    }

    @Test
    fun `encode object - object`() {
        val result = encode(msgOf("""{"foo":"bar"}"""))
        result.format shouldBe "Object"
        result.parsed["foo"] shouldBe KgString("bar")
    }

    @Test
    fun `encode object - object with undefined property`() {
        val obj = msgOf("""{"a":1,"c":3}""")
        obj["b"] = KgUndefined
        val result = encode(obj)
        result.format shouldBe "Object"
        result.text shouldBe """{"a":1,"c":3,"b":{"__enc__":true,"type":"undefined"}}"""
    }

    @Test
    fun `encode object - object with no prototype builtins`() {
        val result = encode(msgOf("""{"b":{"c":3}}"""))
        result.format shouldBe "Object"
        result.parsed["b"]["c"] shouldBe KgNumber(3.0)
    }

    @Test
    fun `encode object - object with overriden hasOwnProperty`() {
        val result = encode(msgOf("""{"b":{"hasOwnProperty":null}}"""))
        result.format shouldBe "Object"
        (result.parsed["b"] as KgObject).containsKey("hasOwnProperty") shouldBe true
    }

    @Test
    fun `encode object - object with Map property`() {
        val obj = KgObject().also { it["aMap"] = KgOpaque(linkedMapOf("a" to 1, "b" to 2)) }
        val result = encode(obj)
        result.format shouldBe "Object"
        result.text shouldBe """{"aMap":{"__enc__":true,"type":"map","data":{"a":1,"b":2},"length":2}}"""
    }

    @Test
    fun `encode object - object with Set property`() {
        val obj = KgObject().also { it["aSet"] = KgOpaque(linkedSetOf("a", "b")) }
        encode(obj).text shouldBe """{"aSet":{"__enc__":true,"type":"set","data":["a","b"],"length":2}}"""
    }

    @Test
    fun `encode object - _req key in msg`() {
        val result = encode(msgOf("""{"_req":123}"""))
        result.format shouldBe "Object"
        result.text shouldBe """{"_req":{"__enc__":true,"type":"internal"}}"""
    }

    @Test
    fun `encode object - _res key in msg`() {
        encode(msgOf("""{"_res":123}""")).text shouldBe """{"_res":{"__enc__":true,"type":"internal"}}"""
    }

    @Test
    fun `encode object - array of error`() {
        val result = encode(KgArray(mutableListOf(KgOpaque(Exception("encode error")))))
        result.format shouldBe "array[1]"
        val e = result.parsed[0]
        e["__enc__"] shouldBe KgBool(true)
        e["type"] shouldBe KgString("error")
        e["data"]["name"] shouldBe KgString("Error")
        e["data"]["message"] shouldBe KgString("encode error")
        (e["data"] as KgObject).containsKey("stack") shouldBe true
    }

    @Test
    fun `encode object - long array in msg`() {
        val result = encode(msgOf("""{"array":[1,2,3,4]}"""), 2)
        result.format shouldBe "Object"
        result.text shouldBe """{"array":{"__enc__":true,"type":"ar...","data":[1,2],"length":4}}"""
    }

    @Test
    fun `encode object - array of string`() {
        val result = encode(KgJson.parse("""["abcde","12345"]"""), 3)
        result.format shouldBe "array[2]"
        result.text shouldBe """["abc...","123..."]"""
    }

    @Test
    fun `encode object - array containing undefined`() {
        val result = encode(KgArray(mutableListOf(KgNumber(1.0), KgUndefined, KgNumber(3.0))))
        result.format shouldBe "array[3]"
        result.text shouldBe """[1,{"__enc__":true,"type":"undefined"},3]"""
    }

    @Test
    fun `encode object - array of function`() {
        val result = encode(KgArray(mutableListOf(KgOpaque({ 1 }))))
        result.format shouldBe "array[1]"
        result.text shouldBe """[{"__enc__":true,"type":"function"}]"""
    }

    @Test
    fun `encode object - array of number`() {
        val result = encode(KgJson.parse("[1,2,3]"), 2)
        result.format shouldBe "array[3]"
        result.text shouldBe """{"__enc__":true,"type":"ar...","data":[1,2],"length":3}"""
    }

    @Test
    fun `encode object - array of special number`() {
        val result =
            encode(
                KgArray(
                    mutableListOf(
                        KgNumber(Double.NaN),
                        KgNumber(Double.POSITIVE_INFINITY),
                        KgNumber(Double.NEGATIVE_INFINITY)
                    )
                )
            )
        result.format shouldBe "array[3]"
        result.text shouldBe """[{"__enc__":true,"type":"number","data":"NaN"},""" +
            """{"__enc__":true,"type":"number","data":"Infinity"},{"__enc__":true,"type":"number","data":"-Infinity"}]"""
    }

    @Test
    fun `encode object - constructor of Buffer in msg`() {
        val obj = KgObject().also { it["buffer"] = KgBuffer(byteArrayOf(1, 2, 3, 4)) }
        val result = encode(obj, 2)
        result.format shouldBe "Object"
        result.text shouldBe """{"buffer":{"type":"Bu...","data":[1,2],"__enc__":true,"length":4}}"""
    }

    @Test
    fun `encode object - long Buffer in msg is not converted in full`() {
        val file = KgObject().also { it["buffer"] = KgBuffer(ByteArray(100) { 7 }) }
        val result = encode(KgObject().also { it["file"] = file }, 10)
        result.format shouldBe "Object"
        result.text shouldBe
            """{"file":{"buffer":{"type":"Buffer","data":[7,7,7,7,7,7,7,7,7,7],"__enc__":true,"length":100}}}"""
    }

    // Adapted: an opaque host object whose toString() throws.
    @Test
    fun `encode object - test bad toString`() {
        val bad = object {
            override fun toString(): String =
                throw IllegalStateException("Exception in toString - should have been caught")
        }
        val result = encode(KgOpaque(bad))
        val json = result.parsed
        json["__enc__"] shouldBe KgBool(true)
        json["type"] shouldBe KgString("error")
        json["data"]["message"] shouldBe KgString("[Type not serializable]")
    }

    // ---- additional cases ---------------------------------------------------------------------------------------

    @Test
    fun `encodes circular references and dates`() {
        val o = msgOf("""{"name":"bar","list":[]}""")
        o["o"] = o
        (o["list"] as KgArray).items += o
        o["when"] = KgDate(0.0)
        encode(o).text shouldBe
            """{"name":"bar","list":["[Circular ~]"],"o":"[Circular ~]","when":"1970-01-01T00:00:00.000Z"}"""
        val inner = msgOf("""{"x":{}}""")
        (inner["x"] as KgObject)["self"] = inner["x"]
        encode(inner).text shouldBe """{"x":{"self":"[Circular ~.x]"}}"""
        val date = encode(KgDate(0.0))
        date.format shouldBe "Date"
        date.text shouldBe formatJsDateString(0.0)
    }

    @Test
    fun `encodes buffer-like objects and opaque values`() {
        encode(msgOf("""{"b":{"type":"Buffer","data":[1,2,3]}}"""), 2).text shouldBe
            """{"b":{"type":"Bu...","data":[1,2],"__enc__":true,"length":3}}"""
        val broken = encode(msgOf("""{"b":{"type":"Buffer"}}"""))
        broken.format shouldBe "error"
        broken.parsed["data"]["message"] shouldBe
            KgString("encodeObject Error: Cannot read properties of undefined (reading 'length')")
        val opaque = encode(KgOpaque(StringBuilder("sb")))
        opaque.format shouldBe "StringBuilder"
        opaque.text shouldBe "sb"
        encode(KgBuffer(ByteArray(3) { 1 }), -1).text shouldBe ""
        encode(KgOpaque(linkedSetOf(1, 2, 3)), 2).text shouldBe
            """{"__enc__":true,"type":"se...","data":[1,2],"length":3}"""
    }
}
