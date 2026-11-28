// detekt: port of the hash-sum npm module; numbers and control flow mirror the upstream code
@file:Suppress("MagicNumber")

package io.github.valtechmobility.knotengruen.nodes.network.http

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
import io.github.valtechmobility.knotengruen.core.model.formatJsNumber
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.toJsString

/** Port of the `hash-sum` npm module (used for the `x-node-red-request-node` header). */
internal object HashSum {
    fun sum(value: KgValue): String = foldValue(0L, value, "", mutableListOf()).toString(16).padStart(8, '0')

    /** JS: `hash = ((hash << 5) - hash) + chr; hash |= 0` per char, then `hash < 0 ? hash * -2 : hash`. */
    private fun fold(input: Long, text: String): Long {
        if (text.isEmpty()) return input
        var hash = input
        for (c in text) {
            hash = ((hash.toInt() shl 5).toLong() - hash + c.code).toInt().toLong()
        }
        return if (hash < 0) hash * -2 else hash
    }

    private fun foldObject(hash: Long, o: KgValue, seen: MutableList<KgValue>): Long =
        keysOf(o).sorted().fold(hash) { h, key -> foldValue(h, propertyOf(o, key), key, seen) }

    private fun foldValue(input: Long, value: KgValue, key: String, seen: MutableList<KgValue>): Long {
        val hash = fold(fold(fold(input, key), objectToString(value)), value.jsTypeOf())
        if (value == KgNull) return fold(hash, "null")
        if (value == KgUndefined) return fold(hash, "undefined")
        if (value.jsTypeOf() == "object") {
            if (seen.any { it === value }) return fold(hash, "[Circular]$key")
            seen.add(value)
            val objHash = foldObject(hash, value, seen)
            return fold(objHash, valueOfString(value))
        }
        return fold(hash, value.toJsString())
    }

    /** `Object.prototype.toString.call(value)`. */
    private fun objectToString(value: KgValue): String = when (value) {
        KgUndefined -> "[object Undefined]"
        KgNull -> "[object Null]"
        is KgBool -> "[object Boolean]"
        is KgNumber -> "[object Number]"
        is KgString -> "[object String]"
        is KgArray -> "[object Array]"
        is KgBuffer -> "[object Uint8Array]"
        is KgDate -> "[object Date]"
        is KgObject, is KgOpaque -> "[object Object]"
    }

    /** `String(value.valueOf())`. */
    private fun valueOfString(value: KgValue): String = when (value) {
        is KgDate -> formatJsNumber(value.epochMillis)
        else -> value.toJsString()
    }

    private fun keysOf(o: KgValue): List<String> = when (o) {
        is KgObject -> o.keys()
        is KgArray -> o.items.indices.map { it.toString() }
        is KgBuffer -> o.bytes.indices.map { it.toString() }
        else -> emptyList()
    }

    private fun propertyOf(o: KgValue, key: String): KgValue = when (o) {
        is KgObject -> o[key]
        is KgArray -> o[key.toInt()]
        is KgBuffer -> KgNumber((o.bytes[key.toInt()].toInt() and 0xff).toDouble())
        else -> KgUndefined
    }
}
