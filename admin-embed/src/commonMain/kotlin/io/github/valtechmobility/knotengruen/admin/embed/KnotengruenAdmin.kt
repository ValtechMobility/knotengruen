@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.AdminApiException
import io.github.valtechmobility.knotengruen.admin.api.AdminConfig
import io.github.valtechmobility.knotengruen.admin.api.AdminRuntime
import io.github.valtechmobility.knotengruen.admin.api.AdminServer
import io.github.valtechmobility.knotengruen.admin.api.ContextRequest
import io.github.valtechmobility.knotengruen.admin.api.DeploymentType
import io.github.valtechmobility.knotengruen.admin.api.EditorAsset
import io.github.valtechmobility.knotengruen.admin.api.EditorNodeSet
import io.github.valtechmobility.knotengruen.admin.api.FlowsState
import io.github.valtechmobility.knotengruen.admin.api.RuntimeStateSettings
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.Subscription
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime
import io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf
import io.github.valtechmobility.knotengruen.nodes.common.DebugNode
import io.github.valtechmobility.knotengruen.nodes.contrib.editor.ContribNodeSet
import io.github.valtechmobility.knotengruen.nodes.extra.editor.ExtraNodeSet
import io.github.valtechmobility.knotengruen.nodes.extra.editor.MapTiles
import io.github.valtechmobility.knotengruen.nodes.host.editor.HostNodeSet
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serves the unmodified Node-RED 5.0.8 editor and Admin API (admin-api) for an embedded [knotengruen], so flows can be
 * edited and deployed on the real runtime (used by the Node.js admin package and the Android demo app).
 *
 * ```
 * val knotengruen = Knotengruen { nodes(CommonNodes, FunctionNodes, HostNodes()); storage = FileFlowStorage(dir) }
 * knotengruen.start()
 * val admin = KnotengruenAdmin(knotengruen, KnotengruenAdminConfig(
 *     DirectoryAssetSource("node_modules/@node-red/editor-client"),
 * DirectoryAssetSource("node_modules/@node-red/nodes")))
 * admin.start(port = 1880, host = "127.0.0.1")          // http://127.0.0.1:1880/
 * ...
 * admin.stop()
 * ```
 *
 * - The palette offers the `@node-red/nodes` sets of the registered node types ([Knotengruen.nodeTypes]), the host
 *   bridge set if `HostNodes` are registered, the `knotengruen-extra` sets of registered `ExtraNodes` types, the
 *   package sets (with icons) of registered `ContribNodes` types, and [KnotengruenAdminConfig.extraNodeSets].
 * - Editor messages (debug output, node status, runtime notifications incl. the retained `runtime-state` and
 *   `runtime-deploy`) come from the runtime's comms; retained ones are replayed when the admin starts later than the
 *   flows.
 * - Deploys use Node-RED's store-and-wait handling of unknown node types
 * ([Knotengruen.Advanced.setFlowsAllowingMissingTypes],
 *   DECISIONS D21). Node credentials go to the runtime credential store and, with a storage, `flows_cred.json` (D19).
 * - Node admin routes (inject button, debug toggle) run on the runtime dispatcher.
 *
 * The admin has no authentication (Node-RED without `adminAuth`): bind it to a trusted interface only.
 */
public class KnotengruenAdmin(public val knotengruen: Knotengruen, public val config: KnotengruenAdminConfig) {
    private val relay = RelayEvents()
    private val runtimeState =
        config.runtimeState ?: runtimeStateSetting(knotengruen.advanced.runtime.settings["runtimeState"])
    private val runtime = EmbeddedAdminRuntime(knotengruen, config.settingsStore, relay, runtimeState)
    private val lock = Mutex()
    private var server: AdminServer? = null
    private var subscriptions: List<Subscription> = emptyList()
    private val stores = contextStores(knotengruen.advanced.runtime.settings["contextStorage"])

    /** The admin-api configuration derived from [knotengruen] and [config]. */
    public val adminConfig: AdminConfig = AdminConfig(
        editorClient = config.editorClient,
        nodes = config.nodes,
        nodeSets = knotengruen.nodeTypes.map { it.nodeSet }.filter { it.startsWith(CORE_PREFIX) }.distinct(),
        extraNodeSets =
        hostNodeSets(knotengruen.nodeTypes) + extraNodeSets(knotengruen.nodeTypes, config.locationSwitchMapTiles) +
            contribNodeSets(knotengruen.nodeTypes) + config.extraNodeSets,
        adminRoot = config.adminRoot,
        instanceId = config.instanceId,
        contextStores = stores.second,
        apiMaxLength = config.apiMaxLength,
        commsQueueLimit = config.commsQueueLimit,
        allowedHosts = config.allowedHosts,
        defaultContextStore = stores.first,
        runtimeState = runtimeState
    )

    /**
     * Starts the HTTP server and returns the bound port ([port] 0 picks a free one). Does nothing but return the port
     * if already started.
     * @throws IllegalStateException if [knotengruen] is closed.
     */
    public suspend fun start(port: Int = 1880, host: String = "127.0.0.1"): Int = lock.withLock {
        server?.let { return@withLock boundPort }
        check(knotengruen.state.value != Knotengruen.State.CLOSED) { "Knotengruen has been closed" }
        val s = AdminServer(runtime, adminConfig)
        boundPort = s.start(port, host)
        server = s
        try {
            subscriptions = knotengruen.advanced.withRuntime {
                this@KnotengruenAdmin.runtime.takeWarnings().forEach { log.log(LogLevel.WARN, it) }
                bridge()
            }
        } catch (e: Exception) {
            s.stop()
            server = null
            throw e
        }
        boundPort
    }

    private var boundPort = 0

    /** Stops the HTTP server (the flows keep running). Idempotent. */
    public suspend fun stop(): Unit = lock.withLock {
        val s = server ?: return@withLock
        val subs = subscriptions
        subscriptions = emptyList()
        if (knotengruen.state.value != Knotengruen.State.CLOSED) {
            runCatching { knotengruen.advanced.withRuntime { subs.forEach { it.cancel() } } }
        }
        s.stop()
        server = null
    }

    /** Runs on the runtime dispatcher: forwards comms (replaying retained messages) and log records. */
    private fun io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime.bridge(): List<Subscription> {
        val subs = mutableListOf<Subscription>()
        comms.retained().forEach { relayComms(it.topic, it.data, retain = true) }
        subs += comms.subscribe { relayComms(it.topic, it.data, it.retain) }
        // Removed nodes drop their retained status without a comms message; let admin-api forget it too.
        subs +=
            events.on("node-status") {
                if ((it as? KgObject)?.get("status") !is KgObject) relay.emit("node-status", it)
            }
        if (config.logsToDebugSidebar && registry["debug"]?.nodeSet == DEBUG_SET) {
            val red = red
            subs += log.addHandler { entry ->
                DebugNode.publishLogEvent(
                    red, entry.level, entry.msg, entry.id, entry.type, entry.name, entry.z, entry.alias, entry.path,
                    red.clock.nowMillis().toDouble()
                )
            }
        }
        return subs
    }

    private fun relayComms(topic: String, data: KgValue, retain: Boolean) {
        relay.emit(
            "comms",
            KgObject().also {
                it["topic"] = KgString(topic)
                it["data"] = data
                it["retain"] = KgBool(retain)
            }
        )
    }

    private companion object {
        const val CORE_PREFIX = "node-red/"
        const val DEBUG_SET = "node-red/debug"

        fun hostNodeSets(types: List<NodeType>): List<EditorNodeSet> =
            if (types.none { it.nodeSet == HostNodeSet.ID }) {
                emptyList()
            } else {
                listOf(
                    EditorNodeSet(
                        HostNodeSet.MODULE,
                        HostNodeSet.SET,
                        HostNodeSet.VERSION,
                        HostNodeSet.TYPES,
                        HostNodeSet.HTML,
                        mapOf("en-US" to HostNodeSet.MESSAGES_EN_US)
                    )
                )
            }

        /** The `knotengruen-extra` sets (nodes-extra, D46) of the registered types. */
        fun extraNodeSets(types: List<NodeType>, mapTiles: MapTiles): List<EditorNodeSet> =
            ExtraNodeSet.forTypes(types, mapTiles).map { set ->
                EditorNodeSet(
                    set.module,
                    set.name,
                    set.version,
                    set.types,
                    set.html,
                    set.messagesEnUs?.let { mapOf("en-US" to it) } ?: emptyMap(),
                    files = set.files.associate { file -> file.path to EditorAsset(file.contentType, file::bytes) }
                )
            }

        /**
         * The npm package sets (nodes-contrib, D47) of the registered types, with their bundled icons and files, in
         * module name order like Node-RED's node_modules scan (libuv sorts directory entries by name).
         */
        fun contribNodeSets(types: List<NodeType>): List<EditorNodeSet> =
            ContribNodeSet.forTypes(types).sortedBy { it.module }.map { set ->
                EditorNodeSet(
                    set.module,
                    set.name,
                    set.version,
                    set.types,
                    set.html,
                    icons = set.icons.mapValues { (_, f) -> EditorAsset(f.contentType) { f.bytes() } },
                    files = set.files.mapValues { (_, f) -> EditorAsset(f.contentType) { f.bytes() } }
                )
            }

        /** Node-RED's `runtimeState` setting: `enabled`/`ui` only if exactly `true` (`runtime/lib/api/settings.js`). */
        fun runtimeStateSetting(value: KgValue): RuntimeStateSettings {
            val o = value as? KgObject ?: return RuntimeStateSettings()
            return RuntimeStateSettings(enabled = o["enabled"] == KgBool(true), ui = o["ui"] == KgBool(true))
        }

        /**
         * Node-RED's `listStores()` for `contextStorage` (`context/index.js` `load`): the store names in configuration
         * order without a `default` alias, and the default store (the `default` entry or alias, else the first store).
         */
        fun contextStores(storage: KgValue): Pair<String, List<String>> {
            val config = storage as? KgObject
            val defaultValue = config?.get("default")
            val names = config?.keys()?.filter { it != "_" && !(it == "default" && defaultValue is KgString) }
            if (names.isNullOrEmpty()) return "memory" to listOf("memory")
            val default = when (defaultValue) {
                is KgString -> defaultValue.value
                is KgObject -> "default"
                else -> names.first()
            }
            return default to names
        }
    }
}

/** [AdminRuntime] over an embedded [Knotengruen]: every call runs on the runtime dispatcher. */
internal class EmbeddedAdminRuntime(
    private val knotengruen: Knotengruen,
    private val settings: AdminSettingsStore,
    relay: RelayEvents,
    private val runtimeState: RuntimeStateSettings = RuntimeStateSettings(),
) : AdminRuntime {
    private val base = knotengruen.advanced.red

    /**
     * The runtime's `RED` with a thread-safe event bus fed by [KnotengruenAdmin] (admin-api subscribes from its
     * threads).
     */
    override val red: Red = object : Red by base {
        override val events = relay
    }

    override val nodeTypes: List<NodeType> get() = knotengruen.nodeTypes

    override suspend fun getFlows(): FlowsState = knotengruen.getFlows().let { FlowsState(it.flows, it.revision) }

    override suspend fun setFlows(flows: KgArray, credentials: KgObject?, type: DeploymentType): String =
        knotengruen.advanced.setFlowsAllowingMissingTypes(flows, credentials, DeployType.valueOf(type.name))

    override suspend fun reloadFlows(): String = if (knotengruen.advanced.storage != null) {
        knotengruen.reload()
    } else {
        // Without storage the deployed flows are the stored ones: restart them.
        knotengruen.advanced.setFlowsAllowingMissingTypes(knotengruen.getFlows().flows)
    }

    /** Node-RED `runtimeAPI.flows.getState` (allowed also while `runtimeState` is disabled). */
    override suspend fun getFlowState(): KgObject =
        KgObject().also { it["state"] = KgString(knotengruen.advanced.withRuntime { flowState }) }

    /** Node-RED `runtimeAPI.flows.setState` (`runtime/lib/api/flows.js`). */
    override suspend fun setFlowState(state: String): KgObject {
        if (!runtimeState.enabled) throw AdminApiException(HTTP_METHOD_NOT_ALLOWED, "not_allowed", "Method Not Allowed")
        val change: suspend () -> Unit = when (state) {
            "start" -> knotengruen::startFlows

            "stop" -> knotengruen::stopFlows

            // sic: Node-RED's message ends with a stray "}"
            else -> throw AdminApiException(
                HTTP_BAD_REQUEST,
                "invalid_run_state",
                "Cannot change flows runtime state to '$state'}"
            )
        }
        try {
            change()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw AdminApiException(HTTP_INTERNAL_ERROR, "unexpected_error", errorMessageOf(e), e)
        }
        return getFlowState()
    }

    override suspend fun getNodeCredentials(id: String): KgObject? =
        knotengruen.advanced.withRuntime { credentials.get(id)?.deepClone() as KgObject? }

    override suspend fun getUserSettings(): KgObject = settings.getUserSettings()

    override suspend fun saveUserSettings(settings: KgObject) = this.settings.saveUserSettings(settings)

    override suspend fun getTelemetryEnabled(): Boolean? = settings.getTelemetryEnabled()

    override suspend fun setTelemetryEnabled(enabled: Boolean) = settings.setTelemetryEnabled(enabled)

    override suspend fun <T> withRuntime(block: suspend () -> T): T = knotengruen.advanced.withRuntime { block() }

    override suspend fun getContext(request: ContextRequest): KgValue =
        knotengruen.advanced.withRuntime { contextApi().getValue(request) }

    override suspend fun deleteContext(request: ContextRequest): Unit =
        knotengruen.advanced.withRuntime { contextApi().delete(request) }

    /** The runtime context API; a custom `ContextProvider` without [ContextInspector] cannot be inspected. */
    private fun KnotengruenRuntime.contextApi(): ContextApi {
        val inspector = contextInspector ?: throw AdminApiException(
            HTTP_BAD_REQUEST,
            "unsupported",
            "unsupported: context inspection with a custom ContextProvider"
        )
        return ContextApi(RuntimeContextAccess(this, inspector))
    }

    private val warnings = mutableListOf<String>()

    /** Collected while the admin server starts; [KnotengruenAdmin.start] logs them on the runtime dispatcher. */
    override fun warn(message: String) {
        warnings += message
    }

    /** The warnings since the last call (called by [KnotengruenAdmin.start] after the server has started). */
    fun takeWarnings(): List<String> = warnings.toList().also { warnings.clear() }

    private companion object {
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_METHOD_NOT_ALLOWED = 405
        const val HTTP_INTERNAL_ERROR = 500
    }
}
