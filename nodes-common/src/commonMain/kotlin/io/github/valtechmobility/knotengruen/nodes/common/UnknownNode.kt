package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType

/** Port of `98-unknown.js`: placeholder the editor uses for nodes of unknown type; does nothing. */
public class UnknownNode(env: NodeEnv) : KgNode(env) {
    public companion object {
        public val type: NodeType = NodeType("unknown", "node-red/unknown") { UnknownNode(it) }
    }
}
