// detekt: port of Node-RED 18-sort.js; V8 sort threshold; control flow mirrors the upstream code
@file:Suppress("NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.strictEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * Port of the sort node (`18-sort.js`): sorts an array property of a message, or a message sequence (by
 * `msg.parts.id`) by a message property, with JS comparison semantics and V8's sort order.
 * Sorting by a JSONata expression fails every message with "unsupported: jsonata" (docs/project/DECISIONS.md).
 *
 * Reproduced quirk (D10): if reading the sequence key throws, the group is dropped without `done` and the node
 * reports `TypeError: Cannot read properties of undefined (reading 'catch')`.
 */
public class SortNode(env: NodeEnv) : KgNode(env) {
    private val ascending = config["order"].let { if (it.isTruthy()) it.toJsString() else "ascending" } == "ascending"
    private val asNum = config["as_num"].isTruthy()
    private val targetProp = config["target"].let { if (it.isTruthy()) it.toJsString() else "payload" }
    private val targetIsProp = config["targetType"] == KgString("msg")
    private val keyIsExp = (if (targetIsProp) config["msgKeyType"] else config["seqKeyType"]) == KgString("jsonata")
    private val keyProp = config["seqKey"].let { if (it.isTruthy()) it.toJsString() else "payload" }
    private val maxKept = MaxKeptMessages(red)

    private class MsgInfo(val msg: KgObject, val send: Send, val done: Done)
    private class Group(val seqNo: Int) {
        var count: KgValue = KgUndefined
        val msgInfos = mutableListOf<MsgInfo>()
    }

    private val pending = JsMap<Group>()
    private var pendingCount = 0
    private var pendingId = 0

    private fun compare(x: KgValue, y: KgValue): Int {
        val xp = if (asNum) KgNumber(x.toJsNumber()) else x
        val yp = if (asNum) KgNumber(y.toJsNumber()) else y
        val dir = if (ascending) 1 else -1
        if (xp.strictEquals(yp)) return 0
        if (jsGreater(xp, yp)) return dir
        return -dir
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (keyIsExp) {
            done(UnsupportedFeatureException("jsonata"))
            return
        }
        if (targetIsProp) {
            if (sortMessageProperty(msg)) send(msg)
            done()
            return
        }
        val parts = msg["parts"]
        if (parts !is KgObject || !parts.containsKey("id") || !parts.containsKey("index")) {
            done()
            return
        }
        val gid = propertyKey(parts["id"])
        val group = pending[gid] ?: Group(pendingId++).also { pending[gid] = it }
        group.msgInfos += MsgInfo(msg, send, done)
        if (parts.containsKey("count")) group.count = parts["count"]
        pendingCount++
        if (group.count.strictEquals(KgNumber(group.msgInfos.size.toDouble()))) {
            pending.remove(gid)
            sortMessageGroup(group)
            pendingCount -= group.msgInfos.size
        } else if (maxKept.exceeded(pendingCount)) {
            pendingCount -= removeOldestPending()
        }
    }

    private fun sortMessageGroup(group: Group) {
        val sorted = try {
            jsSort(group.msgInfos) { a, b ->
                compare(MessageProperty.get(a.msg, keyProp), MessageProperty.get(b.msg, keyProp))
            }
        } catch (ignored: Exception) {
            throw JsTypeError("Cannot read properties of undefined (reading 'catch')")
        }
        sorted.forEachIndexed { i, info ->
            (info.msg["parts"] as KgObject)["index"] = KgNumber(i.toDouble())
            info.send(info.msg)
            info.done()
        }
    }

    private fun sortMessageProperty(msg: KgObject): Boolean {
        val data = MessageProperty.get(msg, targetProp) as? KgArray ?: return false
        val defined = data.items.filter { it != KgUndefined }
        val sorted = try {
            jsSort(defined, ::compare)
        } catch (ignored: Exception) {
            return false
        }
        val undefinedCount = data.size - defined.size
        data.items.clear()
        data.items += sorted
        repeat(undefinedCount) { data.items += KgUndefined }
        return true
    }

    private fun removeOldestPending(): Int {
        val oldestKey = pending.keys().minByOrNull { pending[it]!!.seqNo } ?: return 0
        val oldest = pending[oldestKey]!!
        oldest.msgInfos.last().done(red.t("sort.too-many"))
        oldest.msgInfos.dropLast(1).forEach { it.done() }
        pending.remove(oldestKey)
        return oldest.msgInfos.size
    }

    override suspend fun onClose(removed: Boolean) {
        for (key in pending.keys()) {
            log(red.t("sort.clear"))
            pending[key]!!.msgInfos.forEach { it.done() }
            pending.remove(key)
        }
        pendingCount = 0
    }

    public companion object {
        public val type: NodeType = NodeType("sort", "node-red/sort") { SortNode(it) }

        /**
         * `Array.prototype.sort` with V8's algorithm for arrays shorter than 64 (run detection + binary insertion,
         * so inconsistent comparators give V8's result) and a stable merge sort otherwise.
         */
        internal fun <T> jsSort(items: List<T>, cmp: (T, T) -> Int): List<T> {
            val a = items.toMutableList()
            val n = a.size
            if (n < 2) return a
            if (n >= MERGE_SORT_THRESHOLD) return mergeSort(a, cmp)
            var run = 1
            var descending = false
            if (n > 1) {
                run = 2
                descending = cmp(a[1], a[0]) < 0
                var previous = a[1]
                for (idx in 2 until n) {
                    val current = a[idx]
                    val order = cmp(current, previous)
                    if (if (descending) order >= 0 else order < 0) break
                    previous = current
                    run++
                }
                if (descending) a.subList(0, run).reverse()
            }
            for (start in run until n) {
                var left = 0
                var right = start
                val pivot = a[start]
                while (left < right) {
                    val mid = left + ((right - left) shr 1)
                    if (cmp(pivot, a[mid]) < 0) right = mid else left = mid + 1
                }
                for (p in start downTo left + 1) a[p] = a[p - 1]
                a[left] = pivot
            }
            return a
        }

        private fun <T> mergeSort(a: List<T>, cmp: (T, T) -> Int): List<T> {
            if (a.size < 2) return a
            val mid = a.size / 2
            val left = mergeSort(a.subList(0, mid), cmp)
            val right = mergeSort(a.subList(mid, a.size), cmp)
            val out = ArrayList<T>(a.size)
            var i = 0
            var j = 0
            while (i < left.size && j < right.size) {
                if (cmp(left[i], right[j]) <= 0) out += left[i++] else out += right[j++]
            }
            while (i < left.size) out += left[i++]
            while (j < right.size) out += right[j++]
            return out
        }
    }
}

private const val MERGE_SORT_THRESHOLD = 64
