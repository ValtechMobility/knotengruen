// detekt: port of Node-RED 10-switch.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.function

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
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsHasOwn
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.looseEquals
import io.github.valtechmobility.knotengruen.core.model.strictEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.yield

/**
 * The `switch` node (Node-RED 5.0.8 `10-switch.js`): routes messages by rules, optionally recreating message
 * sequences (`repair`). Like Node-RED it is a legacy 1-arg input handler that sends with `node.send` and never
 * calls `done` (docs/project/DECISIONS.md D10). Messages are processed strictly one after another.
 */
public class SwitchNode(env: NodeEnv) : KgNode(env) {
    internal class Rule(
        val t: String,
        val v: KgValue,
        val vt: String,
        val v2: KgValue,
        val v2t: String?,
        val case: Boolean,
    )

    internal val rules: List<Rule>
    private val property: KgValue = config["property"]
    private val propertyType: String = config["propertyType"].takeIf { it.isTruthy() }?.toJsString() ?: "msg"
    internal val checkall: KgValue = config["checkall"].takeIf { it.isTruthy() } ?: KgString("true")
    private var previousValue: KgValue = KgNull
    private val repair = config["repair"].isTruthy()
    private val needsCount: Boolean
    private val valid: Boolean

    init {
        val ruleConfigs = (config["rules"] as? KgArray)?.items?.map { it as? KgObject ?: KgObject() } ?: emptyList()
        rules = ruleConfigs.map(::parseRule)
        needsCount = repair || rules.any { it.t == "tail" }
        val usesJsonata = propertyType == "jsonata" || rules.any { it.vt == "jsonata" || it.v2t == "jsonata" }
        if (usesJsonata) error(UnsupportedFeatureException("jsonata"))
        valid = !usesJsonata
    }

    private fun parseRule(r: KgObject): Rule {
        var v = r["v"]
        val vt = r["vt"].takeIf { it.isTruthy() }?.toJsString() ?: if (v.toJsNumber().isNaN()) "str" else "num"
        if (vt == "num" && !v.toJsNumber().isNaN()) v = KgNumber(v.toJsNumber())
        var v2 = r["v2"]
        var v2t: String? = r["v2t"].takeIf { it.isTruthy() }?.toJsString()
        if (v2 != KgUndefined) {
            if (v2t == null) v2t = if (v2.toJsNumber().isNaN()) "str" else "num"
            if (v2t == "num") v2 = KgNumber(v2.toJsNumber())
        }
        return Rule(r["t"].toJsString(), v, vt, v2, v2t, r["case"].isTruthy())
    }

    // ---- sequence state (repair / tail) -------------------------------------------------------------------------

    private class PendingGroup(var count: KgValue = KgUndefined, val msgs: ArrayDeque<KgObject> = ArrayDeque())

    private var pendingCount = 0
    private var pendingIn = mutableMapOf<String, PendingGroup>()
    private var pendingOut = mutableMapOf<String, MutableList<List<KgValue>>>()
    private var received = mutableMapOf<String, Int>()
    private val pendingMessages = ArrayDeque<KgObject>()
    private var handlingMessage = false
    private val regexCache = mutableMapOf<String, JsRegExp>()

    private val maxKeptCount: Double by lazy {
        val name = "nodeMessageBufferMaxLength"
        if (red.settings.has(name)) red.settings[name].toJsNumber() else 0.0
    }

    private fun clearPending() {
        pendingCount = 0
        pendingIn = mutableMapOf()
        pendingOut = mutableMapOf()
        received = mutableMapOf()
    }

    private fun checkTooMany(msg: KgObject) {
        if (maxKeptCount > 0 && pendingCount > maxKeptCount) {
            clearPending()
            error(red.t("switch.errors.too-many"), msg)
        }
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (!valid) return
        // Node-RED's processMessageQueue: one message at a time, the next one after a setImmediate.
        pendingMessages.addLast(msg)
        if (handlingMessage) return
        handlingMessage = true
        try {
            while (pendingMessages.isNotEmpty()) {
                processMessage(pendingMessages.removeFirst(), checkParts = true)
                yield()
            }
        } finally {
            handlingMessage = false
        }
    }

    override suspend fun onClose(removed: Boolean): Unit = clearPending()

    private fun hasParts(msg: KgObject): Boolean {
        if (!msg.containsKey("parts")) return false
        val parts = msg["parts"]
        if (parts == KgNull || parts == KgUndefined) {
            throw JsTypeError("Cannot read properties of ${parts.toJsString()} (reading 'hasOwnProperty')")
        }
        return jsHasOwn(parts, "id") && jsHasOwn(parts, "index")
    }

    private suspend fun processMessage(msg: KgObject, checkParts: Boolean) {
        val hasParts = hasParts(msg)
        if (needsCount && checkParts && hasParts) {
            addMessageToPending(msg)
            return
        }
        val property = evaluate(property, propertyType, msg)
        val onward = try {
            applyRules(msg, property)
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnsupportedFeatureException) {
            throw e
        } catch (e: JsSyntaxError) {
            error(e.toString(), msg)
            return
        } catch (e: Exception) {
            error(e, msg)
            return
        }
        if (!repair || !hasParts) send(KgArray(onward.toMutableList())) else sendGroupMessages(onward, msg)
    }

    private suspend fun addMessageToPending(msg: KgObject) {
        val parts = msg["parts"] as KgObject
        val id = parts["id"].toJsString()
        val group = pendingIn.getOrPut(id) { PendingGroup() }
        group.msgs.addLast(msg)
        pendingCount++
        checkTooMany(msg)
        if (parts.containsKey("count")) group.count = parts["count"]
        val msgsCount = group.msgs.size
        if (group.count.strictEquals(KgNumber(msgsCount.toDouble()))) {
            // We have a complete group - send the individual parts
            while (true) {
                val next = group.msgs.removeFirst()
                (next["parts"] as? KgObject)?.set("count", group.count)
                processMessage(next, checkParts = false)
                if (group.msgs.isEmpty()) break
                yield()
            }
            pendingCount -= msgsCount
            pendingIn.remove(id)
        }
    }

    private fun sendGroupMessages(onward: List<KgValue>, msg: KgObject) {
        val parts = msg["parts"] as KgObject
        val gid = parts["id"].toJsString()
        val count = (received[gid] ?: 0) + 1
        received[gid] = count
        val sendOk = parts["count"].strictEquals(KgNumber(count.toDouble()))
        val onwards = pendingOut.getOrPut(gid) { mutableListOf() }
        onwards += onward
        pendingCount++
        if (sendOk) {
            sendGroup(onwards, onward.size)
            pendingCount -= onward.size
            pendingOut.remove(gid)
            received.remove(gid)
        }
        checkTooMany(msg)
    }

    private fun sendGroup(onwards: List<List<KgValue>>, portCount: Int) {
        // As in Node-RED, ports beyond a shorter onward array (checkall=false) count as non-null.
        val counts = IntArray(portCount) { j -> onwards.count { (it.getOrNull(j) ?: KgUndefined) != KgNull } }
        val ids = List(portCount) { red.util.generateId() }
        val indexes = IntArray(portCount)
        for (onward in onwards) {
            val ports = MutableList<KgValue>(portCount) { KgNull }
            for (j in 0 until portCount) {
                val m = onward.getOrNull(j)
                if (m is KgObject) {
                    val copy = KgUtil.cloneMessage(m) as KgObject
                    (copy["parts"] as? KgObject)?.let { parts ->
                        parts["id"] = KgString(ids[j])
                        parts["index"] = KgNumber(indexes[j].toDouble())
                        parts["count"] = KgNumber(counts[j].toDouble())
                    }
                    ports[j] = copy
                    indexes[j]++
                }
            }
            send(KgArray(ports))
        }
    }

    // ---- rules ----------------------------------------------------------------------------------------------------

    /** `evaluateNodeProperty` with callback semantics: evaluation errors give undefined. */
    private suspend fun evaluate(value: KgValue, type: String, msg: KgObject): KgValue = try {
        red.util.evaluateNodeProperty(value, type, this, msg)
    } catch (e: CancellationException) {
        throw e
    } catch (e: UnsupportedFeatureException) {
        throw e
    } catch (ignored: Exception) {
        KgUndefined
    }

    private suspend fun getV1(msg: KgObject, rule: Rule): KgValue = when (rule.vt) {
        "prev" -> previousValue
        "json" -> KgString("json")
        "null" -> KgString("null")
        else -> evaluate(rule.v, rule.vt, msg)
    }

    private suspend fun getV2(msg: KgObject, rule: Rule): KgValue = when {
        rule.v2t == "prev" -> previousValue
        rule.v2 != KgUndefined -> evaluate(rule.v2, rule.v2t!!, msg)
        else -> KgUndefined
    }

    private suspend fun applyRules(msg: KgObject, property: KgValue): List<KgValue> {
        val onward = mutableListOf<KgValue>()
        if (rules.isEmpty()) return onward
        var elseflag = true
        for (rule in rules) {
            val v1 = getV1(msg, rule)
            val v2 = getV2(msg, rule)
            var value = property
            if (rule.t == "else") {
                value = KgBool(elseflag)
                elseflag = true
            }
            if (operator(rule.t, value, v1, v2, rule.case, msg["parts"])) {
                onward += msg
                elseflag = false
                if (checkall.looseEquals(KgString("false"))) break
            } else {
                onward += KgNull
            }
        }
        previousValue = property
        return onward
    }

    private fun operator(t: String, a: KgValue, b: KgValue, c: KgValue, case: Boolean, parts: KgValue): Boolean =
        when (t) {
            "eq" -> a.looseEquals(b)

            "neq" -> !a.looseEquals(b)

            "lt" -> jsLt(a, b)

            "lte" -> jsLte(a, b)

            "gt" -> jsGt(a, b)

            "gte" -> jsGte(a, b)

            "btwn" -> (jsGte(a, b) && jsLte(a, c)) || (jsLte(a, b) && jsGte(a, c))

            "cont" -> a.toJsString().contains(b.toJsString())

            "regex" -> regex(
                regExpSourceOf(b) ?: if (b ==
                    KgUndefined
                ) {
                    "(?:)"
                } else {
                    b.toJsString()
                },
                if (case) "i" else ""
            ).test(a.toJsString())

            "true" -> a.strictEquals(KgBool(true))

            "false" -> a.strictEquals(KgBool(false))

            "null" -> a == KgUndefined || a == KgNull

            "nnull" -> a != KgUndefined && a != KgNull

            "empty" -> isEmpty(a) == true

            "nempty" -> isEmpty(a) == false

            "istype" -> isType(a, b)

            "head" -> jsLt(jsProperty(parts, "index"), KgNumber(b.toJsNumber()))

            "tail" -> jsLte(
                KgNumber(jsProperty(parts, "count").toJsNumber() - b.toJsNumber()),
                jsProperty(parts, "index")
            )

            "index" -> {
                val index = jsProperty(parts, "index")
                jsLte(KgNumber(b.toJsNumber()), index) && jsLte(index, KgNumber(c.toJsNumber()))
            }

            "hask" -> a != KgUndefined && a != KgNull && b.jsTypeOf() != "object" && jsHasOwn(a, b.toJsString())

            "jsonata_exp" -> b.strictEquals(KgBool(true))

            "else" -> a.strictEquals(KgBool(true))

            else -> throw JsTypeError("operators[rule.t] is not a function")
        }

    private fun regex(source: String, flags: String): JsRegExp {
        val key = "$flags/$source"
        regexCache[key]?.let { return it }
        if (regexCache.size >= REGEX_CACHE_SIZE) regexCache.clear()
        return JsRegExp.compile(source, flags).also { regexCache[key] = it }
    }

    /** true/false for empty/non-empty strings, arrays, buffers and objects; null for anything else. */
    private fun isEmpty(a: KgValue): Boolean? = when (a) {
        is KgString -> a.value.isEmpty()
        is KgArray -> a.size == 0
        is KgBuffer -> a.bytes.isEmpty()
        is KgObject -> a.size == 0
        KgNull, KgUndefined, is KgBool, is KgNumber -> null
        else -> true // other objects (Date, host objects) have no own enumerable keys
    }

    private fun isType(a: KgValue, b: KgValue): Boolean = when (b.toJsString().takeIf { b is KgString }) {
        "array" -> a is KgArray

        "buffer" -> a is KgBuffer

        "json" -> try {
            KgJson.parse(a.toJsString())
            true
        } catch (ignored: Exception) {
            false
        }

        "null" -> a == KgNull

        "number" -> a is KgNumber && !a.value.isNaN()

        else -> b is KgString && a.jsTypeOf() == b.value && a !is KgArray && a !is KgBuffer && a != KgNull
    }

    public companion object {
        private const val REGEX_CACHE_SIZE = 64

        public val type: NodeType = NodeType("switch", "node-red/switch") { SwitchNode(it) }
    }
}
