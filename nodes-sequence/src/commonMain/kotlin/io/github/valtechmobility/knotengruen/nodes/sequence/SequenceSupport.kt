// detekt: Node.js Buffer.from / JS array index semantics; control flow mirrors the upstream code
@file:Suppress("ComplexCondition", "CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.JsTypeError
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
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlin.math.floor

// JS semantics shared by the sequence nodes (split/join/sort/batch).

/** `RED.settings.nodeMessageBufferMaxLength` (0 when unset), read lazily once per node like the JS module cache. */
internal class MaxKeptMessages(private val red: Red) {
    private var cached: Double? = null

    val value: Double
        get() = cached ?: (if (red.settings.has(NAME)) red.settings[NAME].toJsNumber() else 0.0).also { cached = it }

    /** `max > 0 && count > max`. */
    fun exceeded(count: Int): Boolean = value > 0 && count > value

    private companion object {
        const val NAME = "nodeMessageBufferMaxLength"
    }
}

/** JS property key of a value (`obj[v]`). */
internal fun propertyKey(v: KgValue): String = if (v is KgString) v.value else v.toJsString()

/** `v.hasOwnProperty(key)` for a value read from a message; null/undefined throw like JS. */
internal fun hasOwn(v: KgValue, key: String): Boolean = when (v) {
    KgUndefined, KgNull -> throw JsTypeError("Cannot read properties of ${v.toJsString()} (reading 'hasOwnProperty')")
    is KgObject -> v.containsKey(key)
    is KgArray -> key == "length" || (arrayIndex(key)?.let { it < v.size } ?: false)
    is KgString -> key == "length" || (arrayIndex(key)?.let { it < v.value.length } ?: false)
    is KgBuffer -> arrayIndex(key)?.let { it < v.bytes.size } ?: false
    else -> false
}

/** Canonical array index of a property key, or null. */
internal fun arrayIndex(key: String): Int? {
    if (key.isEmpty() || key.length > MAX_INDEX_DIGITS || key.any { it !in '0'..'9' } ||
        (key.length > 1 && key[0] == '0')
    ) {
        return null
    }
    val n = key.toLong()
    return if (n < Int.MAX_VALUE) n.toInt() else null
}

/** JS `a + b` (strings concatenate, everything else adds numerically; objects become strings). */
internal fun jsPlus(a: KgValue, b: KgValue): KgValue {
    val pa = toPrimitive(a)
    val pb = toPrimitive(b)
    return if (pa is KgString || pb is KgString) {
        KgString(pa.toJsString() + pb.toJsString())
    } else {
        KgNumber(pa.toJsNumber() + pb.toJsNumber())
    }
}

/** JS ToPrimitive with default/number hint: Dates become numbers, other objects strings. */
internal fun toPrimitive(v: KgValue): KgValue = when (v) {
    is KgDate -> KgNumber(v.epochMillis)
    is KgArray, is KgObject, is KgBuffer, is KgOpaque -> KgString(v.toJsString())
    else -> v
}

/** JS `a > b`. */
internal fun jsGreater(a: KgValue, b: KgValue): Boolean = jsLess(b, a)

/** JS `a < b` (abstract relational comparison; NaN gives false). */
internal fun jsLess(a: KgValue, b: KgValue): Boolean {
    val pa = toPrimitive(a)
    val pb = toPrimitive(b)
    if (pa is KgString && pb is KgString) return pa.value < pb.value
    return pa.toJsNumber() < pb.toJsNumber()
}

/** JS `isNaN(v)`. */
internal fun jsIsNaN(v: KgValue): Boolean = toPrimitive(v).toJsNumber().isNaN()

/** Length of a Buffer, string (UTF-16 units) or array. */
internal fun jsLength(v: KgValue): Int = when (v) {
    is KgBuffer -> v.bytes.size
    is KgString -> v.value.length
    is KgArray -> v.size
    else -> 0
}

/** `parseInt(v)` (radix 10, or 16 with a `0x` prefix). */
internal fun jsParseInt(v: KgValue): Double {
    var s = v.toJsString().trimStart()
    var sign = 1.0
    if (s.startsWith("-")) {
        sign = -1.0
        s = s.substring(1)
    } else if (s.startsWith("+")) {
        s = s.substring(1)
    }
    var radix = DECIMAL_RADIX
    if (s.startsWith("0x") || s.startsWith("0X")) {
        radix = HEX_RADIX
        s = s.substring(2)
    }
    val digits = s.takeWhile { it.digitToIntOrNull(radix) != null }
    if (digits.isEmpty()) return Double.NaN
    return sign * digits.fold(0.0) { acc, c -> acc * radix + c.digitToInt(radix) }
}

/** `Math.ceil(a / b)` as used for chunk counts (`Math.floor(c) !== c ? Math.ceil(c) : c`). */
internal fun chunkCount(length: Int, size: Int): Int {
    val c = length.toDouble() / size
    return if (floor(c) != c) kotlin.math.ceil(c).toInt() else c.toInt()
}

/** Node's `Buffer.from(value)` for the values the sequence nodes pass to it. */
internal fun bufferFrom(v: KgValue): ByteArray = when (v) {
    is KgBuffer -> v.bytes.copyOf()

    is KgString -> KgUtil.ensureBuffer(v).bytes

    is KgArray -> ByteArray(v.size) { toUint8(v[it]) }

    is KgObject -> {
        val data = v["data"]
        if (v["type"] == KgString("Buffer") && data is KgArray) {
            ByteArray(data.size) { toUint8(data[it]) }
        } else if (v["length"] is KgNumber) {
            ByteArray(v["length"].toJsNumber().toInt().coerceAtLeast(0)) { toUint8(v[it.toString()]) }
        } else {
            throw bufferArgumentError(v)
        }
    }

    else -> throw bufferArgumentError(v)
}

private fun toUint8(v: KgValue): Byte {
    val d = v.toJsNumber()
    if (d.isNaN() || d.isInfinite()) return 0
    return (d.toLong() and BYTE_MASK.toLong()).toByte()
}

private fun bufferArgumentError(v: KgValue) = JsTypeError(
    "The first argument must be of type string or an instance of Buffer, ArrayBuffer, or Array or an Array-like " +
        "Object. Received ${describeReceived(v)}"
)

/** Node's `ERR_INVALID_ARG_TYPE` "Received …" suffix. */
internal fun describeReceived(v: KgValue): String = when (v) {
    KgUndefined -> "undefined"
    KgNull -> "null"
    is KgNumber, is KgBool -> "type ${v.jsTypeOf()} (${v.toJsString()})"
    is KgString -> "type string ('${v.value}')"
    is KgArray -> "an instance of Array"
    else -> "an instance of Object"
}

/**
 * A JS object used as a map: keys iterate like JS (`for…in`, `Object.values`) — integer-like keys ascending, then
 * insertion order.
 */
internal class JsMap<V> {
    private val map = LinkedHashMap<String, V>()

    operator fun get(key: String): V? = map[key]
    operator fun set(key: String, value: V) {
        map[key] = value
    }
    fun containsKey(key: String) = map.containsKey(key)
    fun remove(key: String): V? = map.remove(key)
    fun clear() = map.clear()
    val size: Int get() = map.size

    fun keys(): List<String> {
        val (indices, others) = map.keys.partition { isIntegerKey(it) }
        return if (indices.isEmpty()) others else indices.sortedBy { it.toLong() } + others
    }

    fun values(): List<V> = keys().map { map.getValue(it) }

    private fun isIntegerKey(key: String): Boolean = key.isNotEmpty() &&
        key.length <= MAX_INDEX_DIGITS && key.all { it in '0'..'9' } && (key == "0" || key[0] != '0') &&
        key.toLong() < MAX_ARRAY_LENGTH
}

internal const val BYTE_MASK = 0xff
internal const val MS_PER_SECOND = 1000
private const val MAX_INDEX_DIGITS = 10
private const val MAX_ARRAY_LENGTH = 4294967295L
private const val DECIMAL_RADIX = 10
private const val HEX_RADIX = 16
