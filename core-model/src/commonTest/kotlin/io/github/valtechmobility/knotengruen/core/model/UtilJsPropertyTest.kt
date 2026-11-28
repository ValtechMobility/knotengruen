// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Expected values follow Node.js 22 (`obj[key]`, `Object.hasOwn(obj, key)`, `key in obj`). */
class UtilJsPropertyTest {
    private val array = KgArray(mutableListOf(KgNumber(1.0), KgUndefined))
    private val buffer = KgBuffer(byteArrayOf(7, -1))

    @Test
    fun `jsGet reads own properties and throws for nullish values`() {
        jsGet(KgObject().apply { this["a"] = KgNumber(1.0) }, "a") shouldBe KgNumber(1.0)
        jsGet(array, "length") shouldBe KgNumber(2.0)
        jsGet(KgString("ab"), "1") shouldBe KgString("b")
        jsGet(buffer, "1") shouldBe KgNumber(255.0)
        jsGet(KgDate(0.0), "x") shouldBe KgUndefined
        assertFailsWith<JsTypeError> { jsGet(KgNull, "x") }.message shouldBe
            "Cannot read properties of null (reading 'x')"
    }

    @Test
    fun `jsHasOwn covers objects, arrays, strings and Buffers`() {
        jsHasOwn(array, "0") shouldBe true
        jsHasOwn(array, "1") shouldBe false // hole / undefined element
        jsHasOwn(array, "length") shouldBe true
        jsHasOwn(KgString("ab"), "1") shouldBe true
        jsHasOwn(KgString("ab"), "length") shouldBe true
        jsHasOwn(KgString("ab"), "2") shouldBe false
        jsHasOwn(buffer, "1") shouldBe true
        jsHasOwn(buffer, "length") shouldBe false
        jsHasOwn(KgNumber(1.0), "x") shouldBe false
    }

    @Test
    fun `jsHasProperty is the in operator for object values`() {
        jsHasProperty(array, "1") shouldBe true
        jsHasProperty(array, "2") shouldBe false
        jsHasProperty(buffer, "length") shouldBe true
        jsHasProperty(KgObject(), "toString") shouldBe false // prototype members are not modelled
        jsHasProperty(KgString("ab"), "length") shouldBe false
    }

    @Test
    fun `array index limit (MODEL-7)`() {
        val list = KgArray()
        jsAssign(list, KgString("1048575"), KgNumber(1.0))
        list.size shouldBe 1_048_576
        assertFailsWith<UnsupportedFeatureException> { jsAssign(KgArray(), KgString("1048576"), KgNumber(1.0)) }
            .message shouldBe "unsupported: sparse array index 1048576"
        assertFailsWith<UnsupportedFeatureException> {
            jsAssign(KgArray(), KgString("length"), KgNumber(2_000_000.0))
        }.message shouldBe "unsupported: sparse array index 2000000"
        assertFailsWith<UnsupportedFeatureException> {
            KgUtil.setObjectProperty(KgObject(), "payload[2000000]", KgNumber(1.0))
        }.message shouldBe "unsupported: sparse array index 2000000"
    }
}
