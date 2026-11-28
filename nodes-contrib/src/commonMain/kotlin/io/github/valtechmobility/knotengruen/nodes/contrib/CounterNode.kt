package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The `counter` node of node-red-contrib-counter 0.1.6 (`counter.js`, R-CONTRIB-3): counts by `step` up or down
 * (`mode`), or by `msg.decrement` / `msg.increment` (decrement wins; `Number(msg.increment || 1)`); a truthy
 * `msg.reset` then sets the count to that number or `init`; `lower`/`upper` clamp and flag the message. One output
 * (`msg.count` on the message) or two (`{payload: count}` and the untouched message). JS coercions are kept:
 * `config.lower || null` (a numeric 0 is no limit), non-numeric values report an error and processing continues
 * (a NaN step makes the count NaN). Like the original it never calls `done`, so complete nodes do not fire.
 *
 * With [stateInContext] (host option `ContribNodes(counterStateInContext = true)`, R-CONTRIB-6, not in the
 * package) the count lives in node context (default store) under [COUNT_KEY]: read once before the first message
 * (missing → `init`, any other non-number such as the JSON `null` of a NaN → NaN), written after each message that
 * changed it. [COUNT_CONFIG_KEY] holds the node's configuration as the deploy diff compares it; the count starts over
 * at `init` exactly when Node-RED would have created the node with a changed configuration ([keepsStoredState]):
 * not after a move, a rewiring or a restart. Messages are then
 * handled one at a time (store calls may suspend), in arrival order. A store error propagates from the input handler
 * (reported as `node.error(err, msg)`); after a failed read the next message reads again.
 */
public class CounterNode internal constructor(env: NodeEnv, private val stateInContext: Boolean = false) : KgNode(env) {
    private val single = config["outputs"].or(KgNumber(1.0)).toJsNumber() == 1.0
    private val init = config["init"].numberOrZero()
    private val step = config["step"].or(KgNumber(1.0)).toJsNumber()
    private val lower: KgValue? = config["lower"].takeIf { it.isTruthy() }
    private val upper: KgValue? = config["upper"].takeIf { it.isTruthy() }
    private val mode: KgValue = config["mode"].or(KgString("increment"))
    private var count = init

    /** State in context only: serialises messages; [count] was read from the store. */
    private val stateLock = Mutex()
    private var stateLoaded = false

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (!stateInContext) return handle(msg)
        stateLock.withLock {
            if (!stateLoaded) {
                val (stored, storedConfig) = context.get(listOf(COUNT_KEY, COUNT_CONFIG_KEY))
                if (keepsStoredState(storedConfig)) {
                    count = when (stored) {
                        KgUndefined -> init
                        is KgNumber -> stored.value
                        else -> Double.NaN
                    }
                } else {
                    context.set(listOf(COUNT_KEY, COUNT_CONFIG_KEY), listOf(KgUndefined, config.diffedProperties()))
                }
                stateLoaded = true
            }
            val before = count
            handle(msg)
            if (!before.equals(count)) context.set(COUNT_KEY, KgNumber(count)) // equals: NaN == NaN, -0.0 != 0.0
        }
    }

    private fun handle(msg: KgObject) {
        if (msg.containsKey("increment") || msg.containsKey("decrement")) {
            byMessage(msg)
        } else {
            byConfig(msg)
        }
        if (msg.containsKey("reset") && msg["reset"].isTruthy()) {
            count = (msg["reset"] as? KgNumber)?.value ?: init
        }
        val lowerLimitReached = clampTo(lower) { count < it }
        val upperLimitReached = clampTo(upper) { count > it }
        val target = if (single) msg else KgObject().also { it["payload"] = KgNumber(count) }
        if (single) msg["count"] = KgNumber(count)
        if (lowerLimitReached) target["countLowerLimitReached"] = KgBool(true)
        if (upperLimitReached) target["countUpperLimitReached"] = KgBool(true)
        send(if (single) msg else KgArray(mutableListOf(target, msg)))
    }

    /** Sets the count to the numeric [limit] if [beyond] it; true if it did. Non-numeric limits are ignored. */
    private inline fun clampTo(limit: KgValue?, beyond: (Double) -> Boolean): Boolean {
        val value = limit?.toJsNumber()?.takeIf { it.isFinite() && beyond(it) } ?: return false
        count = value
        return true
    }

    private fun byMessage(msg: KgObject) {
        var decremented = false
        if (msg.containsKey("decrement")) {
            val decrement = msg["decrement"].toJsNumber()
            if (decrement.isFinite()) {
                count -= decrement
                decremented = true
            } else {
                error(red.t("$NS:counter.errors.decrement-nan"), msg)
            }
        }
        if (!decremented) {
            val increment = msg["increment"].or(KgNumber(1.0)).toJsNumber()
            if (increment.isFinite()) {
                count += increment
            } else {
                error(red.t("$NS:counter.errors.increment-nan"), msg)
            }
        }
    }

    private fun byConfig(msg: KgObject) {
        if (!step.isFinite()) error(red.t("$NS:counter.errors.step-nan"), msg)
        when (mode) {
            KgString("increment") -> count += step
            KgString("decrement") -> count -= step
            else -> error(red.t("$NS:counter.errors.unknown-mode", mapOf("mode" to mode)), msg)
        }
    }

    public companion object {
        /** Type name. */
        public const val TYPE: String = "counter"

        /** Node context key of the count when the state is in context. */
        public const val COUNT_KEY: String = "count"

        /** Node context key of the configuration the count in [COUNT_KEY] belongs to. */
        public const val COUNT_CONFIG_KEY: String = "countConfig"

        private const val NS = ContribNodes.COUNTER_ID

        /** The node type (registered by [ContribNodes]). */
        public val type: NodeType = NodeType(TYPE, ContribNodes.COUNTER_ID) { CounterNode(it) }

        /** [type] with the count in node context (`ContribNodes(counterStateInContext = true)`). */
        internal val stateInContextType: NodeType =
            NodeType(TYPE, ContribNodes.COUNTER_ID) { CounterNode(it, stateInContext = true) }
    }
}
