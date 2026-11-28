// detekt: port of Node-RED 15-change.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsRegExp
import io.github.valtechmobility.knotengruen.core.model.JsSyntaxError
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.strictEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CancellationException

/**
 * The `change` node (Node-RED 5.0.8 `15-change.js`): set, change, delete and move message and context properties.
 *
 * Quirks reproduced from Node-RED (docs/project/DECISIONS.md D10): a failing rule (e.g. a missing parent property) is
 * skipped and the message passes on; a `change` rule on flow/global context whose current value does not match drops
 * the message without calling `done`; an unsupported `from` value type is reported and the rule still runs.
 */
public class ChangeNode(env: NodeEnv) : KgNode(env) {
    /** A rule after Node-RED's constructor migration (`rules[i]` in JS). */
    internal class Rule(
        val t: KgValue,
        val p: KgValue,
        val pt: String,
        var to: KgValue,
        val tot: String,
        val from: KgValue = KgUndefined,
        val fromt: String = "str",
        val fromRE: JsRegExp? = null,
        val dc: Boolean = false,
    )

    internal val rules: List<Rule>
    private val valid: Boolean
    private var envResolved = false

    init {
        var ok = true
        val configured = config["rules"]
        val ruleObjects = if (configured.isTruthy()) {
            (configured as? KgArray)?.items?.map { it as? KgObject ?: KgObject() } ?: emptyList()
        } else {
            listOf(legacyRule())
        }
        rules = ruleObjects.map { r ->
            val t = r["t"]
            val pt = r["pt"].takeIf { it.isTruthy() }?.toJsString() ?: "msg"
            var fromt = r["fromt"].takeIf { it.isTruthy() }?.toJsString()
            if (t == KgString("change") && r["re"].isTruthy()) fromt = "re"
            var to = r["to"]
            var tot = r["tot"].takeIf { it.isTruthy() }?.toJsString()
            if (t == KgString("set") && tot == null && jsIndexOf(to, "msg.") == 0) {
                to = KgString((to as KgString).value.substring(MSG_PREFIX.length))
                tot = "msg"
            }
            tot = tot ?: "str"
            fromt = fromt ?: "str"
            val from = r["from"]
            var fromRE: JsRegExp? = null
            if (t == KgString("change") && fromt != "msg" && fromt != "flow" && fromt != "global") {
                val source = if (fromt ==
                    "re"
                ) {
                    from.toJsString()
                } else {
                    JsRegExp.escapeLiteral(stringReceiver(from, "replace"))
                }
                try {
                    fromRE = JsRegExp.compile(source, "g")
                } catch (e: JsSyntaxError) {
                    ok = false
                    error(red.t("change.errors.invalid-from", mapOf("error" to e.message)))
                }
            }
            when (tot) {
                "num" -> to = KgNumber(to.toJsNumber())

                "json", "bin" -> try {
                    KgJson.parse(to.toJsString())
                } catch (ignored: Exception) {
                    ok = false
                    error(red.t("change.errors.invalid-json"))
                }

                "bool" -> to = KgBool(to.toJsString().equals("true", ignoreCase = true))

                "jsonata" -> {
                    ok = false
                    error(UnsupportedFeatureException("jsonata"))
                }
            }
            Rule(t, r["p"], pt, to, tot, from, fromt, fromRE, r["dc"].isTruthy())
        }
        valid = ok
    }

    /** The single rule of the pre-0.18 format (`action`, `property`, `from`, `to`, `reg`). */
    private fun legacyRule(): KgObject {
        val rule = KgObject()
        val action = config["action"]
        rule["t"] = if (action == KgString("replace")) KgString("set") else action
        rule["p"] = config["property"].takeIf { it.isTruthy() } ?: KgString("")
        val orEmpty = { key: String -> config[key].takeIf { it.isTruthy() } ?: KgString("") }
        when (rule["t"]) {
            KgString("set"), KgString("move") -> rule["to"] = orEmpty("to")

            KgString("change") -> {
                rule["from"] = orEmpty("from")
                rule["to"] = orEmpty("to")
                val reg = config["reg"]
                rule["re"] = if (reg == KgNull) KgBool(true) else reg
            }

            else -> Unit
        }
        return rule
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (!valid) return
        if (!envResolved) {
            rules.filter { it.tot == "env" }.forEach { it.to = red.util.evaluateNodeProperty(it.to, "env", this, null) }
            envResolved = true
        }
        var current: KgObject? = msg
        for (rule in rules) {
            current = if (rule.t == KgString("move")) move(current!!, rule) else applyRule(current!!, rule)
            if (current == null) return
        }
        send(current!!)
        done()
    }

    private suspend fun move(msg: KgObject, r: Rule): KgObject? {
        val p = r.p.toJsString()
        val to = r.to.toJsString()
        return if (r.tot != r.pt || (p.contains(to) && p != to)) {
            applyRule(msg, Rule(KgString("set"), r.to, r.tot, r.p, r.pt))
                ?.let { applyRule(it, Rule(KgString("delete"), r.p, r.pt, KgUndefined, "str")) }
        } else { // 2 step move if we are moving from a child
            val temp = KgString("_temp_move")
            applyRule(msg, Rule(KgString("set"), temp, r.tot, r.p, r.pt))
                ?.let { applyRule(it, Rule(KgString("delete"), r.p, r.pt, KgUndefined, "str")) }
                ?.let { applyRule(it, Rule(KgString("set"), r.to, r.tot, temp, r.pt)) }
                ?.let { applyRule(it, Rule(KgString("delete"), temp, r.pt, KgUndefined, "str")) }
        }
    }

    private class FromParts(val type: String?, val value: KgValue, val re: JsRegExp?)

    /** Applies one rule; returns the message to continue with, or null if Node-RED would drop it. */
    private suspend fun applyRule(msg: KgObject, rule: Rule): KgObject? = try {
        var value = getToValue(msg, rule)
        if (rule.dc) value = KgUtil.cloneMessage(value)
        val from = getFromValue(msg, rule)
        when {
            from == null -> null

            rule.pt == "msg" -> {
                applyToMessage(msg, rule, value, from)
                msg
            }

            rule.pt == "flow" || rule.pt == "global" -> applyToContext(msg, rule, value, from)

            else -> null
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: UnsupportedFeatureException) {
        throw e
    } catch (ignored: Exception) {
        msg // This is an okay error
    }

    private suspend fun getToValue(msg: KgObject, rule: Rule): KgValue = when (rule.tot) {
        "json" -> KgJson.parse(rule.to.toJsString())

        "bin" -> bufferFrom(KgJson.parse(rule.to.toJsString()))

        "msg" -> MessageProperty.get(msg, stringReceiver(rule.to, "indexOf"))

        "flow", "global" -> try {
            red.util.evaluateNodeProperty(rule.to, rule.tot, this, msg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnsupportedFeatureException) {
            throw e
        } catch (ignored: Exception) {
            KgUndefined
        }

        "date" -> red.util.evaluateNodeProperty(rule.to, rule.tot, this, null)

        else -> rule.to
    }

    /** Returns null if an error was reported and the message is dropped. */
    private suspend fun getFromValue(msg: KgObject, rule: Rule): FromParts? {
        if (rule.t != KgString("change")) return FromParts(null, KgUndefined, null)
        return when (rule.fromt) {
            "msg" -> fromValueType(msg, MessageProperty.get(msg, stringReceiver(rule.from, "indexOf")))

            "flow", "global" -> {
                val key = contextKey(stringReceiver(rule.from, "match"), msg, "[msg.")
                val value = try {
                    scope(rule.fromt).get(key.key, key.store)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error(e, msg)
                    return null
                }
                fromValueType(msg, value)
            }

            else -> FromParts(rule.fromt, rule.from, rule.fromRE)
        }
    }

    private fun fromValueType(msg: KgObject, value: KgValue): FromParts = when (value) {
        is KgNumber -> FromParts("num", value, null)

        is KgBool -> FromParts("bool", value, null)

        is KgString -> FromParts("str", value, JsRegExp.compile(JsRegExp.escapeLiteral(value.value), "g"))

        else -> regExpSourceOf(value)?.let { FromParts("re", value, JsRegExp.compile(it)) } ?: run {
            // Node-RED reports the error and then (double callback) still applies the rule without a from type.
            error(
                Exception(
                    red.t("change.errors.invalid-from", mapOf("error" to "unsupported type: " + value.jsTypeOf()))
                ),
                msg
            )
            FromParts(null, value, null)
        }
    }

    private fun applyToMessage(msg: KgObject, rule: Rule, value: KgValue, from: FromParts) {
        val property = stringReceiver(rule.p, "indexOf")
        try {
            when (rule.t) {
                KgString("delete") -> MessageProperty.set(msg, property, KgUndefined)

                KgString("set") -> if (!MessageProperty.set(msg, property, value)) {
                    warn(red.t("change.errors.no-override", mapOf("property" to property)))
                }

                KgString("change") -> when (val current = MessageProperty.get(msg, property)) {
                    is KgString -> if (from.type in EXACT_TYPES && current.strictEquals(from.value)) {
                        // str representation of exact from number/boolean - only replace if they match exactly
                        MessageProperty.set(msg, property, value)
                    } else {
                        val replaced = replace(current.value, from.re, value)
                        // If the target type is boolean and the result is "true"/"false", use the boolean value
                        val result = if (rule.tot == "bool" &&
                            replaced == value.toJsString()
                        ) {
                            value
                        } else {
                            KgString(replaced)
                        }
                        MessageProperty.set(msg, property, result)
                    }

                    is KgNumber -> if (from.type == "num" && current.value == from.value.toJsNumber()) {
                        MessageProperty.set(msg, property, value)
                    }

                    is KgBool -> if (from.type == "bool" &&
                        KgString(current.value.toString()).strictEquals(from.value)
                    ) {
                        MessageProperty.set(msg, property, value)
                    }

                    else -> Unit
                }

                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Returns null where Node-RED never calls back (message dropped) or reports a context error. */
    private suspend fun applyToContext(msg: KgObject, rule: Rule, value: KgValue, from: FromParts): KgObject? {
        val key = contextKey(stringReceiver(rule.p, "match"), msg, "[msg")
        val target = scope(rule.pt)
        suspend fun set(v: KgValue): KgObject? = try {
            target.set(key.key, v, key.store)
            msg
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error(e, msg)
            null
        }
        return when (rule.t) {
            KgString("delete") -> set(KgUndefined)

            KgString("set") -> set(value)

            KgString("change") -> {
                val current = try {
                    target.get(key.key, key.store)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error(e, msg)
                    return null
                }
                when {
                    current is KgString ->
                        if (from.type in EXACT_TYPES && current.strictEquals(from.value)) {
                            set(value)
                        } else {
                            set(KgString(replace(current.value, from.re, value)))
                        }

                    current is KgNumber && from.type == "num" ->
                        if (current.value == from.value.toJsNumber()) set(value) else null

                    current is KgBool && from.type == "bool" ->
                        if (KgString(current.value.toString()).strictEquals(from.value)) set(value) else null

                    else -> null
                }
            }

            else -> null
        }
    }

    private fun scope(type: String): ContextScope = if (type == "flow") context.flow else context.global

    /** `parseContextStore` plus resolution of nested `[msg.x]` references when the key contains [marker]. */
    private fun contextKey(property: String, msg: KgObject, marker: String): ContextKey {
        val parsed = KgUtil.parseContextStore(property)
        val key = if (parsed.key.contains(marker)) MessageProperty.normaliseToString(parsed.key, msg) else parsed.key
        return ContextKey(key, parsed.store)
    }

    private class ContextKey(val key: String, val store: String?)

    /** JS `current.replace(fromRE, value)`; without a RegExp the pattern is the string "undefined". */
    private fun replace(current: String, re: JsRegExp?, value: KgValue): String =
        (re ?: UNDEFINED_PATTERN).replace(current, value.toJsString())

    /** A string used as the receiver of a JS string method; other values throw like V8. */
    private fun stringReceiver(value: KgValue, method: String): String = when (value) {
        is KgString -> value.value
        KgUndefined, KgNull -> throw JsTypeError("Cannot read properties of ${value.toJsString()} (reading '$method')")
        else -> throw JsTypeError("rule.$method is not a function")
    }

    private fun jsIndexOf(value: KgValue, search: String): Int = stringReceiver(value, "indexOf").indexOf(search)

    public companion object {
        private val EXACT_TYPES = setOf("num", "bool", "str")
        private val UNDEFINED_PATTERN = JsRegExp.compile("undefined")

        /** Node.js `Buffer.from(value)` for parsed JSON values. */
        internal fun bufferFrom(value: KgValue): KgBuffer = when (value) {
            is KgArray -> KgBuffer(ByteArray(value.size) { toUint8(value[it].toJsNumber()) })

            is KgString -> KgBuffer(value.value.encodeToByteArray())

            is KgObject -> {
                val data = value["data"]
                if (value["type"] == KgString("Buffer") && data is KgArray) {
                    bufferFrom(data)
                } else {
                    throw JsTypeError(
                        "The first argument must be of type string or an instance of Buffer, ArrayBuffer, or Array or" +
                            " an Array-like Object."
                    )
                }
            }

            else -> throw JsTypeError(
                "The first argument must be of type string or an instance of Buffer, ArrayBuffer, or Array or" +
                    " an Array-like Object."
            )
        }

        private fun toUint8(n: Double): Byte = if (n.isNaN() || n.isInfinite()) 0 else n.toLong().toByte()

        public val type: NodeType = NodeType("change", "node-red/change") { ChangeNode(it) }
    }
}

private const val MSG_PREFIX = "msg."
