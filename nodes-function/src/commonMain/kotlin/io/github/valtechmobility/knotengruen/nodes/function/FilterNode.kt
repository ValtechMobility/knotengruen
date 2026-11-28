// detekt: port of Node-RED rbe.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNode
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
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.strictEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/**
 * The `filter` node, type `rbe` (Node-RED 5.0.8 `rbe.js`): report-by-exception and dead/narrow-band filtering.
 * Like Node-RED it is a legacy 1-arg input handler: it uses `node.send` and never calls `done` (D10).
 *
 * With [stateInContext] (host option `FunctionNodes(filterStateInContext = true)`, R-FUNCTION-15) the last
 * values per topic live in node context (default store) under [PREVIOUS_KEY]: read once before the first message,
 * written after each message that changed them. [PREVIOUS_CONFIG_KEY] holds the node's configuration as the deploy
 * diff compares it
 * ([NodeConfig.diffedProperties][io.github.valtechmobility.knotengruen.core.model.NodeConfig.diffedProperties]); the
 * stored values are discarded exactly when Node-RED would have created the node with a changed configuration
 * ([keepsStoredState]): not after a move, a rewiring or a restart. Messages are then handled one at a time
 * (store calls may suspend), in arrival order. A store error propagates from the input handler (reported as
 * `node.error(err, msg)`); after a failed read the next message reads again.
 */
public class FilterNode internal constructor(env: NodeEnv, private val stateInContext: Boolean) : KgNode(env) {
    public constructor(env: NodeEnv) : this(env, stateInContext = false)

    internal val func: String = config["func"].takeIf { it.isTruthy() }?.toJsString() ?: "rbe"

    /** The configured gap (Node-RED `this.gap` after construction for non-percentage gaps). */
    internal val gapConfig: KgValue = config["gap"].takeIf { it.isTruthy() } ?: KgString("0")
    private val start: KgValue = config["start"].takeIf { it.isTruthy() } ?: KgString("")
    private val inout: String = config["inout"].takeIf { it.isTruthy() }?.toJsString() ?: "out"
    private val pc: Boolean
    private val pcValue: Double
    private var gap: Double = 0.0
    private val property: String = config["property"].takeIf { it.isTruthy() }?.toJsString() ?: "payload"
    private val topi: String = config["topi"].takeIf { it.isTruthy() }?.toJsString() ?: "topic"
    private val septopics: Boolean = config["septopics"] != KgBool(false)

    /** Previous value per topic key (Node-RED `node.previous`). */
    private var previous = mutableMapOf<String, KgValue>()

    /** State in context only: serialises messages, [previous] read from the store, changed by this message. */
    private val stateLock = Mutex()
    private var stateLoaded = false
    private var stateChanged = false

    init {
        // Node-RED calls `this.gap.substr(-1)`, which throws for non-string gaps.
        val gapText = (gapConfig as? KgString)?.value ?: throw JsTypeError("this.gap.substr is not a function")
        pc = gapText.endsWith("%")
        pcValue = if (pc) jsParseFloat(gapConfig) else 0.0
        if (pc) gap = pcValue
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (!stateInContext) return filter(msg)
        stateLock.withLock {
            if (!stateLoaded) {
                val (stored, storedConfig) = context.get(listOf(PREVIOUS_KEY, PREVIOUS_CONFIG_KEY))
                if (keepsStoredState(storedConfig)) {
                    previous = (stored as? KgObject)?.entries()?.toMap(mutableMapOf()) ?: mutableMapOf()
                } else {
                    val keys = listOf(PREVIOUS_KEY, PREVIOUS_CONFIG_KEY)
                    context.set(keys, listOf(KgUndefined, config.diffedProperties()))
                }
                stateLoaded = true
            }
            stateChanged = false
            filter(msg)
            if (stateChanged) {
                context.set(PREVIOUS_KEY, KgObject().also { o -> previous.forEach { (k, v) -> o[k] = v } })
            }
        }
    }

    private fun filter(msg: KgObject) {
        val topic = try {
            MessageProperty.get(msg, topi)
        } catch (_: Exception) {
            KgUndefined
        }
        if (msg.containsKey("reset")) {
            if (septopics && topic is KgString && topic.value != "") {
                previous.remove(msg["topic"].toJsString()) // Node-RED deletes previous[msg.topic], not previous[topic]
            } else {
                previous = mutableMapOf()
            }
            stateChanged = true
        }
        val value = try {
            MessageProperty.get(msg, property)
        } catch (_: Exception) {
            KgUndefined
        }
        if (value == KgUndefined) return // ignore msg with no payload property.
        val t = if (septopics && topic.isTruthy()) topic.toJsString() else "_no_topic"
        if (func == "rbe" || func == "rbei") {
            val doSend = func != "rbei" || previous.containsKey(t)
            if (value.jsTypeOf() == "object") {
                if (previous[t]?.jsTypeOf() != "object") put(t, KgObject())
                if (!KgUtil.compareObjects(value, previous.getValue(t))) {
                    put(t, KgUtil.cloneMessage(value))
                    if (doSend) send(msg)
                }
            } else if (!value.strictEquals(previous[t] ?: KgUndefined)) {
                put(t, KgUtil.cloneMessage(value))
                if (doSend) send(msg)
            }
        } else {
            bands(msg, value, t)
        }
    }

    private fun bands(msg: KgObject, value: KgValue, t: String) {
        val n = jsParseFloat(value)
        if (n.isNaN()) {
            warn(red.t("rbe.warn.nonumber"))
            return
        }
        if (previous[t] == null && (func == "narrowband" || func == "narrowbandEq")) {
            put(t, if (start == KgString("")) KgNumber(n) else start)
        }
        gap = if (pc) {
            abs(prev(t) * pcValue / PERCENT).takeUnless { it.isNaN() || it == 0.0 } ?: 0.0
        } else {
            gapConfig.toJsNumber()
        }
        if (previous[t] == null) put(t, KgNumber(n - gap - 1))
        val diff = abs(n - prev(t))
        when {
            diff == gap -> if (func == "deadbandEq" || func == "narrowband") emit(msg, n, t)
            diff > gap -> if (func == "deadband" || func == "deadbandEq") emit(msg, n, t)
            diff < gap -> if (func == "narrowband" || func == "narrowbandEq") emit(msg, n, t)
        }
        if (inout == "in") put(t, KgNumber(n))
    }

    private fun put(t: String, value: KgValue) {
        previous[t] = value
        stateChanged = true
    }

    private fun prev(t: String): Double = (previous[t] ?: KgUndefined).toJsNumber()

    private fun emit(msg: KgObject, n: Double, t: String) {
        if (inout == "out") put(t, KgNumber(n))
        send(msg)
    }

    public companion object {
        /** Node context key of the last values (an object topic key → value) when the state is in context. */
        public const val PREVIOUS_KEY: String = "previous"

        /** Node context key of the configuration the values in [PREVIOUS_KEY] belong to. */
        public const val PREVIOUS_CONFIG_KEY: String = "previousConfig"

        public val type: NodeType = NodeType("rbe", "node-red/rbe") { FilterNode(it) }

        /** [type] with the state in node context (`FunctionNodes(filterStateInContext = true)`). */
        internal val stateInContextType: NodeType = NodeType("rbe", "node-red/rbe") { FilterNode(it, true) }
    }
}

private const val PERCENT = 100
