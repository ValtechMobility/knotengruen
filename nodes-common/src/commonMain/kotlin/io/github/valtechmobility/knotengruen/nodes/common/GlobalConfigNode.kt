package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType

/** Port of `91-global-config.js`: holds the global `env`, which the runtime evaluates when the global flow starts. */
public class GlobalConfigNode(env: NodeEnv) : KgNode(env) {
    public companion object {
        public val type: NodeType = NodeType("global-config", "node-red/global-config") { GlobalConfigNode(it) }
    }
}
