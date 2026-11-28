package io.github.valtechmobility.knotengruen.core.model

/*
 * JS property access (`obj[key]`, `obj[key] = v`, `delete obj[key]`) on [KgValue]s, as needed by
 * get/setObjectProperty. Only own data properties are modelled: array/string/Buffer indices and `length`,
 * and plain object keys. Prototype members (e.g. `toString`) read as undefined; "expando" properties on
 * arrays, Buffers, Dates and opaque host objects are not stored (they are invisible to JSON in JS too).
 */

/** Array indices from here on are not materialised (2^20); JS sparse arrays are not supported. */
private const val MAX_DENSE_INDEX = 1L shl 20

/** JS ToPropertyKey of a normalised path part. */
internal fun KgValue.toPropertyKey(): String = if (this is KgString) value else toJsString()

/** `typeof v === "object" && v !== null` (functions do not exist in the value model). */
internal fun KgValue.isJsObject(): Boolean = when (this) {
    is KgObject, is KgArray, is KgBuffer, is KgDate, is KgOpaque -> true
    else -> false
}

/** The array index denoted by a canonical numeric property key, or null. */
internal fun arrayIndexOf(key: String): Long? {
    if (key.isEmpty() || key.length > MAX_INDEX_DIGITS || !key.all { it in '0'..'9' }) return null
    if (key.length > 1 && key[0] == '0') return null
    return key.toLong().takeIf { it < MAX_ARRAY_LENGTH }
}

private fun checkDense(index: Long): Int {
    if (index >= MAX_DENSE_INDEX) throw UnsupportedFeatureException("sparse array index $index")
    return index.toInt()
}

/** `obj[key]`; reading from null/undefined throws [JsTypeError] with V8's message. */
public fun jsGet(obj: KgValue, key: String): KgValue = jsGet(obj, KgString(key))

/** `obj[part]` with a path part (string or number); reading from null/undefined throws [JsTypeError]. */
public fun jsGet(obj: KgValue, part: KgValue): KgValue {
    val key = part.toPropertyKey()
    return when (obj) {
        KgUndefined, KgNull -> throw JsTypeError("Cannot read properties of ${obj.toJsString()} (reading '$key')")
        is KgObject -> obj[key]
        is KgArray -> indexed(key, obj.size) { obj.items[it] }
        is KgString -> indexed(key, obj.value.length) { KgString(obj.value[it].toString()) }
        is KgBuffer -> indexed(key, obj.bytes.size) { KgNumber((obj.bytes[it].toInt() and BYTE_MASK).toDouble()) }
        else -> KgUndefined
    }
}

private inline fun indexed(key: String, size: Int, element: (Int) -> KgValue): KgValue {
    val index = arrayIndexOf(key)
    return when {
        index != null -> if (index < size) element(index.toInt()) else KgUndefined
        key == "length" -> KgNumber(size.toDouble())
        else -> KgUndefined
    }
}

/**
 * `Object.hasOwn(obj, key)` / `obj.hasOwnProperty(key)` for a non-nullish value: plain object keys, array
 * indices and `length` (holes are represented by [KgUndefined] and are not own), string indices and `length`,
 * Buffer indices.
 */
public fun jsHasOwn(obj: KgValue, key: String): Boolean = when (obj) {
    is KgObject -> obj.containsKey(key)

    is KgArray ->
        key == "length" ||
            arrayIndexOf(key)?.let { it < obj.size && obj.items[it.toInt()] != KgUndefined } == true

    is KgString -> hasIndexOrLength(key, obj.value.length)

    is KgBuffer -> arrayIndexOf(key)?.let { it < obj.bytes.size } == true

    else -> false
}

/**
 * JS `key in obj` for an object value (`typeof obj === "object"`), for the modelled properties: plain object keys,
 * array and Buffer indices below the length (including `undefined` elements) and `length`. Prototype members
 * other than `length` are not modelled; primitives (no `in` in JS) give false.
 */
public fun jsHasProperty(obj: KgValue, key: String): Boolean = when (obj) {
    is KgObject -> obj.containsKey(key)
    is KgArray -> hasIndexOrLength(key, obj.size)
    is KgBuffer -> hasIndexOrLength(key, obj.bytes.size)
    else -> false
}

private fun hasIndexOrLength(key: String, size: Int) = key == "length" || arrayIndexOf(key)?.let { it < size } == true

/**
 * `obj[key] = value` on a JS object; returns what `obj[key]` reads back afterwards
 * (for unmodelled expando properties: the assigned value itself).
 */
internal fun jsAssign(obj: KgValue, part: KgValue, value: KgValue): KgValue {
    val key = part.toPropertyKey()
    val index = arrayIndexOf(key)
    return when (obj) {
        is KgObject -> value.also { obj[key] = value }

        is KgArray -> when {
            index != null -> {
                val i = checkDense(index)
                while (obj.items.size <= i) obj.items.add(KgUndefined)
                obj.items[i] = value
                value
            }

            key == "length" -> setArrayLength(obj, value)

            else -> value
        }

        is KgBuffer -> when {
            index != null -> {
                if (index < obj.bytes.size) obj.bytes[index.toInt()] = toUint8(value.toJsNumber()).toByte()
                jsGet(obj, part)
            }

            key == "length" -> KgNumber(obj.bytes.size.toDouble())

            else -> value
        }

        else -> value
    }
}

private fun setArrayLength(array: KgArray, value: KgValue): KgValue {
    val number = value.toJsNumber()
    val length = number.toLong()
    if (number != length.toDouble() || length < 0 || length > MAX_ARRAY_LENGTH) {
        throw JsRangeError("Invalid array length")
    }
    val size = checkDense(length)
    while (array.items.size > size) array.items.removeAt(array.items.size - 1)
    while (array.items.size < size) array.items.add(KgUndefined)
    return KgNumber(number)
}

private fun toUint8(number: Double): Int =
    if (number.isNaN() || number.isInfinite()) 0 else (number.toLong() and BYTE_MASK.toLong()).toInt()

/** `delete obj[key]` (sloppy mode: non-deletable properties are silently kept). */
internal fun jsDelete(obj: KgValue, part: KgValue) {
    val key = part.toPropertyKey()
    when (obj) {
        is KgObject -> obj.remove(key)
        is KgArray -> arrayIndexOf(key)?.let { if (it < obj.size) obj.items[it.toInt()] = KgUndefined }
        else -> Unit
    }
}

/** `array.splice(start, 1)`. */
internal fun jsSpliceOne(array: KgArray, start: Double) {
    val size = array.size
    val relative = if (start.isNaN()) 0.0 else kotlin.math.truncate(start)
    val actual = if (relative < 0) maxOf(size + relative, 0.0) else minOf(relative, size.toDouble())
    if (actual < size) array.items.removeAt(actual.toInt())
}

/** Number of decimal digits of the largest array index (2^32 - 2). */
internal const val MAX_INDEX_DIGITS = 10

/** JS array length limit (2^32 - 1); valid indices are below it. */
internal const val MAX_ARRAY_LENGTH = 4294967295L
internal const val BYTE_MASK = 0xff
