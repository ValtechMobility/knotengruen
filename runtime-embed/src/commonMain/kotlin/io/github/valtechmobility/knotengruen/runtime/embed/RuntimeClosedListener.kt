package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.Red

/**
 * Optional interface for a [io.github.valtechmobility.knotengruen.core.model.NodeModule] passed to
 * [KnotengruenConfig.nodes]: when a [Knotengruen] using the module is closed, [onRuntimeClosed] is called once with
 * that runtime's [Red], after the flows have stopped (or after the runtime was cancelled and the lifecycle call in
 * progress has finished), so the module can release per-runtime state — e.g. `HostNodes` becomes reusable for a new
 * runtime. Called on the runtime dispatcher while no lifecycle call runs; exceptions are ignored.
 */
public interface RuntimeClosedListener {
    /** The runtime whose node-facing object is [red] has been closed. */
    public fun onRuntimeClosed(red: Red)
}
