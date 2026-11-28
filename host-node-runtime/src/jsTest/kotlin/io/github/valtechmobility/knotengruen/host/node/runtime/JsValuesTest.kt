package io.github.valtechmobility.knotengruen.host.node.runtime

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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlin.test.Test

class JsValuesTest {
    @Test
    fun primitivesConvertFromJs() {
        JsValues.fromJs(undefined) shouldBe KgUndefined
        JsValues.fromJs(null) shouldBe KgNull
        JsValues.fromJs(true) shouldBe KgBool(true)
        JsValues.fromJs(1.5) shouldBe KgNumber(1.5)
        JsValues.fromJs(3) shouldBe KgNumber(3.0)
        JsValues.fromJs("x") shouldBe KgString("x")
    }

    @Test
    fun plainObjectsAndArraysConvertDeeply() {
        val value = JsValues.fromJs(js("""({payload: {a: [1, "b", null, {c: true}]}, topic: "t"})"""))
        KgJson.stringify(value) shouldBe """{"payload":{"a":[1,"b",null,{"c":true}]},"topic":"t"}"""
    }

    @Test
    fun objectsAreConvertedToPlainJsObjects() {
        val js: dynamic = JsValues.toJs(KgJson.parse("""{"payload":{"a":[1,"b",null,{"c":true}]},"topic":"t"}"""))
        JSON.stringify(js) shouldBe """{"payload":{"a":[1,"b",null,{"c":true}]},"topic":"t"}"""
        (js.constructor === js("Object")) shouldBe true
        (js.payload.a is Array<*>) shouldBe true
    }

    @Test
    fun undefinedPropertiesStayUndefined() {
        val o = KgObject().also { it["x"] = KgUndefined }
        val js: dynamic = JsValues.toJs(o)
        (js.x === undefined) shouldBe true
        (js("Object").keys(js).length as Int) shouldBe 1
    }

    @Test
    fun buffersRoundTripAsNodeBuffers() {
        val buf: dynamic = js("Buffer.from([1, 2, 255])")
        val kg = JsValues.fromJs(buf).shouldBeInstanceOf<KgBuffer>()
        kg.bytes.toList() shouldBe listOf<Byte>(1, 2, -1)
        val back: dynamic = JsValues.toJs(kg)
        (js("Buffer").isBuffer(back) as Boolean) shouldBe true
        (back[2] as Int) shouldBe 255
        // a copy, not a view of the Kotlin array
        kg.bytes[0] = 9
        (back[0] as Int) shouldBe 1
    }

    @Test
    fun uint8ArraysBecomeBuffers() {
        JsValues.fromJs(js("new Uint8Array([7])")).shouldBeInstanceOf<KgBuffer>().bytes.toList() shouldBe
            listOf<Byte>(7)
    }

    @Test
    fun datesRoundTrip() {
        val kg = JsValues.fromJs(js("new Date(1234)"))
        kg shouldBe KgDate(1234.0)
        val back: dynamic = JsValues.toJs(kg)
        (back.getTime() as Double) shouldBe 1234.0
    }

    @Test
    fun nonPlainObjectsAndFunctionsArePassedByReference() {
        // ES5 constructor: the js() parser of Kotlin 2.0 has no class syntax
        val instance: dynamic = js("new (function Foo() { this.x = 1 })()")
        val fn: dynamic = js("(function () { return 1 })")
        JsValues.fromJs(instance).shouldBeInstanceOf<KgOpaque>().value shouldBeSameInstanceAs instance
        JsValues.fromJs(fn).shouldBeInstanceOf<KgOpaque>().value shouldBeSameInstanceAs fn
        JsValues.toJs(KgOpaque(instance)) shouldBeSameInstanceAs instance
    }

    @Test
    fun nullPrototypeObjectsArePlain() {
        val o: dynamic = js("Object.create(null)")
        o.a = 1
        KgJson.stringify(JsValues.fromJs(o)) shouldBe """{"a":1}"""
    }

    @Test
    fun cyclicObjectsAreRejected() {
        val o: dynamic = js("({})")
        o.self = o
        val e = runCatching { JsValues.fromJs(o) }.exceptionOrNull()
        (e is IllegalArgumentException) shouldBe true
    }

    @Test
    fun arraysKeepHoles() {
        JsValues.fromJs(js("[1, , 3]")).shouldBeInstanceOf<KgArray>()[1] shouldBe KgUndefined
    }
}
