package io.github.valtechmobility.knotengruen.acceptance.steps

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.deepEquals

/** Step pattern part: a quoted string, captured without the quotes. */
const val Q = "\"([^\"]*)\""

/** Parses strict JSON. */
fun json(text: String): KgValue = KgJson.parse(text.trim())

fun jsonObject(text: String): KgObject = json(text) as? KgObject ?: throw AssertionError("not a JSON object: $text")

/** `value` as JSON text for messages (non-JSON values via their Kotlin representation). */
fun show(value: KgValue): String = KgJson.stringifyOrNull(value) ?: value.toString()

fun show(values: List<KgValue>): String = values.joinToString(", ", "[", "]") { show(it) }

/**
 * Splits a list of JSON values written as `1, 2 and 3` or `{"a":1} and {"b":2}` at the top-level separators
 * (`,` and ` and `) and parses each value.
 */
fun jsonList(text: String): List<KgValue> {
    val parts = mutableListOf<String>()
    var depth = 0
    var inString = false
    var escaped = false
    var start = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            escaped -> escaped = false

            inString && c == '\\' -> escaped = true

            c == '"' -> inString = !inString

            inString -> Unit

            c == '{' || c == '[' -> depth++

            c == '}' || c == ']' -> depth--

            depth == 0 && c == ',' -> {
                parts += text.substring(start, i)
                start = i + 1
            }

            depth == 0 && text.startsWith(" and ", i) -> {
                parts += text.substring(start, i)
                start = i + " and ".length
                i = start - 1
            }
        }
        i++
    }
    parts += text.substring(start)
    return parts.map { json(it) }
}

/** `msg.<path>` (Node-RED property expression). */
fun KgValue.at(path: String): KgValue = MessageProperty.get(this, path)

fun KgValue.sameAs(other: KgValue): Boolean = deepEquals(other)

fun KgValue.str(): String = (this as? KgString)?.value ?: throw AssertionError("not a string: ${show(this)}")

/**
 * Normalises a flow written in a scenario like the editor would save it: nodes with `wires` get `x`/`y` if they have
 * none (Node-RED treats nodes without a position as config nodes); without a `tab` node, a tab `t1` is added and every
 * node with `wires` and without `z` is put on it (config nodes stay global).
 */
fun flowsOf(text: String): KgArray {
    val flows = json(text) as? KgArray ?: throw AssertionError("flows must be a JSON array")
    val nodes = flows.items.map { it as? KgObject ?: throw AssertionError("flows must be an array of objects") }
    nodes.filter { it.containsKey("wires") && !it.containsKey("x") }.forEachIndexed { i, node ->
        node["x"] = KgNumber(POSITION_STEP * (i + 1))
        node["y"] = KgNumber(POSITION_STEP)
    }
    if (nodes.none { it["type"] == KgString("tab") }) {
        nodes.filter { it.containsKey("wires") && !it.containsKey("z") }.forEach { it["z"] = KgString("t1") }
        val tab = KgObject().also {
            it["id"] = KgString("t1")
            it["type"] = KgString("tab")
            it["label"] = KgString("Flow 1")
        }
        flows.items.add(0, tab)
    }
    return flows
}

private const val POSITION_STEP = 100.0
