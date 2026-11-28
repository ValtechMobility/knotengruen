package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType

/**
 * The node types of the Node-RED `function` category, with Node-RED's behaviour (filter state in memory). For host
 * options use
 * [FunctionNodes(filterStateInContext)][io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes]. Add one
 * line per type.
 */
public object FunctionNodes : NodeModule {
    override val types: List<NodeType> = listOf(
        SwitchNode.type,
        ChangeNode.type,
        RangeNode.type,
        TemplateNode.type,
        DelayNode.type,
        TriggerNode.type,
        FilterNode.type
    )
}

/**
 * The [FunctionNodes] with host options (R-EMBED-17), e.g. `nodes(FunctionNodes(filterStateInContext =
 * true))`; without any option set it returns the [FunctionNodes] object itself.
 *
 * A factory function rather than turning the object into a class: every existing `nodes(FunctionNodes, …)` keeps
 * compiling and working unchanged (source and binary compatible), and further options can be added as
 * parameters with defaults later.
 *
 * @param filterStateInContext keep the filter (`rbe`) node's last values in its node context (default store, key
 * `previous`) instead of in memory, so they survive restarts with a persistent default store (`localfilesystem`).
 */
@Suppress("FunctionNaming") // a factory function named like the module it configures (Kotlin coding conventions)
public fun FunctionNodes(filterStateInContext: Boolean): NodeModule = if (!filterStateInContext) {
    FunctionNodes
} else {
    object : NodeModule {
        override val types: List<NodeType> =
            FunctionNodes.types.map { if (it === FilterNode.type) FilterNode.stateInContextType else it }
        override val messages: List<MessageCatalog> get() = FunctionNodes.messages
    }
}
