package io.github.valtechmobility.knotengruen.runtime.embed.storage

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.Settings

/**
 * Persistence of the flow configuration and node credentials (the flows part of Node-RED's storage API,
 * DECISIONS D18). [io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen] calls it on the runtime dispatcher,
 * one call at a time; implementations doing blocking I/O should switch to another dispatcher. Credentials are plain
 * JSON (D19): the host is responsible for protecting them.
 */
public interface FlowStorage {
    /** Called once before the first other call (via the overload with settings); [log] writes to the runtime log. */
    public suspend fun init(log: (LogLevel, String) -> Unit) {}

    /**
     * Called once before the first other call with the runtime [settings] (Node-RED's `settings.js` values, e.g.
     * `flowFilePretty`); [log] writes to the runtime log. The default calls [init] without settings.
     */
    public suspend fun init(settings: Settings, log: (LogLevel, String) -> Unit): Unit = init(log)

    /** The stored flows; an empty array if there are none. */
    public suspend fun getFlows(): KgArray

    /** Replaces the stored flows. */
    public suspend fun saveFlows(flows: KgArray)

    /** The stored credentials `{nodeId: {...}}`; an empty object if there are none. */
    public suspend fun getCredentials(): KgObject

    /** Replaces the stored credentials. */
    public suspend fun saveCredentials(credentials: KgObject)

    /**
     * The stored flow run state (Node-RED's runtime setting `runtimeFlowState` in `.config.runtime.json`: `"start"`
     * or `"stop"`, set by the editor's "Stop flows"/"Start flows" and `Knotengruen.stopFlows()`/`startFlows()`); null
     * if none is stored. The default stores nothing: the flow state then does not survive a restart of the host.
     */
    public suspend fun getRuntimeFlowState(): String? = null

    /** Stores the flow run state (see [getRuntimeFlowState]). The default does nothing. */
    public suspend fun saveRuntimeFlowState(state: String) {}
}
