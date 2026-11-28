package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke

/**
 * Port of `24-complete.js`: forwards the completion messages the runtime routes to it (the flow reads `scope` and drops
 * ids this node is directly wired to).
 */
public class CompleteNode(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        send(msg)
        done()
    }

    public companion object {
        public val type: NodeType = NodeType("complete", "node-red/complete") { CompleteNode(it) }
    }
}
