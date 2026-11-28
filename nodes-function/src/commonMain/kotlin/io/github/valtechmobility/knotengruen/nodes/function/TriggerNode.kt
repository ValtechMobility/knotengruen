// detekt: port of Node-RED 89-trigger.js (time units); control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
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
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.looseEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.mustache.Mustache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The `trigger` node (Node-RED 5.0.8 `89-trigger.js`): sends op1, then op2 after a delay (or repeatedly / never),
 * optionally extending the delay, per topic, with `msg.reset`/reset value and `msg.delay` override.
 * Messages are processed strictly one after another, like Node-RED's promise queue.
 */
public class TriggerNode(env: NodeEnv) : KgNode(env) {
    /** Per-topic state (Node-RED `node.topics[topic]`); `tout` is undefined, 0 ([infinite]) or a timer. */
    private class TopicState {
        var tout: Job? = null
        var infinite = false
        var m2: KgValue = KgUndefined
    }

    private val bytopic: KgValue = config["bytopic"].orDefault(KgString("all"))
    internal val op1: KgValue
    internal val op2: KgValue
    internal val op1type: String
    internal val op2type: String
    private val second: Boolean = config["outputs"].looseEquals(KgNumber(2.0))
    private val topicProperty: String = config["topic"].orDefault(KgString("topic")).toJsString()
    internal val extend: KgValue
    private val overrideDelay: Boolean = config["overrideDelay"].isTruthy()
    internal val units: String = config["units"].orDefault(KgString("ms")).toJsString()
    private val reset: KgValue = config["reset"].orDefault(KgString(""))
    internal val duration: Double
    private val loop: Boolean
    private val op1Templated: Boolean
    private val op2Templated: Boolean

    private val topics = LinkedHashMap<String, TopicState>()
    private val npay = mutableMapOf<String, KgValue>()
    private val queue = Mutex()

    init {
        var o1 = config["op1"].orDefault(KgString("1"))
        var o2 = config["op2"].orDefault(KgString("0"))
        var t1 = config["op1type"].orDefault(KgString("str")).toJsString()
        var t2 = config["op2type"].orDefault(KgString("str")).toJsString()
        // If the type is 'date', leave the value empty so that evaluateNodeProperty gives Date.now()
        if (t1 == "date" && o1 == KgString("1")) o1 = KgString("")
        if (t2 == "date" && o2 == KgString("0")) o2 = KgString("")
        fun legacyVal(o: KgValue): Pair<KgValue, String> = when (o) {
            KgString("true"), KgString("false") -> o to "bool"
            KgString("null") -> KgNull to "null"
            else -> o to "str"
        }
        if (t1 == "val") {
            legacyVal(o1).let { (v, t) ->
                o1 = v
                t1 = t
            }
        }
        if (t2 == "val") {
            legacyVal(o2).let { (v, t) ->
                o2 = v
                t2 = t
            }
        }
        var ext = config["extend"].orDefault(KgString("false"))
        var d = jsParseFloat(config["duration"])
        if (d.isNaN()) d = DEFAULT_DURATION_MS
        loop = d < 0
        if (loop) {
            d = -d
            ext = KgBool(false)
        }
        when (units) {
            "s" -> d *= MS_PER_SECOND
            "min" -> d *= MS_PER_MINUTE
            "hr" -> d *= MS_PER_HOUR
        }
        duration = d
        extend = ext
        op1Templated = t1 == "str" && templateText(o1, "op1").contains("{{")
        op2Templated = t2 == "str" && templateText(o2, "op2").contains("{{")
        if (t1 == "num" && !o1.toJsNumber().isNaN()) o1 = KgNumber(o1.toJsNumber())
        if (t2 == "num" && !o2.toJsNumber().isNaN()) o2 = KgNumber(o2.toJsNumber())
        op1 = o1
        op2 = o2
        op1type = t1
        op2type = t2
    }

    private val isExtend: Boolean get() = extend == KgString("true") || extend == KgBool(true)

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        queue.withLock {
            try {
                processMessage(msg, send, done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                done(e)
            }
        }
    }

    override suspend fun onClose(removed: Boolean) {
        topics.values.forEach { it.tout?.cancel() }
        topics.clear()
        status(stat())
    }

    private fun stat(): NodeStatus = when (val l = topics.size) {
        0 -> NodeStatus.Clear
        1 -> NodeStatus("blue", "dot")
        else -> NodeStatus("blue", "dot", l.toString())
    }

    private fun isResetMessage(msg: KgObject): Boolean {
        if (msg.containsKey("reset")) return true
        if (reset == KgString("") || !msg.containsKey("payload") || msg["payload"] == KgNull) return false
        val payload = msg["payload"]
        if (payload == KgUndefined) throw JsTypeError("Cannot read properties of undefined (reading 'toString')")
        return KgString(payload.toJsString()).looseEquals(reset)
    }

    private suspend fun evaluate(value: KgValue, type: String, msg: KgObject): KgValue =
        red.util.evaluateNodeProperty(value, type, this, msg)

    private suspend fun processMessage(msg: KgObject, send: Send, done: Done) {
        val topicValue = MessageProperty.get(msg, topicProperty)
        var topic = if (topicValue.isTruthy()) topicValue.toJsString() else "_none"
        var delayDuration = duration
        if (overrideDelay && msg.containsKey("delay") && !jsParseFloat(msg["delay"]).isNaN()) {
            delayDuration = jsParseFloat(msg["delay"])
        }
        if (bytopic == KgString("all")) topic = "_none"
        val state = topics.getOrPut(topic) { TopicState() }
        if (isResetMessage(msg)) {
            state.tout?.cancel()
            topics.remove(topic)
            status(stat())
        } else {
            if (op2type == "payl") npay[topic] = KgUtil.cloneMessage(msg)
            if ((state.tout == null && !state.infinite) || loop) {
                when {
                    op2type == "pay" -> state.m2 = KgUtil.cloneMessage(msg["payload"])
                    op2Templated -> state.m2 = KgString(Mustache.render(op2.toJsString(), msg))
                    op2type != "nul" -> state.m2 = evaluate(op2, op2type, msg)
                }
                when {
                    op1type == "pay" -> {}
                    op1Templated -> msg["payload"] = KgString(Mustache.render(op1.toJsString(), msg))
                    op1type != "nul" -> msg["payload"] = evaluate(op1, op1type, msg)
                }
                if (delayDuration == 0.0) {
                    state.infinite = true
                } else if (loop) {
                    state.tout?.cancel()
                    if (op1type != "nul") {
                        val msg2 = KgUtil.cloneMessage(msg) as KgObject
                        state.tout = nodeScope.jsSetInterval(delayDuration) {
                            if (op1type == "date") msg2["payload"] = evaluate(KgString(""), "date", msg2)
                            send(KgUtil.cloneMessage(msg2))
                        }
                    }
                } else if (state.tout == null) {
                    state.tout = nodeScope.jsSetTimeout(delayDuration) { fired(topic, state, msg, send) }
                }
                done()
                status(stat())
                if (op1type != "nul") send(KgUtil.cloneMessage(msg))
                return
            } else if (isExtend && delayDuration > 0) {
                if (op2type == "payl") state.m2 = KgUtil.cloneMessage(msg["payload"])
                state.tout?.cancel()
                state.tout = nodeScope.jsSetTimeout(delayDuration) { extendedFired(topic, msg, send) }
            }
        }
        done()
    }

    /** The second output after the (non-extended) delay. */
    private suspend fun fired(topic: String, state: TopicState, msg: KgObject, send: Send) {
        if (op2type == "nul") {
            topics.remove(topic)
            status(stat())
            return
        }
        val msg2 = KgUtil.cloneMessage(msg) as KgObject
        try {
            if (op2type == "flow" || op2type == "global" || op2type == "date") state.m2 = evaluate(op2, op2type, msg)
            if (op2type == "payl") {
                val stored = npay[topic] ?: KgUndefined
                send(if (second) KgArray(mutableListOf(KgNull, stored)) else stored)
                npay.remove(topic)
            } else {
                msg2["payload"] = state.m2
                send(if (second) KgArray(mutableListOf(KgNull, msg2)) else msg2)
            }
            topics.remove(topic)
            status(stat())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error(e)
        }
    }

    /** The second output after an extended delay; [msg] is the message that extended it. */
    private suspend fun extendedFired(topic: String, msg: KgObject, send: Send) {
        try {
            if (op2type == "flow" || op2type == "global") {
                val value = evaluate(op2, op2type, msg)
                (topics[topic] ?: throw JsTypeError("Cannot set properties of undefined (setting 'm2')")).m2 = value
            }
            var msg2: KgValue = KgNull
            val state = topics[topic]
            if (op2type != "nul" && state != null) {
                msg2 = (KgUtil.cloneMessage(msg) as KgObject).also { it["payload"] = state.m2 }
            }
            topics.remove(topic)
            status(stat())
            send(if (second) KgArray(mutableListOf(KgNull, msg2)) else msg2)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error(e)
        }
    }

    public companion object {
        public val type: NodeType = NodeType("trigger", "node-red/trigger") { TriggerNode(it) }
    }
}

private fun KgValue.orDefault(default: KgValue): KgValue = if (isTruthy()) this else default

/** `this.opN.indexOf("{{")` — throws like JS when a `str` value is not a string. */
private fun templateText(value: KgValue, name: String): String =
    (value as? KgString)?.value ?: throw JsTypeError("this.$name.indexOf is not a function")

private const val DEFAULT_DURATION_MS = 250.0
