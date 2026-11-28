package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.NodeContext

/**
 * Creates and cleans up node/flow/global contexts. The runtime only depends on this interface;
 * [io.github.valtechmobility.knotengruen.core.runtime.context.ContextManager] is the implementation.
 */
public interface ContextProvider {
    /**
     * Opens the configured context stores; called before flows start (idempotent while open) and again after [close]
     * when a stopped runtime starts (Node-RED `loadContextsPlugin` in `start()`).
     */
    public suspend fun load() {}

    /** Flow context of [flowId] whose `$parent` is the context of [parentFlowId] (Node-RED `getFlowContext`). */
    public fun flowContext(flowId: String, parentFlowId: String?): ContextScope

    /** Context of node [nodeKey] (`_alias || id`) in flow [flowId] (Node-RED `context.get(id, z)`). */
    public fun nodeContext(nodeKey: String, flowId: String?): NodeContext

    /** Deletes the node context on node close. */
    public suspend fun delete(nodeKey: String, flowId: String?)

    /** Removes contexts of nodes/flows not in [activeIds] after a deploy. */
    public suspend fun clean(activeIds: Set<String>)

    /**
     * Removes every node, flow and global context in all stores and resets the global context to
     * `functionGlobalContext` (Node-RED `context.clear()`). Only called while flows are stopped.
     */
    public suspend fun clear() {
        clean(emptySet())
        delete("global", null)
    }

    /** Closes the context stores (Node-RED `closeContextsPlugin` in the runtime's `stop()`, and on close). */
    public suspend fun close() {}
}
