package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.AdminConfig
import io.github.valtechmobility.knotengruen.admin.api.AssetSource
import io.github.valtechmobility.knotengruen.admin.api.EditorNodeSet
import io.github.valtechmobility.knotengruen.admin.api.RuntimeStateSettings
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.nodes.extra.editor.MapTiles

/**
 * Configuration of a [KnotengruenAdmin].
 *
 * [editorClient] and [nodes] give access to the npm packages `@node-red/editor-client` and `@node-red/nodes` 5.0.8
 * (e.g. `DirectoryAssetSource("…/node_modules/@node-red/editor-client")`).
 */
public data class KnotengruenAdminConfig(
    val editorClient: AssetSource,
    val nodes: AssetSource,
    /** Node-RED `httpAdminRoot`: path prefix of the editor and the Admin API. */
    val adminRoot: String = "/",
    /**
     * Editor resources of host-registered node types (DECISIONS D17b), served like third-party node modules. The host
     * bridge set (`HostNodeSet`), the `ExtraNodeSet`s and the `ContribNodeSet`s are added automatically when their
     * node types are registered.
     */
    val extraNodeSets: List<EditorNodeSet> = emptyList(),
    /** Where the editor's user settings and the update-notification answer are kept (in memory by default). */
    val settingsStore: AdminSettingsStore = InMemoryAdminSettingsStore(),
    /**
     * Forward WARN/ERROR runtime log records to the debug sidebar like Node-RED's debug node does. Only effective
     * when the debug node (`CommonNodes`) is registered.
     */
    val logsToDebugSidebar: Boolean = true,
    /** Node-RED `instanceId` (feeds the editor cache buster). */
    val instanceId: String = "knotengruen",
    /** Node-RED `apiMaxLength` in bytes: larger request bodies and `/comms` frames are rejected (default 5 MB). */
    val apiMaxLength: Long = AdminConfig.DEFAULT_API_MAX_LENGTH,
    /** Messages a `/comms` connection may have queued before a stalled editor is disconnected. */
    val commsQueueLimit: Int = AdminConfig.DEFAULT_COMMS_QUEUE_LIMIT,
    /**
     * Extra host names accepted in the `Host` header besides loopback names and the bind host (`"*"`: any); see
     * [AdminConfig.allowedHosts].
     */
    val allowedHosts: List<String> = emptyList(),
    /**
     * Tile server of the location_switch editor map (R-EXTRA-18); default OpenStreetMap. Point it to an own or a
     * commercial tile service for anything beyond occasional editing (OpenStreetMap tile usage policy).
     */
    val locationSwitchMapTiles: MapTiles = MapTiles.OPEN_STREET_MAP,
    /**
     * Node-RED `runtimeState` (stop/start flows from the editor, `POST /flows/state`); null (default): the
     * `runtimeState` entry of the runtime settings (`KnotengruenConfig.setting("runtimeState", mapOf("enabled" to true,
     * "ui" to true))`, like Node-RED's `settings.js`), where only the value `true` enables.
     */
    val runtimeState: RuntimeStateSettings? = null,
)

/**
 * Persistence of the editor's per-user settings and of the update-notification answer (Node-RED keeps them in
 * `.config.users.json` / `.config.runtime.json` of its userDir).
 */
public interface AdminSettingsStore {
    public suspend fun getUserSettings(): KgObject

    public suspend fun saveUserSettings(settings: KgObject)

    /** The answer to the editor's update-notification prompt; null until answered (the editor then asks). */
    public suspend fun getTelemetryEnabled(): Boolean?

    public suspend fun setTelemetryEnabled(enabled: Boolean)
}

/** An [AdminSettingsStore] in memory, starting with [userSettings] and [telemetryEnabled]. */
public class InMemoryAdminSettingsStore(
    userSettings: KgObject = KgObject(),
    private var telemetryEnabled: Boolean? = null,
) : AdminSettingsStore {
    private var userSettings: KgObject = userSettings.deepClone() as KgObject

    override suspend fun getUserSettings(): KgObject = userSettings.deepClone() as KgObject

    override suspend fun saveUserSettings(settings: KgObject) {
        userSettings = settings.deepClone() as KgObject
    }

    override suspend fun getTelemetryEnabled(): Boolean? = telemetryEnabled

    override suspend fun setTelemetryEnabled(enabled: Boolean) {
        telemetryEnabled = enabled
    }
}
