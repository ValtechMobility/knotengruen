package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType

/** The Node-RED `common` node family. */
public object CommonNodes : NodeModule {
    override val types: List<NodeType> = listOf(
        InjectNode.type,
        DebugNode.type,
        JunctionNode.type,
        CompleteNode.type,
        CatchNode.type,
        StatusNode.type,
        CommentNode.type,
        GlobalConfigNode.type,
        UnknownNode.type,
        LinkInNode.type,
        LinkOutNode.type,
        LinkCallNode.type
    )
}
