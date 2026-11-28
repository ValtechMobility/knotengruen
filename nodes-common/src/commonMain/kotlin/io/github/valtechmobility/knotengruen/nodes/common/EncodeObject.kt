// detekt: port of Node-RED util.encodeObject (debug message encoding limits);
// control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod")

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
import io.github.valtechmobility.knotengruen.core.model.formatIsoDate
import io.github.valtechmobility.knotengruen.core.model.formatJsDateString
import io.github.valtechmobility.knotengruen.core.model.formatJsNumber
import io.github.valtechmobility.knotengruen.core.model.jsErrorName
import io.github.valtechmobility.knotengruen.core.model.jsErrorStack
import io.github.valtechmobility.knotengruen.core.model.jsErrorToString

/**
 * Port of Node-RED's `util.encodeObject` (the debug sidebar format): replaces `msg.msg` by its encoded text and
 * sets `msg.format`. JS host types map as follows: a [Throwable] in [KgOpaque] is an `Error`, a Kotlin [Set] /
 * [Map] is a JS `Set` / `Map`, a Kotlin [Function] is a JS function; other opaque values use their class name
 * and `toString()`. Typed arrays and BigInt have no Kotlin message representation.
 */
public object EncodeObject {
    /** Encodes [msg] in place and returns it; [maxLength] is Node-RED's `debugMaxLength` (default 1000). */
    public fun encode(msg: KgObject, maxLength: Int = 1000): KgObject {
        try {
            encodeValue(msg, maxLength)
        } catch (e: Exception) {
            msg["format"] = KgString("error")
            val data = KgObject()
            data["name"] = KgString(jsErrorName(e))
            data["message"] = KgString("encodeObject Error: " + (e.message ?: jsErrorToString(e)))
            data["stack"] = KgString(jsErrorStack(e))
            msg["msg"] = KgString(KgJson.stringify(enc("error", data)))
        }
        return msg
    }

    private fun encodeValue(msg: KgObject, debuglength: Int) {
        val value = msg["msg"]
        val opaque = (value as? KgOpaque)?.value
        when {
            opaque is Throwable -> {
                msg["format"] = KgString("error")
                msg["msg"] = KgString(KgJson.stringify(encodeError(opaque)))
            }

            value is KgBuffer -> {
                msg["format"] = KgString("buffer[${value.bytes.size}]")
                val end = if (debuglength >= 0) minOf(value.bytes.size, (debuglength + 1) / 2) else value.bytes.size
                var hex = hex(value.bytes, end)
                if (hex.length > debuglength) hex = jsSubstring(hex, debuglength)
                msg["msg"] = KgString(hex)
            }

            value is KgArray -> {
                msg["format"] = KgString("array[${value.size}]")
                val toEncode: KgValue = if (value.size > debuglength) {
                    truncatedArray("array", value.items, value.size, debuglength)
                } else {
                    value
                }
                msg["msg"] = KgString(stringify(toEncode, debuglength))
            }

            value is KgObject -> {
                msg["format"] = KgString("Object")
                msg["msg"] = KgString(stringify(value, debuglength))
            }

            value is KgDate -> {
                msg["format"] = KgString("Date")
                msg["msg"] = KgString(formatJsDateString(value.epochMillis))
            }

            opaque is Set<*> -> {
                msg["format"] = KgString("set[${opaque.size}]")
                msg["msg"] = KgString(stringify(encodeSet(opaque, debuglength), debuglength))
            }

            opaque is Map<*, *> -> {
                msg["format"] = KgString("map")
                msg["msg"] = KgString(stringify(encodeMap(opaque, debuglength), debuglength))
            }

            opaque is Function<*> -> {
                msg["format"] = KgString("function")
                msg["msg"] = KgString("[function]")
            }

            opaque != null -> {
                msg["format"] = KgString(opaque::class.simpleName ?: "Object")
                msg["msg"] = KgString(
                    try {
                        opaque.toString()
                    } catch (e: Exception) {
                        val data = KgObject()
                        data["message"] = KgString("[Type not serializable]")
                        data["stack"] = KgString(jsErrorStack(e))
                        KgJson.stringify(enc("error", data))
                    }
                )
            }

            value is KgBool -> {
                msg["format"] = KgString("boolean")
                msg["msg"] = KgString(value.value.toString())
            }

            value is KgNumber -> {
                msg["format"] = KgString("number")
                msg["msg"] = KgString(formatJsNumber(value.value))
            }

            value == KgNull || value == KgUndefined -> {
                msg["format"] = KgString(if (value == KgNull) "null" else "undefined")
                msg["msg"] = KgString("(undefined)")
            }

            value is KgString -> {
                msg["format"] = KgString("string[${value.value.length}]")
                if (value.value.length >
                    debuglength
                ) {
                    msg["msg"] = KgString(jsSubstring(value.value, debuglength) + "...")
                }
            }
        }
    }

    // ---- JSON.stringify with json-stringify-safe cycle handling and the encodeObject replacer -------------------

    private fun stringify(root: KgValue, debuglength: Int): String {
        val ancestors = mutableListOf<KgValue>()
        val keys = mutableListOf<String>()

        fun walk(key: String, raw: KgValue, depth: Int): KgValue {
            // stack bookkeeping of json-stringify-safe: ancestors[i] is the holder at depth i
            while (ancestors.size > depth) ancestors.removeAt(ancestors.size - 1)
            while (keys.size > maxOf(depth - 1, 0)) keys.removeAt(keys.size - 1)
            if (depth > 0) keys += key
            var value = toJson(raw, debuglength)
            val cycle = ancestors.indexOfFirst { it === value }
            if (cycle >= 0 && (value is KgObject || value is KgArray)) {
                value =
                    KgString(
                        if (cycle ==
                            0
                        ) {
                            "[Circular ~]"
                        } else {
                            "[Circular ~." + keys.subList(0, cycle).joinToString(".") + "]"
                        }
                    )
            }
            value = replace(key, value, debuglength, (raw as? KgBuffer)?.bytes?.size)
            return when (value) {
                is KgObject -> {
                    ancestors += value
                    val out = KgObject()
                    value.entries().forEach { (k, v) ->
                        val r = walk(k, v, depth + 1)
                        if (r != KgUndefined) out[k] = r
                    }
                    while (ancestors.size > depth) ancestors.removeAt(ancestors.size - 1)
                    out
                }

                is KgArray -> {
                    ancestors += value
                    val out = KgArray()
                    value.items.forEachIndexed { i, v ->
                        out.items +=
                            walk(i.toString(), v, depth + 1).let { if (it == KgUndefined) KgNull else it }
                    }
                    while (ancestors.size > depth) ancestors.removeAt(ancestors.size - 1)
                    out
                }

                else -> value
            }
        }
        return KgJson.stringify(walk("", root, 0))
    }

    /** `toJSON`: Buffers (truncated to [debuglength] bytes, like `stringifyWithTruncatedBuffers`) and Dates. */
    private fun toJson(value: KgValue, debuglength: Int): KgValue = when (value) {
        is KgBuffer -> {
            val keep = if (debuglength >= 0 && value.bytes.size > debuglength) debuglength else value.bytes.size
            KgObject().also { o ->
                o["type"] = KgString("Buffer")
                o["data"] = KgArray(MutableList(keep) { KgNumber((value.bytes[it].toInt() and BYTE_MASK).toDouble()) })
            }
        }

        is KgDate -> if (value.epochMillis.isNaN()) KgNull else KgString(formatIsoDate(value.epochMillis))

        else -> value
    }

    /** The encodeObject replacer; [bufferLength] is the full length of a Buffer whose JSON form is [value]. */
    private fun replace(key: String, value: KgValue, debuglength: Int, bufferLength: Int?): KgValue {
        val opaque = (value as? KgOpaque)?.value
        return when {
            key == "_req" || key == "_res" -> enc("internal")

            opaque is Throwable -> encodeError(opaque)

            value is KgArray && value.size > debuglength -> truncatedArray(
                "array",
                value.items,
                value.size,
                debuglength
            )

            value is KgString -> if (value.value.length >
                debuglength
            ) {
                KgString(jsSubstring(value.value, debuglength) + "...")
            } else {
                value
            }

            opaque is Function<*> -> enc("function")

            value is KgNumber -> if (value.value.isNaN() || value.value.isInfinite()) {
                enc("number").also { it["data"] = KgString(formatJsNumber(value.value)) }
            } else {
                value
            }

            value is KgObject && value["type"] == KgString(
                "Buffer"
            ) -> encodeBufferJson(value, debuglength, bufferLength)

            opaque is Set<*> -> encodeSet(opaque, debuglength)

            opaque is Map<*, *> -> encodeMap(opaque, debuglength)

            value == KgUndefined -> enc("undefined")

            else -> value
        }
    }

    private fun encodeBufferJson(value: KgObject, debuglength: Int, bufferLength: Int?): KgObject {
        val data = value["data"] as? KgArray
            ?: throw JsTypeError(
                "Cannot read properties of ${if (value["data"] == KgNull) "null" else "undefined"} (reading 'length')"
            )
        val out = KgObject()
        value.entries().forEach { (k, v) -> out[k] = v }
        out["__enc__"] = KgBool(true)
        val length = bufferLength ?: data.size
        out["length"] = KgNumber(length.toDouble())
        if (length > debuglength) out["data"] = KgArray(slice(data.items, debuglength).toMutableList())
        return out
    }

    private fun encodeSet(set: Set<*>, debuglength: Int): KgObject =
        truncatedArray("set", set.map { KgValue.of(it) }, set.size, debuglength)

    private fun encodeMap(map: Map<*, *>, debuglength: Int): KgObject = enc("map").also { o ->
        val data = KgObject()
        slice(map.entries.toList(), debuglength).forEach { (k, v) -> data[k.toString()] = KgValue.of(v) }
        o["data"] = data
        o["length"] = KgNumber(map.size.toDouble())
    }

    private fun truncatedArray(type: String, items: List<KgValue>, length: Int, debuglength: Int) = enc(type).also {
        it["data"] = KgArray(slice(items, debuglength).toMutableList())
        it["length"] = KgNumber(length.toDouble())
    }

    private fun encodeError(e: Throwable): KgObject {
        val data = KgObject()
        data["name"] = KgString(jsErrorName(e))
        data["message"] = KgString(e.message ?: jsErrorToString(e))
        if (e is InvalidExpressionException) data["code"] = KgString(e.code)
        e.cause?.let { data["cause"] = KgString(jsErrorToString(it)) }
        data["stack"] = KgString(jsErrorStack(e))
        return enc("error", data)
    }

    private fun enc(type: String, data: KgValue? = null) = KgObject().also {
        it["__enc__"] = KgBool(true)
        it["type"] = KgString(type)
        if (data != null) it["data"] = data
    }

    private fun hex(bytes: ByteArray, end: Int) = buildString(end * 2) {
        for (i in 0 until end) {
            val b = bytes[i].toInt() and BYTE_MASK
            append(HEX[b shr NIBBLE_BITS]).append(HEX[b and NIBBLE_MASK])
        }
    }

    private const val HEX = "0123456789abcdef"
    private const val NIBBLE_BITS = 4
    private const val NIBBLE_MASK = 0xf

    /** JS `s.substring(0, end)`. */
    private fun jsSubstring(s: String, end: Int) = s.substring(0, end.coerceIn(0, s.length))

    /** JS `a.slice(0, end)` (a negative end counts from the back). */
    private fun <T> slice(items: List<T>, end: Int): List<T> =
        items.subList(0, (if (end < 0) items.size + end else end).coerceIn(0, items.size))
}
