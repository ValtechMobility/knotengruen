package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType

/** Port of `90-comment.js`: does nothing. */
public class CommentNode(env: NodeEnv) : KgNode(env) {
    public companion object {
        public val type: NodeType = NodeType("comment", "node-red/comment") { CommentNode(it) }
    }
}
