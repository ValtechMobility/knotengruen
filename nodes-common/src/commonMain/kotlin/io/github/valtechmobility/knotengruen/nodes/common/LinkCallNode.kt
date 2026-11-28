package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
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
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Port of `LinkCallNode` (`60-link.js`): passes the message to a `link in` node (static id or, with
 * `linkType: "dynamic"`, `msg.target` as id or name) and waits for a `link out` in `return` mode to hand it back.
 * Without a return within `timeout` seconds (default 30) the node reports `"timeout"` with the original message.
 */
public class LinkCallNode(env: NodeEnv) : KgNode(env) {
    private class MessageEvent(val msg: KgObject, val send: Send, val done: Done, val timer: Job)

    private val staticTarget: KgValue = when (val links = config["links"]) {
        is KgString -> links

        is KgArray -> links[0]

        KgUndefined, io.github.valtechmobility.knotengruen.core.model.KgNull ->
            throw JsTypeError("Cannot read properties of ${links.toJsString()} (reading '0')")

        else -> KgUndefined
    }
    private val dynamicMode = config["linkType"] == KgString("dynamic")
    private val timeoutMs: Long = jsParseFloat(config["timeout"].takeIf { it.isTruthy() }?.toJsString() ?: "30")
        .let { if (it.isNaN()) DEFAULT_TIMEOUT_MS else it * MS_PER_SECOND }.toLong()
    private val messageEvents = LinkedHashMap<String, MessageEvent>()

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        try {
            val target = if (dynamicMode) msg["target"] else staticTarget
            val targetName = if (target.isTruthy()) target.toJsString() else ""
            // static mode: Node-RED's getTargetNode(node, target, false) resolves registered link-in ids only
            val targetNode = if (dynamicMode) {
                red.linkTargets.getTargetNode(this, targetName)
            } else {
                red.getNode(targetName)?.takeIf { it.type == "link in" }
                    ?: throw IllegalStateException("target link-in node '$targetName' not found")
            }
            if (!msg["_linkSource"].isTruthy()) msg["_linkSource"] = KgArray()
            val eventId = Random.nextBytes(EVENT_ID_BYTES).joinToString("") { it.toHexByte() }
            val messageEvent = KgObject().also {
                it["id"] = KgString(eventId)
                it["node"] = KgString(id)
            }
            val timer = nodeScope.launch {
                delay(timeoutMs)
                timeoutMessage(eventId)
            }
            messageEvents[eventId] = MessageEvent(KgUtil.cloneMessage(msg) as KgObject, send, done, timer)
            (msg["_linkSource"] as KgArray).items += messageEvent
            targetNode.receive(msg)
        } catch (e: Exception) {
            error(e, msg)
        }
    }

    override suspend fun onClose(removed: Boolean) {
        messageEvents.values.forEach { it.timer.cancel() }
    }

    /** Called by a `link out` node in `return` mode. */
    public fun returnLinkMessage(eventId: String, msg: KgObject) {
        val sources = msg["_linkSource"]
        if (sources is KgArray && sources.size == 0) msg.remove("_linkSource")
        val messageEvent = messageEvents.remove(eventId)
        if (messageEvent != null) {
            messageEvent.timer.cancel()
            messageEvent.send(msg)
            messageEvent.done()
        } else {
            send(msg)
        }
    }

    private fun timeoutMessage(eventId: String) {
        val messageEvent = messageEvents.remove(eventId) ?: return
        error("timeout", messageEvent.msg)
    }

    public companion object {
        public val type: NodeType = NodeType("link call", "node-red/link") { LinkCallNode(it) }
    }
}

private const val DEFAULT_TIMEOUT_MS = 30000.0
private const val EVENT_ID_BYTES = 14

private fun Byte.toHexByte(): String = (toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_BYTE_WIDTH, '0')
