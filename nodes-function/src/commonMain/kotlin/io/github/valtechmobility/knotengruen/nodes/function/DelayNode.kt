// detekt: port of Node-RED 89-delay.js (time units, rate limits); control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")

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
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.looseEquals
import io.github.valtechmobility.knotengruen.core.model.strictEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.random.Random

/**
 * The `delay` node (Node-RED 5.0.8 `89-delay.js`): fixed/variable/random delays, rate limiting (queue or drop,
 * all or per topic) and burst limiting, with `msg.reset`, `msg.flush`, `msg.toFront` and `msg.rate` control messages.
 *
 * The port is deliberately literal, including Node-RED's quirks (e.g. `done` may be called more than once for
 * control messages). Timers run in [nodeScope] with Node.js timer semantics ([jsTimerDelay]).
 * Deviation: the drop-mode rate check measures "time since last send" with a timer started at the send, using the
 * rate in effect at that send (Node-RED compares against the rate in effect when the next message arrives).
 */
public class DelayNode(env: NodeEnv) : KgNode(env) {
    /** `89-delay.js` assigns `this.name = n.name`: an empty (or non-string) name is kept as configured. */
    override val nodeName: KgValue get() = config["name"]

    private class MsgInfo(val msg: KgObject, val send: Send, val done: Done)

    /** A pending delayed message (Node-RED `ourTimeout`). */
    private inner class DelayTimer(
        ms: Double,
        private val handler: (DelayTimer) -> Unit,
        private val clearHandler: () -> Unit,
    ) {
        private val job = nodeScope.jsSetTimeout(ms) { handler(this) }

        fun clear() {
            job.cancel()
            clearHandler()
        }

        fun trigger() {
            job.cancel()
            handler(this)
        }
    }

    private val pauseType: KgValue = config["pauseType"]
    internal val timeout: Double
    private val timer: Double

    /** Current rate in ms between messages (Node-RED `node.rate`; `msg.rate` may replace it with any value). */
    internal var rate: KgValue
    private val fixedrate: KgValue
    private val burst: KgValue = config["rate"]
    private val randomFirst: Double
    private val randomLast: Double
    private val diff: Double
    private val drop: Boolean = config["drop"].isTruthy()
    private val allowrate: Boolean = config["allowrate"].isTruthy()
    private val twoOutputs: Boolean = config["outputs"].strictEquals(KgNumber(2.0))

    private var idList = mutableListOf<DelayTimer>()
    private var buffer = ArrayDeque<MsgInfo>()
    private var intervalJob: Job? = null
    private var busy: Job? = null

    // drop mode: "lastSent" plus a timer that marks when `rate` ms have passed since then
    private var lastSent = false
    private var rateWindowOpen = false
    private var rateWindow: Job? = null

    // burst mode
    private var timers = mutableMapOf<Int, Job>()
    private var inflight = 0

    private val maxKeptMsgsCount: Double by lazy {
        if (red.settings.has(SETTING_MAX_LENGTH)) red.settings[SETTING_MAX_LENGTH].toJsNumber() else 0.0
    }

    init {
        val n = config.raw
        val t = n["timeout"].toJsNumber()
        timeout = when (n["timeoutUnits"].toJsStringOrNull()) {
            "milliseconds" -> t
            "minutes" -> t * MS_PER_MINUTE
            "hours" -> t * MS_PER_HOUR
            "days" -> t * MS_PER_DAY
            else -> t * MS_PER_SECOND
        }
        val unit = when (n["rateUnits"].toJsStringOrNull()) {
            "minute" -> MS_PER_MINUTE
            "hour" -> MS_PER_HOUR
            "day" -> MS_PER_DAY
            else -> MS_PER_SECOND
        }
        val nbRateUnits = n["nbRateUnits"]
        timer = nbRateUnits.toJsNumber() * unit
        var r = unit / n["rate"].toJsNumber()
        if (jsGt(nbRateUnits, KgNumber(0.0))) r *= nbRateUnits.toJsNumber()
        rate = KgNumber(r)
        fixedrate = rate
        val randomUnit = when (n["randomUnits"].toJsStringOrNull()) {
            "milliseconds" -> 1.0
            "minutes" -> MS_PER_MINUTE
            "hours" -> MS_PER_HOUR
            "days" -> MS_PER_DAY
            else -> MS_PER_SECOND
        }
        randomFirst = n["randomFirst"].toJsNumber() * randomUnit
        randomLast = n["randomLast"].toJsNumber() * randomUnit
        diff = randomLast - randomFirst

        when (pauseType.toJsStringOrNull()) {
            "burst" -> status(NodeStatus("green", "ring", ""))
            "queue", "timed" -> intervalJob = nodeScope.jsSetInterval(rate.toJsNumber()) { queueTick() }
        }
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        when (pauseType.toJsStringOrNull()) {
            "delay" -> inputDelay(msg, send, done)
            "delayv" -> inputDelayv(msg, send, done)
            "random" -> inputRandom(msg, send, done)
            "rate" -> inputRate(msg, send, done)
            "burst" -> inputBurst(msg, send, done)
            "queue", "timed" -> inputQueue(msg, send, done)
        }
    }

    override suspend fun onClose(removed: Boolean) {
        when (pauseType.toJsStringOrNull()) {
            "delay", "delayv", "random" -> clearDelayList(false)

            "rate" -> {
                intervalJob?.cancel()
                busy?.cancel()
                buffer.forEach { it.done() }
                buffer = ArrayDeque()
                status(NodeStatus.Clear)
            }

            "burst" -> {
                timers.values.forEach { it.cancel() }
                status(NodeStatus.Clear)
            }

            "queue", "timed" -> {
                intervalJob?.cancel()
                while (buffer.isNotEmpty()) buffer.removeFirst().done()
                status(NodeStatus.Clear)
            }
        }
    }

    // ---- delay / delayv / random --------------------------------------------------------------------------------

    private fun isPureFlush(msg: KgObject) = msg.size == 2 && msg.containsKey("flush")

    private fun inputDelay(msg: KgObject, send: Send, done: Done) {
        val id = DelayTimer(timeout, { id ->
            idList.remove(id)
            if (timeout > STATUS_THRESHOLD_MS) status(dot(idList.size))
            send(msg)
            done()
        }) { done() }
        if (isPureFlush(msg)) id.clear() else idList.add(id)
        if (msg.containsKey("reset")) {
            clearDelayList(true)
        } else if (msg.containsKey("flush")) {
            flushDelayList(msg["flush"])
            done()
        } else if (timeout > STATUS_THRESHOLD_MS) {
            status(dot(idList.size))
        }
    }

    private fun inputDelayv(msg: KgObject, send: Send, done: Done) {
        var delayvar = timeout
        if (msg.containsKey("delay") && !jsParseFloat(msg["delay"]).isNaN()) delayvar = jsParseFloat(msg["delay"])
        if (delayvar < 0) delayvar = 0.0
        val id = DelayTimer(delayvar, { id ->
            idList.remove(id)
            if (idList.isEmpty()) status(NodeStatus.Clear)
            send(msg)
            if (delayvar >= 0) status(dot(idList.size))
            done()
        }) { done() }
        if (isPureFlush(msg)) id.clear() else idList.add(id)
        if (msg.containsKey("reset")) clearDelayList(true)
        if (msg.containsKey("flush")) {
            flushDelayList(msg["flush"])
            done()
        }
        if (delayvar >= 0) status(dot(idList.size))
    }

    private fun inputRandom(msg: KgObject, send: Send, done: Done) {
        val wait = randomFirst + (diff * Random.nextDouble())
        val id = DelayTimer(wait, { id ->
            idList.remove(id)
            send(msg)
            if (timeout >= STATUS_THRESHOLD_MS) status(dot(idList.size))
            done()
        }) { done() }
        if (isPureFlush(msg)) id.clear() else idList.add(id)
        if (msg.containsKey("reset")) clearDelayList(true)
        if (msg.containsKey("flush")) {
            flushDelayList(msg["flush"])
            done()
        }
        if (timeout >= STATUS_THRESHOLD_MS) status(dot(idList.size))
    }

    private fun clearDelayList(s: Boolean) {
        val pending = idList.toList()
        pending.forEach { it.clear() }
        idList = mutableListOf()
        status(if (s) NodeStatus("blue", "ring", "0") else NodeStatus.Clear)
    }

    private fun flushDelayList(n: KgValue) {
        var len = idList.size.toDouble()
        if (n is KgNumber) len = min(floor(n.value), len)
        var i = 0
        while (i < len) {
            idList[0].trigger()
            i++
        }
        status(dot(idList.size))
    }

    // ---- rate limit ---------------------------------------------------------------------------------------------

    private fun reportDepth() {
        if (busy == null) {
            busy = nodeScope.jsSetTimeout(DEPTH_REPORT_DELAY_MS) {
                status(dot(buffer.size))
                busy = null
            }
        }
    }

    private fun sendMsgFromBuffer() {
        if (buffer.isEmpty()) {
            intervalJob?.cancel()
            intervalJob = null
        }
        if (buffer.isNotEmpty()) {
            val info = buffer.removeFirst()
            if (info.msg.size > 1) {
                info.send(info.msg)
                info.done()
            }
        }
        reportDepth()
    }

    private fun startRateInterval() {
        intervalJob = nodeScope.jsSetInterval(rate.toJsNumber()) { sendMsgFromBuffer() }
    }

    private fun validRate(msg: KgObject) = allowrate && msg.containsKey("rate") && !jsParseFloat(msg["rate"]).isNaN()

    private fun inputRate(msg: KgObject, send: Send, done: Done) {
        if (!drop) {
            val m = KgUtil.cloneMessage(msg) as KgObject
            m.remove("flush")
            if (m.size > 1) {
                if (intervalJob != null) {
                    if (validRate(m) && !rate.strictEquals(m["rate"])) {
                        rate = m["rate"]
                        intervalJob?.cancel()
                        startRateInterval()
                    }
                    val maxMsgs = maxKeptMsgsCount
                    if (maxMsgs > 0 && buffer.size >= maxMsgs) {
                        buffer = ArrayDeque()
                        error(red.t("delay.errors.too-many"), m)
                    } else if (msg["toFront"] == KgBool(true)) {
                        buffer.addFirst(MsgInfo(m, send, done))
                        reportDepth()
                    } else {
                        buffer.addLast(MsgInfo(m, send, done))
                        reportDepth()
                    }
                } else {
                    if (validRate(m)) rate = m["rate"]
                    if (msg.containsKey("reset")) {
                        if (msg.containsKey("flush")) buffer.addLast(MsgInfo(m, send, done))
                    } else {
                        send(m)
                    }
                    reportDepth()
                    startRateInterval()
                    done()
                }
            }
            if (msg.containsKey("flush")) {
                var len = buffer.size.toDouble()
                val flush = msg["flush"]
                if (flush is KgNumber) len = min(floor(flush.value), len)
                if (len == 0.0) {
                    intervalJob?.cancel()
                    intervalJob = null
                } else {
                    while (len > 0) {
                        val info = buffer.removeFirst()
                        info.msg.remove("flush")
                        info.msg.remove("reset")
                        if (info.msg.size > 1) {
                            send(info.msg)
                            info.done()
                        }
                        len -= 1
                    }
                    intervalJob?.cancel()
                    startRateInterval()
                }
                status(dot(buffer.size))
                done()
            }
        } else if (!msg.containsKey("reset")) {
            if (validRate(msg)) rate = msg["rate"]
            if (!lastSent || !rateWindowOpen) {
                markSent()
                send(msg)
            } else if (twoOutputs) {
                send(KgArray(mutableListOf(KgNull, msg)))
            }
            done()
        }

        if (msg.containsKey("reset")) {
            if (msg["flush"] == KgUndefined) {
                intervalJob?.cancel()
                intervalJob = null
                lastSent = false
                rateWindow?.cancel()
            }
            buffer = ArrayDeque()
            rate = fixedrate
            status(NodeStatus("blue", "ring", "0"))
            done()
        }
    }

    /** Records a drop-mode send: the next message passes once more than `rate` ms have elapsed. */
    private fun markSent() {
        lastSent = true
        rateWindow?.cancel()
        val r = rate.toJsNumber()
        if (r <= 0) {
            rateWindowOpen = false
            return
        }
        rateWindowOpen = true
        rateWindow = nodeScope.launch {
            if (r.isNaN() || r > Long.MAX_VALUE / 2) awaitCancellation()
            delay(ceil(r).toLong())
            rateWindowOpen = false
        }
    }

    // ---- burst --------------------------------------------------------------------------------------------------

    private fun inputBurst(msg: KgObject, send: Send, done: Done) {
        if (msg.containsKey("reset")) {
            timers.values.forEach { it.cancel() }
            timers = mutableMapOf()
            inflight = 0
            status(NodeStatus("green", "ring", ""))
            done()
            return
        }
        if (inflight < burst.toJsNumber()) {
            inflight += 1
            send(msg)
            timers[inflight - 1] = nodeScope.jsSetTimeout(timer) {
                if (KgNumber(inflight.toDouble()).looseEquals(burst)) status(NodeStatus("green", "ring", ""))
                inflight -= 1
            }
        } else {
            if (twoOutputs) send(KgArray(mutableListOf(KgNull, msg)))
            status(NodeStatus("red", "dot", ""))
        }
        done()
    }

    // ---- queue / timed (per topic) ------------------------------------------------------------------------------

    private fun queueTick() {
        if (pauseType == KgString("queue")) {
            if (buffer.isNotEmpty()) {
                val info = buffer.removeFirst()
                info.send(info.msg)
                info.done()
            }
        } else {
            while (buffer.isNotEmpty()) {
                val info = buffer.removeFirst()
                info.send(info.msg)
                info.done()
            }
        }
        reportDepth()
    }

    private fun inputQueue(msg: KgObject, send: Send, done: Done) {
        if (validRate(msg) && !rate.strictEquals(msg["rate"])) {
            rate = msg["rate"]
            intervalJob?.cancel()
            startRateInterval() // Node-RED switches to the rate-limit tick here (quirk)
        }
        if (!msg.containsKey("topic")) msg["topic"] = KgString("_none_")
        var hit = false
        for (b in buffer.indices) {
            if (msg["topic"].strictEquals(buffer[b].msg["topic"])) {
                if (twoOutputs) send(KgArray(mutableListOf(KgNull, buffer[b].msg)))
                buffer[b].done()
                buffer[b] = MsgInfo(msg, send, done)
                hit = true
                break
            }
        }
        if (!hit) {
            buffer.addLast(MsgInfo(msg, send, done))
            reportDepth()
        }
        if (msg.containsKey("flush")) {
            var len = buffer.size.toDouble()
            val flush = msg["flush"]
            if (flush is KgNumber) len = floor(flush.value) // Node-RED: Math.min(Math.floor(msg.flush,len))
            while (len > 0) {
                val info =
                    buffer.removeFirstOrNull()
                        ?: throw JsTypeError("Cannot read properties of undefined (reading 'msg')")
                info.msg.remove("flush")
                info.msg.remove("reset")
                if (info.msg.size > 2) {
                    send(info.msg)
                    info.done()
                }
                len -= 1
            }
            status(NodeStatus.Clear)
            done()
        }
        if (msg.containsKey("reset")) {
            while (buffer.isNotEmpty()) buffer.removeFirst().done()
            buffer = ArrayDeque()
            rate = fixedrate
            status(NodeStatus(text = "reset"))
            done()
        }
    }

    private fun dot(n: Int) = NodeStatus("blue", "dot", n.toString())

    public companion object {
        private const val SETTING_MAX_LENGTH = "nodeMessageBufferMaxLength"

        public val type: NodeType = NodeType("delay", "node-red/delay") { DelayNode(it) }
    }
}

private fun KgValue.toJsStringOrNull(): String? = (this as? KgString)?.value

private const val STATUS_THRESHOLD_MS = 1000
private const val DEPTH_REPORT_DELAY_MS = 500.0
