// detekt: JSON.stringify/parse semantics: escape code points from the spec;
// numbers and control flow mirror the upstream code
@file:Suppress("CyclomaticComplexMethod", "MagicNumber")

package io.github.valtechmobility.knotengruen.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

public class KgJsonException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** `JSON.parse` / `JSON.stringify` with Node.js semantics for [KgValue]. */
public object KgJson {
    public fun parse(text: String): KgValue {
        checkControlCharacters(text)
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw KgJsonException(e.message ?: "Invalid JSON", e)
        } catch (e: IllegalArgumentException) {
            throw KgJsonException(e.message ?: "Invalid JSON", e)
        }
        checkLiterals(element)
        return fromJsonElement(element)
    }

    /** JSON grammar of a number; kotlinx-serialization also accepts other unquoted literals (`01`, `1.`, `tru`). */
    private val jsonNumber = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    /** Raw control characters inside string literals (kotlinx-serialization accepts them, `JSON.parse` does not). */
    private fun checkControlCharacters(text: String) {
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                !inString -> if (c == '"') inString = true
                c == '\\' -> i++
                c == '"' -> inString = false
                c < ' ' -> throw KgJsonException("Bad control character in string literal at offset $i")
            }
            i++
        }
    }

    /** Rejects unquoted literals that `JSON.parse` rejects. */
    private fun checkLiterals(element: JsonElement) {
        when (element) {
            is JsonObject -> element.values.forEach { checkLiterals(it) }

            is JsonArray -> element.forEach { checkLiterals(it) }

            JsonNull -> Unit

            is JsonPrimitive -> if (!element.isString && element.content != "true" && element.content != "false" &&
                !jsonNumber.matches(element.content)
            ) {
                throw KgJsonException("Unexpected JSON token: invalid literal '${element.content}'")
            }
        }
    }

    public fun fromJsonElement(element: JsonElement): KgValue = when (element) {
        JsonNull -> KgNull

        is JsonPrimitive -> when {
            element.isString -> KgString(element.content)
            element.content == "true" -> KgBool(true)
            element.content == "false" -> KgBool(false)
            else -> KgNumber(element.content.toDouble())
        }

        is JsonArray -> KgArray(element.mapTo(ArrayList(element.size)) { fromJsonElement(it) })

        is JsonObject -> KgObject().also { o -> element.forEach { (k, v) -> o[k] = fromJsonElement(v) } }
    }

    /** `JSON.stringify(value, null, indent)`; throws if the result would be `undefined`. */
    public fun stringify(value: KgValue, indent: Int = 0): String =
        stringifyOrNull(value, indent) ?: throw IllegalArgumentException("value is not JSON-serialisable: $value")

    /** Like [stringify] but returns null where JS returns `undefined`. */
    public fun stringifyOrNull(value: KgValue, indent: Int = 0): String? {
        if (value == KgUndefined) return null
        return StringBuilder().also { write(it, value, " ".repeat(indent), "") }.toString()
    }

    private fun write(out: StringBuilder, value: KgValue, gap: String, current: String) {
        when (value) {
            KgUndefined, KgNull -> out.append("null")

            is KgBool -> out.append(value.value)

            is KgNumber -> out.append(if (value.value.isFinite()) formatJsNumber(value.value) else "null")

            is KgString -> quote(out, value.value)

            is KgDate -> quote(out, formatIsoDate(value.epochMillis))

            is KgBuffer -> write(out, bufferToJson(value), gap, current)

            is KgOpaque -> out.append("{}")

            is KgArray -> writeContainer(out, '[', ']', value.items.map { null to it }, gap, current)

            is KgObject -> writeContainer(
                out,
                '{',
                '}',
                value.entries().filter { it.second != KgUndefined },
                gap,
                current
            )
        }
    }

    private fun writeContainer(
        out: StringBuilder,
        open: Char,
        close: Char,
        members: List<Pair<String?, KgValue>>,
        gap: String,
        current: String,
    ) {
        if (members.isEmpty()) {
            out.append(open).append(close)
            return
        }
        val inner = current + gap
        out.append(open)
        members.forEachIndexed { i, (key, v) ->
            if (i > 0) out.append(',')
            if (gap.isNotEmpty()) out.append('\n').append(inner)
            if (key != null) {
                quote(out, key)
                out.append(if (gap.isNotEmpty()) ": " else ":")
            }
            write(out, v, gap, inner)
        }
        if (gap.isNotEmpty()) out.append('\n').append(current)
        out.append(close)
    }

    private fun bufferToJson(buffer: KgBuffer) = KgObject().apply {
        this["type"] = KgString("Buffer")
        this["data"] =
            KgArray(buffer.bytes.mapTo(ArrayList(buffer.bytes.size)) { KgNumber((it.toInt() and 0xff).toDouble()) })
    }

    private fun quote(out: StringBuilder, s: String) {
        out.append('"')
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> out.append("\\\"")

                c == '\\' -> out.append("\\\\")

                c == '\b' -> out.append("\\b")

                c == '\u000C' -> out.append("\\f")

                c == '\n' -> out.append("\\n")

                c == '\r' -> out.append("\\r")

                c == '\t' -> out.append("\\t")

                c < ' ' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))

                c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                    out.append(c).append(s[i + 1])
                    i++
                }

                c.isSurrogate() -> out.append("\\u").append(c.code.toString(16))

                else -> out.append(c)
            }
            i++
        }
        out.append('"')
    }
}

/**
 * This value as a kotlinx-serialization [JsonElement], mapped like [KgJson.stringify] (`JSON.stringify`):
 * object properties that are [KgUndefined] are left out, [KgUndefined] in arrays and NaN/±Infinity become [JsonNull],
 * a [KgBuffer] becomes `{"type":"Buffer","data":[…]}`, a [KgDate] its ISO string (`toISOString()`), a [KgOpaque]
 * (host objects, errors, functions) an empty object `{}`. Numbers carry the text `JSON.stringify` writes (`5`, not
 * `5.0`; `1e+21`). Unlike [KgJson.stringify], a top-level [KgUndefined] gives [JsonNull] instead of failing.
 * The result is a copy; [toKgValue] converts back (lossy for the values above, like `JSON.parse(JSON.stringify(v))`).
 */
public fun KgValue.toJsonElement(): JsonElement = when (this) {
    KgUndefined, KgNull -> JsonNull

    is KgBool -> JsonPrimitive(value)

    is KgNumber -> if (value.isFinite()) jsonNumber(value) else JsonNull

    is KgString -> JsonPrimitive(value)

    is KgDate -> JsonPrimitive(formatIsoDate(epochMillis))

    is KgBuffer -> JsonObject(
        mapOf(
            "type" to JsonPrimitive("Buffer"),
            "data" to JsonArray(bytes.map { JsonPrimitive(it.toInt() and BYTE_MASK) })
        )
    )

    is KgOpaque -> JsonObject(emptyMap())

    is KgArray -> JsonArray(items.map { it.toJsonElement() })

    is KgObject -> JsonObject(
        entries().filter { it.second != KgUndefined }.associateTo(LinkedHashMap()) { (k, v) -> k to v.toJsonElement() }
    )
}

/**
 * This JSON element as a [KgValue], like `JSON.parse` (same as [KgJson.fromJsonElement]): numbers become
 * [KgNumber] doubles, objects [KgObject] (JS key order), `{"type":"Buffer",…}` objects stay objects.
 */
public fun JsonElement.toKgValue(): KgValue = KgJson.fromJsonElement(this)

/** The JSON number with the text `JSON.stringify` writes ([formatJsNumber]); [value] is finite. */
@OptIn(ExperimentalSerializationApi::class)
private fun jsonNumber(value: Double): JsonPrimitive = JsonUnquotedLiteral(formatJsNumber(value))
