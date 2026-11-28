// detekt: port of Node-RED 19-batch.js; control flow mirrors the upstream code
@file:Suppress("NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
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
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.strictEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.truncate

/**
 * Port of the batch node (`19-batch.js`): groups messages into sequences by count (with overlap and optional
 * `msg.parts` honouring), by time interval, or concatenates complete sequences of the configured topics.
 *
 * Reproduced quirks (D10): in concat mode a buffer overflow fails every pending message (they are matched by the
 * usually undefined `msg.id`) and the already complete groups are still sent afterwards; messages whose topic is
 * not configured are dropped without `done`.
 */
public class BatchNode(env: NodeEnv) : KgNode(env) {
    private val mode = config["mode"].let { if (it.isTruthy()) it.toJsString() else "count" }
    private val honourParts = config["honourParts"].isTruthy()
    private val maxKept = MaxKeptMessages(red)

    private class MsgInfo(val msg: KgObject, val send: Send, val done: Done)

    private var pendingCount = 0
    private var queue = mutableListOf<MsgInfo>()
    private var eof = false

    // count mode
    private val count = config["count"].let { if (it.isTruthy()) it else KgNumber(1.0) }.toJsNumber()
    private val overlap = config["overlap"].let { if (it.isTruthy()) it else KgNumber(0.0) }.toJsNumber()

    // interval mode
    private val interval =
        config["interval"].let { if (it.isTruthy()) it else KgString("0") }.toJsNumber() * MS_PER_SECOND
    private val allowEmptySequence = config["allowEmptySequence"].isTruthy()
    private var timer: Job? = null

    // concat mode
    private val topics: List<KgValue> =
        (config["topics"] as? KgArray)?.items?.map { (it as? KgObject)?.get("topic") ?: KgUndefined }
            ?: emptyList()

    private class TopicGroups {
        val groups = JsMap<Group>()
        val gids = mutableListOf<String>()
    }

    private class Group {
        val msgs = mutableListOf<MsgInfo>()
        var count: KgValue = KgUndefined
    }

    private var pending = JsMap<TopicGroups>()
    private val active: Boolean

    init {
        active = when (mode) {
            "count" -> if (count <= overlap) {
                error(red.t("batch.count.invalid"))
                false
            } else {
                true
            }

            "interval" -> {
                startInterval()
                true
            }

            "concat" -> true

            else -> {
                error(red.t("batch.unexpected"))
                false
            }
        }
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (!active) return
        when (mode) {
            "count" -> countInput(msg, send, done)
            "interval" -> intervalInput(msg, send, done)
            else -> concatInput(msg, send, done)
        }
    }

    private fun countInput(msg: KgObject, send: Send, done: Done) {
        if (msg.containsKey("reset")) {
            queue.forEach { it.done() }
            queue = mutableListOf()
            pendingCount = 0
            done()
            return
        }
        val q = queue
        if (honourParts && msg.containsKey("parts")) {
            val parts = msg["parts"]
            if (jsPlus(field(parts, "index"), KgNumber(1.0)).strictEquals(field(parts, "count"))) eof = true
        }
        q += MsgInfo(msg, send, done)
        pendingCount++
        if (q.size.toDouble() == count || eof) {
            sendMsgs(q, overlap > 0)
            for (i in 0 until (q.size - overlap).toInt().coerceAtLeast(0)) q[i].done()
            queue = if (overlap == 0.0) mutableListOf() else sliceFromEnd(q, overlap)
            pendingCount = 0
            eof = false
        }
        checkOverflow()
    }

    private fun intervalInput(msg: KgObject, send: Send, done: Done) {
        if (msg.containsKey("reset")) {
            timer?.cancel()
            queue.forEach { it.done() }
            queue = mutableListOf()
            pendingCount = 0
            done()
            startInterval()
            return
        }
        queue += MsgInfo(msg, send, done)
        pendingCount++
        checkOverflow()
    }

    private fun checkOverflow() {
        if (maxKept.exceeded(pendingCount)) {
            val last = queue.removeAt(queue.size - 1)
            last.done(red.t("batch.too-many"))
            queue.forEach { it.done() }
            queue = mutableListOf()
            pendingCount = 0
        }
    }

    private fun startInterval() {
        if (interval <= 0) return
        timer = nodeScope.launch {
            while (true) {
                delay(interval.toLong().coerceAtLeast(1))
                sendInterval()
                pendingCount = 0
            }
        }
    }

    private fun sendInterval() {
        val msgInfos = queue
        if (msgInfos.isNotEmpty()) {
            sendMsgs(msgInfos, false)
            msgInfos.forEach { it.done() }
            queue = mutableListOf()
        } else if (allowEmptySequence) {
            send(
                KgObject().also {
                    it["payload"] = KgNull
                    it["parts"] = KgObject().also { p ->
                        p["id"] = KgString(red.util.generateId())
                        p["index"] = KgNumber(0.0)
                        p["count"] = KgNumber(1.0)
                    }
                }
            )
        }
    }

    private fun concatInput(msg: KgObject, send: Send, done: Done) {
        if (msg.containsKey("reset")) {
            doneAllPending()
            pending = JsMap()
            pendingCount = 0
            done()
            return
        }
        val topic = msg["topic"]
        if (topics.none { it.strictEquals(topic) }) return
        val parts = msg["parts"]
        if (!msg.containsKey("parts") || !hasOwn(parts, "id") || !hasOwn(parts, "index") || !hasOwn(parts, "count")) {
            done(red.t("batch.no-parts"))
            return
        }
        val gid = propertyKey(field(parts, "id"))
        val current = pending
        addToTopicGroup(current, propertyKey(topic), gid, MsgInfo(msg, send, done))
        pendingCount++
        if (maxKept.exceeded(pendingCount)) {
            val id = msg["id"]
            current.values().forEach { t ->
                t.groups.values().forEach { g ->
                    g.msgs.forEach { info ->
                        if (info.msg["id"].strictEquals(id)) info.done(red.t("batch.too-many")) else info.done()
                    }
                }
            }
            pending = JsMap()
            pendingCount = 0
        }
        tryConcat(current)
    }

    private fun addToTopicGroup(pending: JsMap<TopicGroups>, topic: String, gid: String, info: MsgInfo) {
        val t = pending[topic] ?: TopicGroups().also { pending[topic] = it }
        val group = t.groups[gid] ?: Group().also {
            t.groups[gid] = it
            t.gids += gid
        }
        group.msgs += info
        if (group.count == KgUndefined &&
            hasOwn(info.msg["parts"], "count")
        ) {
            group.count = field(info.msg["parts"], "count")
        }
    }

    private fun tryConcat(pending: JsMap<TopicGroups>) {
        val keys = topics.map { propertyKey(it) }
        for (topic in keys) {
            val t = pending[topic] ?: return
            val group = t.gids.firstOrNull()?.let { t.groups[it] } ?: return
            if (!group.count.strictEquals(KgNumber(group.msgs.size.toDouble()))) return
        }
        val msgInfos = keys.flatMap { topic -> pending[topic]!!.let { t -> t.groups[t.gids[0]]!!.msgs } }
        for (topic in keys) {
            val t = pending[topic]!!
            if (t.gids.isNotEmpty()) t.groups.remove(t.gids.removeAt(0))
        }
        sendMsgs(msgInfos, true)
        msgInfos.forEach { it.done() }
        pendingCount -= msgInfos.size
    }

    private fun doneAllPending() {
        pending.values().forEach { t -> t.groups.values().forEach { g -> g.msgs.forEach { it.done() } } }
    }

    private fun sendMsgs(msgInfos: List<MsgInfo>, cloneMsg: Boolean) {
        val n = msgInfos.size
        val msgId = msgInfos[0].msg["_msgid"]
        msgInfos.forEachIndexed { i, info ->
            val msg = if (cloneMsg) KgUtil.cloneMessage(info.msg) as KgObject else info.msg
            if (!msg.containsKey("parts")) msg["parts"] = KgObject()
            val parts = msg["parts"]
            if (parts is KgObject) {
                parts["id"] = msgId
                parts["index"] = KgNumber(i.toDouble())
                parts["count"] = KgNumber(n.toDouble())
            }
            info.send(msg)
        }
    }

    override suspend fun onClose(removed: Boolean) {
        timer?.cancel()
        if (mode == "concat") {
            doneAllPending()
            pending = JsMap()
        } else {
            queue.forEach { it.done() }
            queue = mutableListOf()
        }
        pendingCount = 0
    }

    public companion object {
        public val type: NodeType = NodeType("batch", "node-red/batch") { BatchNode(it) }

        private fun field(value: KgValue, name: String): KgValue = if (value is KgObject) {
            value[name]
        } else {
            if (value == KgUndefined || value == KgNull) {
                throw io.github.valtechmobility.knotengruen.core.model.JsTypeError(
                    "Cannot read properties of ${value.toJsString()} (reading '$name')"
                )
            }
            KgUndefined
        }

        /** JS `array.slice(-n)`. */
        private fun <T> sliceFromEnd(list: List<T>, n: Double): MutableList<T> {
            val start = truncate(-n).let {
                if (it <
                    0
                ) {
                    (list.size + it).coerceAtLeast(0.0)
                } else {
                    it.coerceAtMost(list.size.toDouble())
                }
            }
            return list.subList(start.toInt(), list.size).toMutableList()
        }
    }
}
