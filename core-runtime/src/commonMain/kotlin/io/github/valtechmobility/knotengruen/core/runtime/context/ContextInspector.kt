package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi

/**
 * Admin-facing access to the context stores (the editor's Context Data sidebar, Node-RED
 * `runtime/lib/api/context.js`). Implemented by the built-in context manager; reach it through
 * `KnotengruenRuntime.contextInspector` (null for a custom `ContextProvider`).
 */
@InternalKnotengruenApi
public interface ContextInspector {
    /** Node-RED `listStores()`: the default store and the configured store names in configuration order. */
    public fun listStores(): ContextStoreList

    /**
     * The context registered under [contextId] — `"global"`, a flow id or a node context id (`<_alias||id>:<z>`,
     * see `KnotengruenRuntime.nodeContextId`) — like Node-RED's `context.get(contextId)`, but without creating one: for
     * an id without a registered context the result is a detached scope that reads and writes the stores under that id
     * (`$parent` reads give undefined, no `functionGlobalContext` seed) and is not registered.
     */
    public fun inspect(contextId: String): ContextScope
}

/** The store list of [ContextInspector.listStores] (Node-RED `listStores()`: `{default, stores}`). */
@InternalKnotengruenApi
public data class ContextStoreList(val default: String, val stores: List<String>)
