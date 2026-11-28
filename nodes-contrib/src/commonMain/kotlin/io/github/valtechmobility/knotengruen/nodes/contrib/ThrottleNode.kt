package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsNumber

/**
 * The `throttle` node of node-red-contrib-throttle 0.1.7 (`throttle.js`, R-CONTRIB-2): passes messages limited by
 * time (`time + limit < Date.now()`, the runtime's clock), count (the first of every `countLimit` messages), block
 * size (a block of messages, then wait for a truthy `msg.reset`) or reset (one message, then wait for `msg.reset`);
 * `locked` starts blocked. Config values are coerced like `Number(x || 0)`; the state lives in the node (reset by a
 * redeploy). Like the original (a one-argument input handler) it never calls `done`, so complete nodes do not fire.
 */
public class ThrottleNode internal constructor(env: NodeEnv) : KgNode(env) {
    private val throttleType: KgValue = config["throttleType"].or(KgString("time"))
    private val timeLimitType: KgValue = config["timeLimitType"].or(KgString("seconds"))
    private val countLimit = config["countLimit"].numberOrZero()
    private val blockSize = config["blockSize"].numberOrZero()
    private val locked = config["locked"].isTruthy()
    private val timeLimit = config["timeLimit"].numberOrZero() * when (timeLimitType) {
        KgString("hours") -> MS_PER_HOUR
        KgString("minutes") -> MS_PER_MINUTE
        KgString("seconds") -> MS_PER_SECOND
        else -> 1.0
    }

    private var time = if (locked) now() else 0.0
    private var count = if (locked) 1.0 else 0.0
    private var block = if (locked) blockSize + 1 else 0.0
    private var reset = locked

    private fun now(): Double = red.clock.nowMillis().toDouble()

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        when (throttleType) {
            KgString("time") -> byTime(msg)
            KgString("count") -> byCount(msg)
            KgString("block") -> byBlock(msg)
            KgString("reset") -> byReset(msg)
            else -> error(red.t("$NS:throttle.errors.unknown-type", mapOf("type" to throttleType)), msg)
        }
    }

    private fun byTime(msg: KgObject) {
        if (!timeLimit.isFinite()) return error(red.t("$NS:throttle.errors.time-limit-nan"), msg)
        val now = now()
        if (time + timeLimit < now) {
            time = now
            send(msg)
        }
    }

    private fun byCount(msg: KgObject) {
        if (!countLimit.isFinite()) return error(red.t("$NS:throttle.errors.count-limit-nan"), msg)
        ++count
        if (count >= countLimit) count = 0.0
        if (countLimit == 0.0 || countLimit == 1.0 || count == 1.0) send(msg)
    }

    private fun byBlock(msg: KgObject) {
        if (!blockSize.isFinite()) return error(red.t("$NS:throttle.errors.block-size-nan"), msg)
        ++block
        if (block <= blockSize) {
            send(msg)
        } else if (msg["reset"].isTruthy()) {
            block = 0.0
        }
    }

    private fun byReset(msg: KgObject) {
        if (!reset) {
            reset = true
            send(msg)
        } else if (msg["reset"].isTruthy()) {
            reset = false
        }
    }

    public companion object {
        /** Type name. */
        public const val TYPE: String = "throttle"

        private const val NS = ContribNodes.THROTTLE_ID
        private const val MS_PER_SECOND = 1_000.0
        private const val MS_PER_MINUTE = 60 * MS_PER_SECOND
        private const val MS_PER_HOUR = 60 * MS_PER_MINUTE

        /** The node type (`Date.now()` is the runtime's clock). */
        internal val type: NodeType = NodeType(TYPE, ContribNodes.THROTTLE_ID) { ThrottleNode(it) }
    }
}

/** JS `value || fallback`. */
internal fun KgValue.or(fallback: KgValue): KgValue = if (isTruthy()) this else fallback

/** JS `Number(value || 0)`. */
internal fun KgValue.numberOrZero(): Double = if (isTruthy()) toJsNumber() else 0.0
