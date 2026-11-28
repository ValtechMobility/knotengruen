package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType

/** The Node-RED `sequence` node family. */
public object SequenceNodes : NodeModule {
    override val types: List<NodeType> = listOf(
        SplitNode.type,
        JoinNode.type,
        SortNode.type,
        BatchNode.type
    )
}
