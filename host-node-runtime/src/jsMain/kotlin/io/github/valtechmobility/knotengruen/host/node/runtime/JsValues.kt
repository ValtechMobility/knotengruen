package io.github.valtechmobility.knotengruen.host.node.runtime

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array

/**
 * Conversion between JavaScript values and the runtime's value model ([KgValue], DECISIONS D4).
 *
 * Plain objects (prototype `Object.prototype` or `null`) and arrays are copied deeply; `Buffer`/`Uint8Array` become
 * [KgBuffer] (and come back as Node.js `Buffer`s), `Date` becomes [KgDate]. Everything else (class instances,
 * functions, symbols, bigints) is passed by reference as [KgOpaque], like Node-RED passes e.g. `msg.req`.
 */
internal object JsValues {
    fun fromJs(value: Any?): KgValue = fromJs(value, js("new Set()"))

    fun toJs(value: KgValue): Any? = when (value) {
        KgUndefined -> undefined

        KgNull -> null

        is KgBool -> value.value

        is KgNumber -> value.value

        is KgString -> value.value

        is KgArray -> {
            val array = js("[]")
            value.items.forEachIndexed { i, item -> array[i] = toJs(item) }
            array
        }

        is KgObject -> {
            val obj = js("({})")
            value.entries().forEach { (key, item) -> obj[key] = toJs(item) }
            obj
        }

        is KgBuffer -> {
            val bytes = value.bytes.unsafeCast<Int8Array>()
            // Buffer.from(Uint8Array) copies, so the Kotlin array stays private
            nodeBuffer.from(Uint8Array(bytes.buffer, bytes.byteOffset, bytes.length))
        }

        is KgDate -> {
            @Suppress("UnusedPrivateProperty") // read by the js() code below
            val millis = value.epochMillis
            js("new Date(millis)")
        }

        is KgOpaque -> value.value
    }

    private fun fromJs(value: Any?, ancestors: dynamic): KgValue {
        if (value == null) return if (value === undefined) KgUndefined else KgNull
        return when (jsTypeOf(value)) {
            "boolean" -> KgBool(value.unsafeCast<Boolean>())
            "number" -> KgNumber(value.unsafeCast<Double>())
            "string" -> KgString(value.unsafeCast<String>())
            "object" -> fromObject(value, ancestors)
            else -> KgOpaque(value) // function, symbol, bigint
        }
    }

    private fun fromObject(value: Any, ancestors: dynamic): KgValue {
        val v: dynamic = value
        if (value is Uint8Array) {
            val u8 = value
            return KgBuffer(Int8Array(u8.buffer, u8.byteOffset, u8.length).unsafeCast<ByteArray>().copyOf())
        }
        if (js("v instanceof Date") as Boolean) return KgDate(v.getTime().unsafeCast<Double>())
        val isArray = js("Array.isArray(v)") as Boolean
        if (!isArray && !isPlainObject(v)) return KgOpaque(value)
        require(!(ancestors.has(v) as Boolean)) { "cyclic object value" }
        ancestors.add(v)
        try {
            if (isArray) {
                val length = v.length.unsafeCast<Int>()
                return KgArray(MutableList(length) { i -> fromJs(v[i], ancestors) })
            }
            val obj = KgObject()
            val keys = js("Object.keys(v)").unsafeCast<Array<String>>()
            keys.forEach { key -> obj[key] = fromJs(v[key], ancestors) }
            return obj
        } finally {
            ancestors.delete(v)
        }
    }

    @Suppress("UnusedParameter") // read by the js() code below
    private fun isPlainObject(v: dynamic): Boolean {
        val proto = js("Object.getPrototypeOf(v)")
        return proto == null || proto === js("Object.prototype")
    }

    private val nodeBuffer: dynamic get() = js("Buffer")
}
