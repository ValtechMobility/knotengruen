// detekt: port of Node-RED util.js (compareObjects, generateId, ...); numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "MagicNumber", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.model

import kotlin.random.Random

/** A JS `TypeError` raised by property access (message identical to V8's). */
public class JsTypeError(message: String) : Exception(message)

/** A JS `RangeError` (e.g. assigning an invalid array `length`). */
public class JsRangeError(message: String) : Exception(message)

/** Result of [KgUtil.parseContextStore]: [store] is null when the key has no `#:(store)::` prefix. */
public data class ContextStoreKey(val store: String?, val key: String)

/**
 * Pure functions of Node-RED's `@node-red/util` util.js (5.0.8), see docs/project/node-red-runtime-reference.md §3.
 * [MessageProperty] is the node-facing facade for the property-expression functions.
 */
public object KgUtil {
    /** `generateId()`: 16 lowercase hex characters. */
    public fun generateId(): String = buildString(16) {
        repeat(8) { append(Random.nextInt(256).toString(16).padStart(2, '0')) }
    }

    /** `ensureString(o)`: Buffer → UTF-8 text, objects (and null) → JSON, other values → `""+o`. */
    public fun ensureString(o: KgValue): String = when (o) {
        is KgBuffer -> o.bytes.decodeToString()
        is KgString -> o.value
        else -> if (o == KgNull || o.isJsObject()) KgJson.stringify(o) else o.toJsString()
    }

    /** `ensureBuffer(o)`: Buffers are returned as is, everything else is converted like [ensureString]. */
    public fun ensureBuffer(o: KgValue): KgBuffer = o as? KgBuffer ?: KgBuffer(jsUtf8Encode(ensureString(o)))

    /**
     * `cloneMessage(msg)`: deep clone, keeping `msg.req`/`msg.res` by reference. As in Node-RED, req/res are
     * moved to the end of the key order of both messages, and a falsy req/res is removed from the original.
     */
    public fun cloneMessage(msg: KgValue): KgValue {
        if (msg == KgUndefined || msg == KgNull) return msg
        if (msg !is KgObject) return msg.deepClone()
        val req = msg["req"]
        val res = msg["res"]
        msg.remove("req")
        msg.remove("res")
        val m = msg.deepClone() as KgObject
        if (req.isTruthy()) {
            m["req"] = req
            msg["req"] = req
        }
        if (res.isTruthy()) {
            m["res"] = res
            msg["res"] = res
        }
        return m
    }

    /** `compareObjects(a, b)`: deep equality with Node-RED's quirks (NaN ≠ NaN, Dates have no own keys). */
    public fun compareObjects(obj1: KgValue, obj2: KgValue): Boolean {
        if (obj1.strictEquals(obj2)) return true
        if (obj1.isNullish() || obj2.isNullish()) return false
        if ((obj1 is KgArray) != (obj2 is KgArray)) return false
        if (obj1 is KgArray && obj2 is KgArray) {
            return obj1.size == obj2.size && obj1.items.indices.all { compareObjects(obj1.items[it], obj2.items[it]) }
        }
        if ((obj1 is KgBuffer) != (obj2 is KgBuffer)) return false
        if (obj1 is KgBuffer && obj2 is KgBuffer) return obj1.bytes.contentEquals(obj2.bytes)
        if (!obj1.isJsObject() || !obj2.isJsObject()) return false
        if (obj1 is KgOpaque && obj2 is KgOpaque) return obj1.value == obj2.value
        val keys1 = (obj1 as? KgObject)?.keys().orEmpty()
        val keys2 = (obj2 as? KgObject)?.keys().orEmpty()
        if (keys1.size != keys2.size) return false
        return keys1.all { compareObjects(jsGet(obj1, KgString(it)), jsGet(obj2, KgString(it))) }
    }

    /** `parseContextStore(key)`: splits `#:(store)::key` (regex `/^#:\((\S+?)\)::(.*)$/`). */
    public fun parseContextStore(key: String): ContextStoreKey {
        if (key.startsWith("#:(")) {
            var p = 3
            while (p < key.length && !isJsWhitespace(key[p])) {
                if (p > 3 && key.startsWith(")::", p)) {
                    val rest = key.substring(p + 3)
                    // `.` does not match line terminators, and a longer store would keep the same tail.
                    return if (rest.any(::isJsLineTerminator)) {
                        ContextStoreKey(null, key)
                    } else {
                        ContextStoreKey(key.substring(3, p), rest)
                    }
                }
                p++
            }
        }
        return ContextStoreKey(null, key)
    }

    /** `normaliseNodeTypeName(name)`: `"http request"` → `"httpRequest"`. */
    public fun normaliseNodeTypeName(name: String): String {
        var result = buildString {
            name.forEach { append(if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9') it else ' ') }
        }.trim(' ')
        result = result.replace(Regex(" +"), " ")
        result = Regex(" .").replace(result) { it.value[1].uppercase() }
        return if (result.isEmpty()) result else result[0].lowercase() + result.substring(1)
    }

    /**
     * `normalisePropertyExpression(str, msg)`: JS-shaped parts ([KgString] keys, [KgNumber] indices). A `[msg.x]`
     * reference becomes the referenced value when [msg] is truthy, otherwise a nested [KgArray] of parts.
     * @throws InvalidExpressionException with Node-RED's message for invalid expressions.
     */
    public fun normalisePropertyExpression(str: String, msg: KgValue? = null): List<KgValue> =
        parsePropertyExpression(str, msg)

    /** `normalisePropertyExpression(str, msg, true)`: canonical form such as `a["b"][0]`. */
    public fun normalisePropertyExpressionToString(str: String, msg: KgValue? = null): String =
        propertyPartsToString(parsePropertyExpression(str, msg))

    /** `getMessageProperty(msg, expr)`: strips a leading `msg.` and delegates to [getObjectProperty]. */
    public fun getMessageProperty(msg: KgValue, expr: String): KgValue =
        getObjectProperty(msg, if (expr.startsWith("msg.")) expr.substring(4) else expr)

    /**
     * `getObjectProperty(obj, expr)`: a missing leaf gives [KgUndefined]; a missing parent throws [JsTypeError]
     * (`Cannot read properties of undefined (reading 'x')`).
     */
    public fun getObjectProperty(obj: KgValue, expr: String): KgValue =
        normalisePropertyExpression(expr, obj).fold(obj) { current, key -> jsGet(current, key) }

    /** `setMessageProperty(msg, prop, value, createMissing)`: strips a leading `msg.`. */
    public fun setMessageProperty(
        msg: KgValue,
        prop: String,
        value: KgValue,
        createMissing: Boolean = value != KgUndefined,
    ): Boolean = setObjectProperty(msg, if (prop.startsWith("msg.")) prop.substring(4) else prop, value, createMissing)

    /**
     * `setObjectProperty(obj, prop, value, createMissing)`. [KgUndefined] deletes (array index: splice).
     * Missing parents are created as `{}` or `[]` depending on the next part when [createMissing].
     * Returns false if the path cannot be set; only throws for invalid expressions.
     */
    public fun setObjectProperty(
        obj: KgValue,
        prop: String,
        value: KgValue,
        createMissing: Boolean = value != KgUndefined,
    ): Boolean {
        val parts = normalisePropertyExpression(prop, obj)
        val length = parts.size
        var current = obj
        for (i in 0 until length - 1) {
            if (!current.isJsObject()) return false
            val key = parts[i]
            if (key is KgString || (key is KgNumber && current !is KgArray)) {
                if (jsHasOwn(current, key.toPropertyKey())) {
                    val child = jsGet(current, key)
                    if (!child.isJsObject()) return false
                    current = child
                } else if (createMissing) {
                    current = jsAssign(current, key, if (parts[i + 1] is KgString) KgObject() else KgArray())
                } else {
                    return false
                }
            } else if (key is KgNumber) {
                val child = jsGet(current, key)
                if (child == KgUndefined) {
                    if (!createMissing) return false
                    current = jsAssign(current, key, if (parts[i + 1] is KgString) KgObject() else KgArray())
                } else {
                    current = child
                }
            }
        }
        if (!current.isJsObject()) return false
        val key = parts[length - 1]
        if (value == KgUndefined) {
            if (key is KgNumber && current is KgArray) jsSpliceOne(current, key.value) else jsDelete(current, key)
        } else {
            jsAssign(current, key, value)
        }
        return true
    }
}

private fun KgValue.isNullish() = this == KgNull || this == KgUndefined

private fun isJsLineTerminator(c: Char) = c == '\n' || c == '\r' || c == '\u2028' || c == '\u2029'

/** JS `\s` (WhiteSpace and LineTerminator). */
private fun isJsWhitespace(c: Char) = when (c) {
    '\t', '\u000B', '\u000C', ' ', '\u00A0', '\uFEFF', '\u1680', '\u202F', '\u205F', '\u3000' -> true
    in '\u2000'..'\u200A' -> true
    else -> isJsLineTerminator(c)
}

/** UTF-8 encoding like Node's `Buffer.from(string)`: lone surrogates become U+FFFD. */
internal fun jsUtf8Encode(s: String): ByteArray {
    val out = ArrayList<Byte>(s.length)
    fun put(b: Int) = out.add(b.toByte())
    var i = 0
    while (i < s.length) {
        var cp = s[i].code
        if (cp in 0xD800..0xDBFF && i + 1 < s.length && s[i + 1].code in 0xDC00..0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) shl 10) + (s[i + 1].code - 0xDC00)
            i++
        } else if (cp in 0xD800..0xDFFF) {
            cp = 0xFFFD
        }
        when {
            cp < 0x80 -> put(cp)

            cp < 0x800 -> {
                put(0xC0 or (cp shr 6))
                put(0x80 or (cp and 0x3F))
            }

            cp < 0x10000 -> {
                put(0xE0 or (cp shr 12))
                put(0x80 or ((cp shr 6) and 0x3F))
                put(0x80 or (cp and 0x3F))
            }

            else -> {
                put(0xF0 or (cp shr 18))
                put(0x80 or ((cp shr 12) and 0x3F))
                put(0x80 or ((cp shr 6) and 0x3F))
                put(0x80 or (cp and 0x3F))
            }
        }
        i++
    }
    return out.toByteArray()
}
