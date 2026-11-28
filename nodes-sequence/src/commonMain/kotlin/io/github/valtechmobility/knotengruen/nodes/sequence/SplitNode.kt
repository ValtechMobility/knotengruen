// detekt: port of Node-RED 17-split.js (split); control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod")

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
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsErrorToString
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * Port of the split node (`17-split.js`). Splits strings (by delimiter or fixed length), Buffers, arrays and objects
 * into a message sequence with `msg.parts`; stream mode carries the remainder over to the next message.
 *
 * Reproduced quirks (D10): a message whose property is undefined is dropped without calling `done`; the last part of
 * a Buffer split by delimiter gets `parts.count = index + 1` and bumps the counter twice; in stream mode `done` of
 * a message is deferred until a part containing its data is sent.
 * Deviation: an empty binary delimiter (`[]`) never matches (Node-RED loops forever).
 */
public class SplitNode(env: NodeEnv) : KgNode(env) {
    private val stream = config["stream"] == KgBool(true)
    private val spltType = config["spltType"].takeIf { it.isTruthy() }?.toJsString() ?: "str"
    private val addname = config["addname"].takeIf { it.isTruthy() }?.toJsString() ?: ""
    private val property = config["property"].takeIf { it.isTruthy() }?.toJsString() ?: "payload"

    /** Delimiter text (str), delimiter bytes (bin) or chunk length (len). */
    private var splitString: String? = null
    private var splitBytes: ByteArray? = null
    private var splitLength = 0
    private var spltBuffer: KgValue = KgUndefined
    private var arraySplt = 1
    private val valid: Boolean

    private var c = 0
    private var buffer = ByteArray(0)
    private var remainder: String? = null
    private var pendingDones = mutableListOf<Done>()

    init {
        valid = try {
            configure()
            true
        } catch (e: Exception) {
            error("Invalid split property: " + jsErrorToString(e))
            false
        }
    }

    private fun configure() {
        val splt = config["splt"]
        when (spltType) {
            "str" -> {
                val raw = if (splt.isTruthy()) splt else KgString("\\n")
                if (raw !is KgString) throw JsTypeError("(n.splt || \"\\n\").replace is not a function")
                splitString = raw.value.replace("\\n", "\n").replace("\\r", "\r").replace("\\t", "\t")
                    .replace("\\e", "e").replace("\\f", "\u000C").replace("\\0", "\u0000")
            }

            "bin" -> {
                val array = KgJson.parse(splt.toJsString())
                if (array !is KgArray) throw IllegalArgumentException("not an array")
                splitBytes = bufferFrom(array)
                spltBuffer = array
            }

            "len" -> {
                val len = jsParseInt(splt)
                if (len.isNaN() || len < 1) throw IllegalArgumentException("invalid split length: ${splt.toJsString()}")
                splitLength = len.toInt()
            }
        }
        val arrayRaw = config["arraySplt"]
        val arrayLen = if (arrayRaw == KgUndefined) 1.0 else jsParseInt(arrayRaw)
        if (arrayLen.isNaN() ||
            arrayLen < 1
        ) {
            throw IllegalArgumentException("invalid array split length: ${arrayRaw.toJsString()}")
        }
        arraySplt = arrayLen.toInt()
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (!valid) return
        var value = MessageProperty.get(msg, property)
        if (value == KgUndefined) return
        val parts = KgObject()
        if (msg.containsKey("parts")) parts["parts"] = msg["parts"]
        msg["parts"] = parts
        parts["id"] = KgString(red.util.generateId())
        if (property != "payload") parts["property"] = KgString(property)
        msg.remove("_msgid")
        when {
            value is KgString -> {
                value = KgString((remainder ?: "") + value.value)
                parts["type"] = KgString("string")
                if (spltType == "len") {
                    splitStringByLength(msg, parts, value.value, send, done)
                } else {
                    val array: List<String> = when (spltType) {
                        "bin" -> {
                            parts["ch"] = spltBuffer
                            jsSplit(value.value, KgBuffer(splitBytes!!).toJsString())
                        }

                        "str" -> {
                            parts["ch"] = KgString(splitString!!)
                            jsSplit(value.value, splitString!!)
                        }

                        else -> emptyList()
                    }
                    sendArray(msg, parts, array, send)
                    done()
                }
            }

            value is KgArray -> {
                parts["type"] = KgString("array")
                val count = chunkCount(value.size, arraySplt)
                parts["count"] = KgNumber(count.toDouble())
                parts["len"] = KgNumber(arraySplt.toDouble())
                val newMsg = KgUtil.cloneMessage(msg) as KgObject
                var pos = 0
                for (i in 0 until count) {
                    val chunk =
                        KgArray(
                            value.items.subList(
                                pos.coerceAtMost(value.size),
                                (pos + arraySplt).coerceAtMost(value.size)
                            ).toMutableList()
                        )
                    MessageProperty.set(newMsg, property, if (arraySplt == 1) chunk[0] else chunk)
                    (newMsg["parts"] as KgObject)["index"] = KgNumber(i.toDouble())
                    pos += arraySplt
                    send(KgUtil.cloneMessage(newMsg))
                }
                done()
            }

            value is KgBuffer -> {
                parts["type"] = KgString("buffer")
                val buff = buffer + value.bytes
                if (spltType == "len") {
                    splitBufferByLength(msg, parts, buff, send, done)
                } else {
                    splitBufferByDelimiter(msg, parts, buff, send, done)
                }
            }

            value is KgNull -> throw JsTypeError("Cannot convert undefined or null to object")

            value.isObjectLike() -> {
                val keys = (value as? KgObject)?.keys().orEmpty()
                parts["type"] = KgString("object")
                keys.forEachIndexed { j, key ->
                    MessageProperty.set(msg, property, (value as KgObject)[key])
                    if (addname != "") MessageProperty.set(msg, addname, KgString(key))
                    parts["key"] = KgString(key)
                    parts["index"] = KgNumber(j.toDouble())
                    parts["count"] = KgNumber(keys.size.toDouble())
                    send(KgUtil.cloneMessage(msg))
                }
                done()
            }

            else -> done()
        }
    }

    private fun sendArray(msg: KgObject, parts: KgObject, array: List<String>, send: Send) {
        var i = 0
        while (i < array.size - 1) {
            MessageProperty.set(msg, property, KgString(array[i]))
            parts["index"] = KgNumber((c++).toDouble())
            if (!stream) parts["count"] = KgNumber(array.size.toDouble())
            send(KgUtil.cloneMessage(msg))
            i++
        }
        val last: KgValue = array.getOrNull(i)?.let { KgString(it) } ?: KgUndefined
        if (!stream) {
            MessageProperty.set(msg, property, last)
            parts["index"] = KgNumber((c++).toDouble())
            parts["count"] = KgNumber(array.size.toDouble())
            send(KgUtil.cloneMessage(msg))
            c = 0
        } else {
            remainder = array.getOrNull(i)
        }
    }

    private fun splitStringByLength(msg: KgObject, parts: KgObject, data: String, send: Send, done: Done) {
        parts["ch"] = KgString("")
        parts["len"] = KgNumber(splitLength.toDouble())
        val count = chunkCount(data.length, splitLength)
        if (!stream) {
            parts["count"] = KgNumber(count.toDouble())
            c = 0
        }
        var pos = 0
        for (i in 0 until count - 1) {
            MessageProperty.set(
                msg,
                property,
                KgString(data.substring(pos, (pos + splitLength).coerceAtMost(data.length)))
            )
            parts["index"] = KgNumber((c++).toDouble())
            pos += splitLength
            send(KgUtil.cloneMessage(msg))
        }
        if (count > 1) flushPendingDones()
        val rest = data.substring(pos.coerceAtMost(data.length))
        remainder = rest
        if (!stream || rest.length == splitLength) {
            MessageProperty.set(msg, property, KgString(rest))
            parts["index"] = KgNumber((c++).toDouble())
            send(KgUtil.cloneMessage(msg))
            flushPendingDones()
            done()
            remainder = ""
        } else {
            pendingDones += done
        }
    }

    private fun splitBufferByLength(msg: KgObject, parts: KgObject, buff: ByteArray, send: Send, done: Done) {
        val count = chunkCount(buff.size, splitLength)
        if (!stream) {
            parts["count"] = KgNumber(count.toDouble())
            c = 0
        }
        var pos = 0
        parts["len"] = KgNumber(splitLength.toDouble())
        for (i in 0 until count - 1) {
            MessageProperty.set(
                msg,
                property,
                KgBuffer(buff.copyOfRange(pos, (pos + splitLength).coerceAtMost(buff.size)))
            )
            parts["index"] = KgNumber((c++).toDouble())
            pos += splitLength
            send(KgUtil.cloneMessage(msg))
        }
        if (count > 1) flushPendingDones()
        buffer = buff.copyOfRange(pos.coerceAtMost(buff.size), buff.size)
        if (!stream || buffer.size == splitLength) {
            MessageProperty.set(msg, property, KgBuffer(buffer))
            parts["index"] = KgNumber((c++).toDouble())
            send(KgUtil.cloneMessage(msg))
            flushPendingDones()
            done()
            buffer = ByteArray(0)
        } else {
            pendingDones += done
        }
    }

    private fun splitBufferByDelimiter(msg: KgObject, parts: KgObject, buff: ByteArray, send: Send, done: Done) {
        when (spltType) {
            "bin" -> parts["ch"] = spltBuffer
            "str" -> parts["ch"] = KgString(splitString!!)
        }
        val needle: ByteArray = when (spltType) {
            "bin" -> splitBytes!!

            "str" -> KgUtil.ensureBuffer(KgString(splitString!!)).bytes

            else -> throw JsTypeError(
                "The \"value\" argument must be one of type number or string or an instance of Buffer or Uint8Array. " +
                    "Received undefined"
            )
        }
        // JS advances by `node.splt.length`: UTF-16 length for a string delimiter, byte length for a Buffer
        val advance = if (spltType == "str") splitString!!.length else needle.size
        var count = 0
        var pos = indexOf(buff, needle, 0)
        while (pos > -1) {
            count++
            pos = indexOf(buff, needle, pos + advance)
        }
        count++
        if (!stream) {
            parts["count"] = KgNumber(count.toDouble())
            c = 0
        }
        var p = 0
        pos = indexOf(buff, needle, 0)
        while (pos > -1) {
            MessageProperty.set(msg, property, KgBuffer(buff.copyOfRange(p.coerceAtMost(pos), pos)))
            parts["index"] = KgNumber((c++).toDouble())
            send(KgUtil.cloneMessage(msg))
            p = pos + advance
            pos = indexOf(buff, needle, p)
        }
        if (count > 1) flushPendingDones()
        if (!stream && p < buff.size) {
            MessageProperty.set(msg, property, KgBuffer(buff.copyOfRange(p, buff.size)))
            parts["index"] = KgNumber((c++).toDouble())
            parts["count"] = KgNumber((c++).toDouble())
            send(KgUtil.cloneMessage(msg))
            flushPendingDones()
        } else {
            buffer = if (p < buff.size) buff.copyOfRange(p, buff.size) else ByteArray(0)
            if (buffer.isNotEmpty()) pendingDones += done
        }
        if (buffer.isEmpty()) done()
    }

    private fun flushPendingDones() {
        val dones = pendingDones
        pendingDones = mutableListOf()
        dones.forEach { it() }
    }

    public companion object {
        public val type: NodeType = NodeType("split", "node-red/split") { SplitNode(it) }

        /** `Buffer.indexOf(needle, from)`; an empty needle never matches (see class doc). */
        internal fun indexOf(haystack: ByteArray, needle: ByteArray, from: Int): Int {
            if (needle.isEmpty()) return -1
            var i = from.coerceAtLeast(0)
            while (i + needle.size <= haystack.size) {
                var match = true
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) {
                        match = false
                        break
                    }
                }
                if (match) return i
                i++
            }
            return -1
        }

        /** JS `String.prototype.split(separator)`. */
        internal fun jsSplit(value: String, separator: String): List<String> =
            if (separator.isEmpty()) value.map { it.toString() } else value.split(separator)
    }
}

private fun KgValue.isObjectLike(): Boolean =
    this !is KgString && this !is KgNumber && this !is KgBool && this != KgUndefined
