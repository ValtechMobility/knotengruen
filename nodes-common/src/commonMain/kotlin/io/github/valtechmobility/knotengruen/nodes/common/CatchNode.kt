package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke

/**
 * Port of `25-catch.js`: forwards the error messages the runtime routes to it (`scope`/`uncaught` are read by the
 * flow).
 */
public class CatchNode(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        send(msg)
        done()
    }

    public companion object {
        public val type: NodeType = NodeType("catch", "node-red/catch") { CatchNode(it) }
    }
}
