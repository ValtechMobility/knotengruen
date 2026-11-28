package io.github.valtechmobility.knotengruen.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `KgValue.toJsonElement()` / `JsonElement.toKgValue()` map like `JSON.stringify` / `JSON.parse`. */
class KgJsonElementTest {
    private fun obj(vararg entries: Pair<String, KgValue>) = KgObject().also { o ->
        entries.forEach {
            o[it.first] =
                it.second
        }
    }

    @Test
    fun plainValuesMapOneToOne() {
        assertEquals(JsonNull, KgNull.toJsonElement())
        assertEquals(JsonPrimitive(true), KgBool(true).toJsonElement())
        assertEquals(JsonPrimitive("a\"b"), KgString("a\"b").toJsonElement())
        assertEquals(JsonPrimitive(5), KgNumber(5.0).toJsonElement())
        assertEquals(5, KgNumber(5.0).toJsonElement().jsonPrimitive.int)
        assertEquals(1.5, KgNumber(1.5).toJsonElement().jsonPrimitive.double)
        val nested = obj("a" to KgArray(mutableListOf(KgNumber(1.0), KgString("x"), KgNull)), "b" to obj())
        val expected = buildJsonObject {
            put(
                "a",
                buildJsonArray {
                    add(JsonPrimitive(1))
                    add(JsonPrimitive("x"))
                    add(JsonNull)
                }
            )
            put("b", JsonObject(emptyMap()))
        }
        assertEquals(expected, nested.toJsonElement())
    }

    @Test
    fun numbersUseTheTextOfJsonStringify() {
        listOf(0.0, -0.0, 1.0, -7.0, 0.1, 1e21, 1.5e-7, 123456789012345680000.0, 9007199254740993.0).forEach { d ->
            val element = KgNumber(d).toJsonElement()
            assertEquals(KgJson.stringify(KgNumber(d)), element.toString(), "$d")
            assertEquals(if (d == 0.0) 0.0 else d, element.jsonPrimitive.double, "$d")
        }
    }

    @Test
    fun specialValuesMapLikeJsonStringify() {
        val date = KgDate(0.0)
        val value = obj(
            "u" to KgUndefined,
            "nan" to KgNumber(Double.NaN),
            "inf" to KgNumber(Double.POSITIVE_INFINITY),
            "buf" to KgBuffer(byteArrayOf(1, -1)),
            "date" to date,
            "opaque" to KgOpaque(Any()),
            "arr" to KgArray(mutableListOf(KgUndefined, KgNumber(Double.NEGATIVE_INFINITY)))
        )
        val element = value.toJsonElement()
        assertEquals(KgJson.stringify(value), element.toString())
        element as JsonObject
        assertTrue("u" !in element, "undefined properties are left out")
        assertEquals(JsonNull, element["nan"])
        assertEquals(JsonNull, element["inf"])
        assertEquals(
            buildJsonObject {
                put("type", "Buffer")
                put(
                    "data",
                    buildJsonArray {
                        add(JsonPrimitive(1))
                        add(JsonPrimitive(255))
                    }
                )
            },
            element["buf"]
        )
        assertEquals(JsonPrimitive("1970-01-01T00:00:00.000Z"), element["date"])
        assertEquals(JsonObject(emptyMap()), element["opaque"])
        assertEquals(JsonArray(listOf(JsonNull, JsonNull)), element["arr"])
    }

    @Test
    fun topLevelUndefinedIsJsonNull() {
        assertEquals(JsonNull, KgUndefined.toJsonElement())
    }

    @Test
    fun toKgValueIsJsonParse() {
        val element = buildJsonObject {
            put("s", "x")
            put("n", 2)
            put("d", 2.5)
            put("b", false)
            put("z", JsonNull)
            put(
                "a",
                buildJsonArray {
                    add(JsonPrimitive(1))
                    add(buildJsonObject { put("k", "v") })
                }
            )
            put(
                "buf",
                buildJsonObject {
                    put("type", "Buffer")
                    put("data", buildJsonArray { add(JsonPrimitive(1)) })
                }
            )
        }
        val value = element.toKgValue()
        val expected = KgJson.parse(element.toString())
        assertTrue(value.deepEquals(expected), "$value")
        assertEquals(KgNumber(2.0), (value as KgObject)["n"])
        assertTrue(value["buf"] is KgObject, "a serialised buffer stays an object, like JSON.parse")
    }

    @Test
    fun jsonValuesRoundTrip() {
        val text = """{"a":[1,2.5,-3e-7,"s",true,null,{"b":{}}],"1":"index key first","c":""}"""
        val value = KgJson.parse(text)
        val back = value.toJsonElement().toKgValue()
        assertTrue(value.deepEquals(back))
        assertEquals(text.let { KgJson.stringify(value) }, KgJson.stringify(back))
        val element = kotlinx.serialization.json.Json.parseToJsonElement(text)
        assertEquals(element, element.toKgValue().toJsonElement())
    }
}
