// detekt: port of Node-RED 17-split.js (join); control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.Done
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
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Port of the join node (`17-split.js`). Modes: `auto` (rebuilds what split produced, using `msg.parts`) and
 * `custom` (builds a string, Buffer, array, key/value object or merged object after a count, a timeout or
 * `msg.complete`; honours `msg.reset`, `msg.restartTimeout` and `accumulate`).
 * The `reduce` mode needs JSONata and fails every message with "unsupported: jsonata" (docs/project/DECISIONS.md).
 *
 * Message objects are merged into the group with JS `Object.assign` semantics (shared references), as in Node-RED.
 */
public class JoinNode(env: NodeEnv) : KgNode(env) {
    private val mode = config["mode"].stringOr("auto")
    private val propertyType = config["propertyType"].stringOr("msg")
    private val property = if (propertyType == "full") "payload" else config["property"].stringOr("payload")
    private val key = config["key"].stringOr("topic")
    internal val timer: Double = if (mode == "auto") 0.0 else (config["timeout"].orZero()).toJsNumber() * MS_PER_SECOND
    internal val count: Double = config["count"].orZero().toJsNumber()
    private val joiner: KgValue
    private val useparts: Boolean = config["useparts"].let { it == KgUndefined || it.isTruthy() }
    internal val build = config["build"].stringOr("array")
    private val accumulate = config["accumulate"] == KgBool(true)

    private var inflight = JsMap<Group>()

    init {
        val raw = config["joiner"].let { if (it.isTruthy()) it else KgString("") }
        joiner = when (config["joinerType"].stringOr("str")) {
            "str" -> {
                if (raw !is KgString) throw JsTypeError("this.joiner.replace is not a function")
                KgString(
                    raw.value.replace("\\n", "\n").replace("\\r", "\r").replace("\\t", "\t").replace("\\e", "e")
                        .replace("\\f", "\u000C").replace("\\0", "\u0000")
                )
            }

            "bin" -> {
                val text = config["joiner"].let { if (it.isTruthy()) it.toJsString() else "[]" }
                val array = KgJson.parse(text)
                if (array !is KgArray) throw IllegalArgumentException("not an array")
                KgBuffer(bufferFrom(array))
            }

            else -> raw
        }
    }

    private class Group(
        var payload: KgValue,
        var targetCount: KgValue,
        val type: KgValue,
        var msg: KgObject,
        var send: Send,
    ) {
        var currentCount = 0
        val dones = mutableListOf<Done>()
        var joinChar: KgValue = KgUndefined
        var arrayLen: KgValue = KgUndefined
        var bufferLen = 0.0
        var timeout: Job? = null
        var prop: KgValue = KgUndefined

        /** Non-index properties assigned to an array payload (invisible in the output, but counted like JS). */
        val extra = LinkedHashMap<String, KgValue>()
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        try {
            handle(msg, send, done)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            done(e)
        }
    }

    private fun handle(msg: KgObject, send: Send, done: Done) {
        var property: KgValue
        var partId = "_"
        if (propertyType == "full") {
            property = msg
        } else {
            try {
                property = MessageProperty.get(msg, this.property)
            } catch (ignored: Exception) {
                warn("Message property ${this.property} not found")
                done()
                return
            }
        }

        if (mode == "auto" && (!msg.containsKey("parts") || !hasOwn(msg["parts"], "id"))) {
            if (msg.containsKey("reset")) {
                inflight = JsMap()
            } else {
                warn("Message missing msg.parts property - cannot join in 'auto' mode")
            }
            done()
            return
        }

        if (mode == "custom" && msg.containsKey("parts") && !useparts) {
            val parts = msg["parts"]
            if (hasOwn(parts, "parts")) {
                msg["parts"] = KgObject().also { it["parts"] = field(parts, "parts") }
            } else {
                msg.remove("parts")
            }
        }

        val payloadType: KgValue
        var propertyKey: KgValue = KgUndefined
        var targetCount: KgValue
        val joinChar: KgValue
        var arrayLen: KgValue = KgUndefined
        var propertyIndex: KgValue = KgUndefined
        when (mode) {
            "auto" -> {
                val parts = msg["parts"]
                partId = propertyKey(field(parts, "id"))
                payloadType = field(parts, "type")
                targetCount = field(parts, "count")
                joinChar = field(parts, "ch")
                propertyKey = field(parts, "key")
                arrayLen = field(parts, "len")
                propertyIndex = field(parts, "index")
                val prop = field(parts, "property")
                property = MessageProperty.get(msg, if (prop.isTruthy()) prop.toJsString() else "payload")
            }

            "reduce" -> {
                done(UnsupportedFeatureException("jsonata"))
                return
            }

            else -> {
                payloadType = KgString(build)
                targetCount = KgNumber(count)
                joinChar = joiner
                if (config["count"] == KgString("") && msg.containsKey("parts")) {
                    val parts = msg["parts"]
                    targetCount = field(parts, "count").let { if (it.isTruthy()) it else KgNumber(0.0) }
                    if (hasOwn(parts, "id")) partId = propertyKey(field(parts, "id"))
                }
                if (build == "object") propertyKey = MessageProperty.get(msg, key)
            }
        }

        if (msg.containsKey("restartTimeout")) {
            inflight[partId]?.let { group ->
                group.timeout?.cancel()
                if (timer > 0) group.timeout = startTimer(partId)
            }
        }

        if (msg.containsKey("reset")) {
            inflight[partId]?.let { group ->
                group.timeout?.cancel()
                group.dones.forEach { it() }
                inflight.remove(partId)
            }
            done()
            return
        }

        if (payloadType == OBJECT &&
            (propertyKey == KgNull || propertyKey == KgUndefined || propertyKey == KgString(""))
        ) {
            if (mode == "auto") {
                warn("Message missing 'msg.parts.key' property - cannot add to object")
            } else if (msg.containsKey("complete")) {
                inflight[partId]?.let { group ->
                    group.msg["complete"] = msg["complete"]
                    group.send = send
                    completeSend(partId)
                }
            } else {
                warn("Message missing key property 'msg.$key' - cannot add to object")
            }
            done()
            return
        }

        // Hardening (SEQ-1): Node-RED builds sparse JS arrays; never materialise huge dense group arrays
        arrayLimitError(inflight[partId]?.payload, payloadType, propertyKey, property, propertyIndex)?.let {
            done(it)
            return
        }

        if (!inflight.containsKey(partId)) {
            val clone = KgUtil.cloneMessage(msg) as KgObject
            val group = if (payloadType == OBJECT || payloadType == KgString("merged")) {
                Group(KgObject(), targetCount, OBJECT, clone, send)
            } else {
                Group(KgArray(), targetCount, payloadType, clone, send).also {
                    when (payloadType) {
                        KgString("string") -> it.joinChar = joinChar

                        KgString("array") -> it.arrayLen = arrayLen

                        KgString("buffer") -> {
                            it.bufferLen = 0.0
                            it.joinChar = joinChar
                        }

                        else -> {}
                    }
                }
            }
            inflight[partId] = group
            if (timer > 0) group.timeout = startTimer(partId)
            group.prop = if (mode == "auto") field(msg["parts"], "property") else KgString(this.property)
        }
        val group = inflight[partId]!!
        group.dones += done

        if (payloadType == KgString("buffer") && property != KgUndefined) {
            if (property is KgBuffer || property is KgString || property is KgArray) {
                group.bufferLen += jsLength(property)
            } else {
                done(red.t("join.errors.invalid-type", mapOf("error" to property.jsTypeOf())))
                return
            }
        }
        when (payloadType) {
            OBJECT -> {
                assign(group, propertyKey(propertyKey), property)
                group.currentCount = keyCount(group)
            }

            KgString("merged") -> {
                if (property is KgArray || property.jsTypeOf() != "object") {
                    if (!msg.containsKey("complete")) warn("Cannot merge non-object types")
                } else {
                    ownEntries(property).forEach { (k, v) -> if (k != "_msgid") assign(group, k, v) }
                    group.currentCount = keyCount(group)
                }
            }

            else -> {
                if (!jsIsNaN(propertyIndex)) {
                    val k = propertyKey(propertyIndex)
                    val existing = lookup(group, k)
                    if (existing == KgUndefined || existing == KgNull) group.currentCount++
                    assign(group, k, property)
                } else if (property != KgUndefined) {
                    val payload = group.payload as? KgArray ?: throw JsTypeError("group.payload.push is not a function")
                    payload.items += property
                    group.currentCount++
                }
            }
        }
        msg.entries().forEach { (k, v) -> group.msg[k] = v }
        group.send = send
        var tcnt = group.targetCount
        if (msg.containsKey("parts")) {
            tcnt = if (group.targetCount.isTruthy()) group.targetCount else field(msg["parts"], "count")
            group.targetCount = tcnt
        }
        val target = toPrimitive(tcnt).toJsNumber()
        if ((target > 0 && group.currentCount >= target) || msg.containsKey("complete")) completeSend(partId)
    }

    /**
     * Hardening (SEQ-1): an index ≥ [MAX_GROUP_INDEX] fails, and so does growing the group arrays of this node beyond
     * [MAX_GROUP_INDEX] entries in total (many groups with large indices).
     */
    private fun arrayLimitError(
        payload: KgValue?,
        payloadType: KgValue,
        propertyKey: KgValue,
        property: KgValue,
        propertyIndex: KgValue,
    ): Exception? {
        val index = highestArrayIndex(payload, payloadType, propertyKey, property, propertyIndex) ?: return null
        if (index >= MAX_GROUP_INDEX) return UnsupportedFeatureException("sparse array index $index")
        val size = (payload as? KgArray)?.size ?: 0
        if (index < size) return null
        val used = inflight.values().sumOf { (it.payload as? KgArray)?.size ?: 0 }
        return if (used + index + 1 - size > MAX_GROUP_INDEX) {
            UnsupportedFeatureException("join group arrays with more than $MAX_GROUP_INDEX entries in total")
        } else {
            null
        }
    }

    private fun startTimer(partId: String): Job = nodeScope.launch {
        delay(timer.toLong().coerceAtLeast(1))
        try {
            completeSend(partId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error(e)
        }
    }

    private fun completeSend(partId: String) {
        val group = inflight[partId] ?: throw JsTypeError("Cannot read properties of undefined (reading 'timeout')")
        group.timeout?.cancel()
        if (mode == "auto" || !accumulate || group.msg.containsKey("complete")) inflight.remove(partId)
        if (group.type == KgString("array") && jsGreater(group.arrayLen, KgNumber(1.0))) {
            val flat = KgArray()
            items(group.payload).forEach { n ->
                if (n == KgUndefined) return@forEach
                if (n is KgArray) flat.items += n.items else flat.items += n
            }
            group.payload = flat
        } else if (group.type == KgString("buffer")) {
            group.payload = KgBuffer(concatBuffers(group))
        }

        val prop = group.prop.let { if (it.isTruthy()) it.toJsString() else "payload" }
        if (group.type == KgString("string")) {
            val sep = when (val ch = group.joinChar) {
                is KgString -> ch.value

                KgUndefined, KgNull -> throw JsTypeError(
                    "Cannot read properties of ${ch.toJsString()} (reading 'toString')"
                )

                else -> ch.toJsString()
            }
            val text = items(group.payload).joinToString(sep) {
                if (it == KgUndefined ||
                    it == KgNull
                ) {
                    ""
                } else {
                    it.toJsString()
                }
            }
            MessageProperty.set(group.msg, prop, KgString(text))
        } else {
            if (propertyType == "full") group.msg = KgUtil.cloneMessage(group.msg) as KgObject
            MessageProperty.set(group.msg, prop, group.payload)
        }
        val parts = group.msg["parts"]
        if (group.msg.containsKey("parts") && hasOwn(parts, "parts")) {
            group.msg["parts"] = field(parts, "parts")
        } else {
            group.msg.remove("parts")
        }
        group.msg.remove("complete")
        group.send(KgUtil.cloneMessage(group.msg))
        val dones = group.dones.toList()
        group.dones.clear()
        dones.forEach { it() }
    }

    private fun concatBuffers(group: Group): ByteArray {
        val out = mutableListOf<ByteArray>()
        val list = items(group.payload)
        val total: Int
        if (group.joinChar != KgUndefined) {
            val joinBuffer = bufferFrom(group.joinChar)
            var len = 0
            list.forEachIndexed { i, item ->
                if (i > 0) {
                    out += joinBuffer
                    len += joinBuffer.size
                }
                val bytes = if (item is KgBuffer) item.bytes else bufferFrom(item)
                out += bytes
                len += bytes.size
            }
            total = len
        } else {
            list.forEachIndexed { i, item ->
                out += (item as? KgBuffer)?.bytes ?: throw JsTypeError(
                    "The \"list[$i]\" argument must be an instance of Buffer or Uint8Array. Received ${describeReceived(
                        item
                    )}"
                )
            }
            total = group.bufferLen.toInt()
        }
        val result = ByteArray(total)
        var pos = 0
        for (b in out) {
            if (pos >= total) break
            val n = minOf(b.size, total - pos)
            b.copyInto(result, pos, 0, n)
            pos += n
        }
        return result
    }

    override suspend fun onClose(removed: Boolean) {
        inflight.values().forEach { group ->
            group.timeout?.cancel()
            group.dones.forEach { it() }
        }
    }

    public companion object {
        // Node-RED ships join in 17-split.js
        public val type: NodeType = NodeType("join", "node-red/split") { JoinNode(it) }

        private val OBJECT = KgString("object")

        /** Largest group array index join materialises (like the property-path limit of core-model). */
        private const val MAX_GROUP_INDEX = 1 shl 20

        private fun KgValue.stringOr(default: String) = if (isTruthy()) toJsString() else default
        private fun KgValue.orZero(): KgValue = if (isTruthy()) this else KgNumber(0.0)

        /** `value[name]` for a value read from a message; null/undefined throw like JS. */
        private fun field(value: KgValue, name: String): KgValue = when (value) {
            KgUndefined, KgNull -> throw JsTypeError(
                "Cannot read properties of ${value.toJsString()} (reading '$name')"
            )

            is KgObject -> value[name]

            else -> KgUndefined
        }

        private fun items(payload: KgValue): List<KgValue> = when (payload) {
            is KgArray -> payload.items
            is KgBuffer -> payload.bytes.map { KgNumber((it.toInt() and BYTE_MASK).toDouble()) }
            else -> emptyList()
        }

        private fun ownEntries(value: KgValue): List<Pair<String, KgValue>> = when (value) {
            is KgObject -> value.entries()

            is KgBuffer -> value.bytes.mapIndexed { i, b ->
                i.toString() to KgNumber((b.toInt() and BYTE_MASK).toDouble())
            }

            else -> emptyList()
        }

        private fun lookup(group: Group, key: String): KgValue = when (val p = group.payload) {
            is KgObject -> p[key]

            is KgArray -> arrayIndex(key)?.let { p[it] } ?: (group.extra[key] ?: KgUndefined)

            is KgBuffer -> arrayIndex(key)?.let { i ->
                if (i <
                    p.bytes.size
                ) {
                    KgNumber((p.bytes[i].toInt() and BYTE_MASK).toDouble())
                } else {
                    null
                }
            }
                ?: KgUndefined

            else -> KgUndefined
        }

        /**
         * The highest array index this message would write into the group array (the existing group's [payload], or
         * the array a new non-object group starts with), or null.
         */
        private fun highestArrayIndex(
            payload: KgValue?,
            payloadType: KgValue,
            propertyKey: KgValue,
            property: KgValue,
            propertyIndex: KgValue,
        ): Int? {
            val isObjectType = payloadType == OBJECT || payloadType == KgString("merged")
            if (!(payload is KgArray || (payload == null && !isObjectType))) return null
            val keys = when {
                payloadType == OBJECT -> listOf(propertyKey(propertyKey))
                payloadType == KgString("merged") -> ownEntries(property).map { it.first }
                jsIsNaN(propertyIndex) -> emptyList()
                else -> listOf(propertyKey(propertyIndex))
            }
            return keys.mapNotNull { arrayIndex(it) }.maxOrNull()
        }

        private fun assign(group: Group, key: String, value: KgValue) {
            when (val p = group.payload) {
                is KgObject -> p[key] = value

                is KgArray -> {
                    val i = arrayIndex(key)
                    if (i == null) {
                        group.extra[key] = value
                    } else {
                        if (i >= MAX_GROUP_INDEX) throw UnsupportedFeatureException("sparse array index $i")
                        while (p.items.size <= i) p.items += KgUndefined
                        p.items[i] = value
                    }
                }

                is KgBuffer -> arrayIndex(key)?.let { i ->
                    if (i <
                        p.bytes.size
                    ) {
                        p.bytes[i] =
                            value.toJsNumber().let { d -> if (d.isNaN()) 0 else d.toLong().toInt() }.toByte()
                    }
                }

                else -> {}
            }
        }

        /** `Object.keys(group.payload).length`. */
        private fun keyCount(group: Group): Int = when (val p = group.payload) {
            is KgObject -> p.size
            is KgArray -> p.items.count { it != KgUndefined } + group.extra.size
            is KgBuffer -> p.bytes.size
            else -> 0
        }
    }
}
