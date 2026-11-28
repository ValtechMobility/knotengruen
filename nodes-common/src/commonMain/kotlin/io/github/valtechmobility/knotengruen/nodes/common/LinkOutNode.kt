package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * Port of `LinkOutNode` (`60-link.js`). Mode `link` sends along the wires the flow parser built from `links`;
 * mode `return` hands the message back to the link-call node on top of `msg._linkSource`.
 */
public class LinkOutNode(env: NodeEnv) : KgNode(env) {
    private val mode = config["mode"].takeIf { it.isTruthy() }?.toJsString() ?: "link"
    private val event = "node:$id"

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        msg["_event"] = KgString(event)
        red.events.emit(event, msg)
        if (mode == "return") {
            val sources = msg["_linkSource"] as? KgArray
            if (sources != null && sources.size > 0) {
                val messageEvent = sources.items.removeAt(sources.size - 1) as? KgObject
                val returnNode = (messageEvent?.get("node") as? KgString)?.let {
                    red.getNode(it.value)
                } as? LinkCallNode
                if (returnNode != null) {
                    returnNode.returnLinkMessage(messageEvent!!["id"].toJsString(), msg)
                } else {
                    warn(red.t("link.errors.missingReturn"))
                }
            } else {
                warn(red.t("link.errors.missingReturn"))
            }
            done()
        } else if (mode == "link") {
            send(msg)
            done()
        }
    }

    public companion object {
        public val type: NodeType = NodeType("link out", "node-red/link") { LinkOutNode(it) }
    }
}
