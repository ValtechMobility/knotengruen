package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke

/**
 * Port of `LinkInNode` (`60-link.js`). Messages from link-out nodes arrive along the wires the flow parser
 * rebuilds from `links`; the node also listens on `RED.events` `node:<id>` and registers as a link-call target.
 */
public class LinkInNode(env: NodeEnv) : KgNode(env) {
    private val subscription = red.events.on("node:$id") { value ->
        val msg = value as? KgObject ?: return@on
        msg["_event"] = config["event"]
        receive(msg)
    }

    init {
        red.linkTargets.register(this)
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        send(msg)
        done()
    }

    override suspend fun onClose(removed: Boolean) {
        red.linkTargets.remove(this)
        subscription.cancel()
    }

    public companion object {
        public val type: NodeType = NodeType("link in", "node-red/link") { LinkInNode(it) }
    }
}
