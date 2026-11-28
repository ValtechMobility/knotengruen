// detekt: port of Node-RED 20-inject.js; control flow mirrors the upstream code
@file:Suppress("LoopWithTooManyJumpStatements")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsErrorToString
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Port of `20-inject.js`: injects a message built from `props` (typed inputs) on demand (`POST /inject/:id` or
 * input), once after `onceDelay` seconds, every `repeat` seconds or on a `crontab` schedule ([CronExpression],
 * evaluated in local time of [timeZone]; null = the system time zone, looked up on every schedule computation so a
 * time-zone change of the device takes effect within 60 s). JSONata properties report "unsupported: jsonata".
 *
 * Node-RED replaces `InjectNode.prototype.close`, so its close callbacks and context cleanup never run; this port
 * only cancels its timers on close.
 */
public class InjectNode(env: NodeEnv, private val timeZone: KnotengruenTimeZone? = null) : KgNode(env) {
    private val props: List<KgObject> = legacyProps()
    private var repeat: KgValue = config["repeat"]
    private val crontab: KgValue = config["crontab"]

    /** Delay of the `once` injection in milliseconds. */
    public val onceDelay: Double =
        (config["onceDelay"].takeIf { it.isTruthy() }?.toJsNumber() ?: DEFAULT_ONCE_DELAY_S) * MS_PER_SECOND
    private var onceTimer: Job? = null
    private var repeater: Job? = null

    init {
        if (repeat.toJsNumber() > MAX_REPEAT_SECONDS) {
            error(red.t("inject.errors.toolong", mapOf("repeat" to repeat, "crontab" to crontab)))
            repeat = KgUndefined
        }
        if (config["once"].isTruthy()) {
            onceTimer = nodeScope.launch {
                delay(onceDelay.toLong())
                receive()
                try {
                    repeaterSetup()
                } catch (e: IllegalArgumentException) {
                    error(e)
                }
            }
        } else {
            repeaterSetup()
        }
    }

    private fun legacyProps(): List<KgObject> {
        val configured = config["props"] as? KgArray
        if (configured == null) {
            return listOf(
                KgObject().also {
                    it["p"] = KgString("payload")
                    it["v"] = config["payload"]
                    it["vt"] =
                        config["payloadType"]
                },
                KgObject().also {
                    it["p"] = KgString("topic")
                    it["v"] = config["topic"]
                    it["vt"] = KgString("str")
                }
            )
        }
        return configured.items.map { item ->
            val p = (item.deepClone() as? KgObject) ?: KgObject()
            if (p["p"] == KgString("payload") && !p.containsKey("v")) {
                p["v"] = config["payload"]
                p["vt"] = config["payloadType"]
            } else if (p["p"] == KgString("topic") && p["vt"] == KgString("str") && !p.containsKey("v")) {
                p["v"] = config["topic"]
            }
            p
        }
    }

    private fun repeaterSetup() {
        val seconds = repeat.toJsNumber()
        if (repeat.isTruthy() && !seconds.isNaN() && seconds > 0) {
            val intervalMs = (seconds * MS_PER_SECOND).toLong().coerceAtLeast(1)
            debug(red.t("inject.repeat", mapOf("repeat" to KgValue.of(seconds * MS_PER_SECOND))))
            repeater = nodeScope.launch {
                while (true) {
                    delay(intervalMs)
                    receive()
                }
            }
        } else if (crontab.isTruthy()) {
            debug(red.t("inject.crontab", mapOf("crontab" to crontab)))
            val expression = CronExpression.parse(crontab.toJsString())
            val first = expression.nextDate(wallClock(), zone())
            if (first == null) {
                // Hardening (NODES1-1): Node-RED (cronosjs) hangs on a crontab that never matches
                error("crontab \"${crontab.toJsString()}\" never fires")
                return
            }
            repeater = nodeScope.launch { runCrontab(expression, first) }
        }
    }

    /**
     * Fires on the wall-clock times of [expression] (D42): sleeps at most [MAX_CRON_SLEEP_MS] at a time and
     * recomputes the next time from the wall clock on every wake, so wall-clock jumps do not shift the schedule.
     * A time reached by the planned sleep, or passed by at most one sleep chunk, fires once; older times (crossed by a
     * forward jump) are skipped.
     */
    private suspend fun runCrontab(expression: CronExpression, first: Double) {
        var target = first
        while (true) {
            val before = wallClock()
            val planned = (target - before).coerceAtLeast(0.0)
            val reachesTarget = planned <= MAX_CRON_SLEEP_MS
            delay(if (reachesTarget) planned.toLong() else MAX_CRON_SLEEP_MS.toLong())
            val now = wallClock()
            if (now >= target && (reachesTarget || now - target <= MAX_CRON_SLEEP_MS)) receive()
            target = expression.nextDate(now, zone()) ?: break
        }
    }

    private fun zone(): KnotengruenTimeZone = timeZone ?: KnotengruenTimeZone.systemDefault()

    private fun wallClock(): Double = red.clock.nowMillis().toDouble()

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val errors = mutableListOf<String>()
        val userProps = msg["__user_inject_props__"] as? KgArray
        val toApply = userProps?.items?.mapNotNull { it as? KgObject } ?: props
        msg.remove("__user_inject_props__")
        for (p in toApply) {
            val property = p["p"]
            if (!property.isTruthy()) continue
            val value = p["v"].takeIf { it != KgUndefined } ?: KgString("")
            val valueType = p["vt"].takeIf { it != KgUndefined }?.toJsString() ?: "str"
            if (valueType == "jsonata") {
                if (p["v"].isTruthy()) errors += UnsupportedFeatureException("jsonata").message!!
                continue
            }
            try {
                val newValue = red.util.evaluateNodeProperty(value, valueType, this, msg)
                MessageProperty.set(msg, property.toJsString(), newValue, true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += jsErrorToString(e)
            }
        }
        if (errors.isNotEmpty()) {
            done(errors.joinToString("; "))
        } else {
            send(msg)
            done()
        }
    }

    override suspend fun onClose(removed: Boolean) {
        onceTimer?.cancel()
        repeater?.cancel()
    }

    public companion object {
        public val type: NodeType = type()

        /**
         * The node type with the local [timeZone] of crontab schedules (null: the system time zone at each
         * computation); the wall clock is the runtime's (`Red.clock`).
         */
        public fun type(timeZone: KnotengruenTimeZone? = null): NodeType = NodeType(
            "inject",
            "node-red/inject",
            adminRoutes = listOf(
                AdminRoute("POST", "/inject/{id}", "inject.write") { red, request ->
                    val node = red.getNode(request.pathParams["id"] ?: "")
                        ?: return@AdminRoute AdminResponse(HTTP_NOT_FOUND)
                    try {
                        val body = request.body as? KgObject
                        if (body != null &&
                            body["__user_inject_props__"].isTruthy()
                        ) {
                            node.receive(body)
                        } else {
                            node.receive()
                        }
                        AdminResponse(HTTP_OK)
                    } catch (e: Exception) {
                        node.error(red.t("inject.failed", mapOf("error" to jsErrorToString(e))))
                        AdminResponse(HTTP_INTERNAL_ERROR)
                    }
                }
            )
        ) { InjectNode(it, timeZone) }
    }
}

private const val DEFAULT_ONCE_DELAY_S = 0.1
private const val MAX_CRON_SLEEP_MS = 60_000.0
private const val MAX_REPEAT_SECONDS = 2147483
