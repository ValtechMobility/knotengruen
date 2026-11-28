package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Red

/**
 * What admin-api needs from the flow runtime (docs/project/DECISIONS.md D11). Implemented by the host wiring
 * on top of core-runtime, and by fakes in tests.
 *
 * Editor notifications travel over [Red.events] exactly like in Node-RED; admin-api listens to:
 * - `"comms"` `{topic, data, retain?}` — `RED.comms.publish` (e.g. debug messages),
 * - `"node-status"` `{id, status?: {fill?, shape?, text?}}` — node status changes,
 * - `"runtime-event"` `{id, payload?, retain?}` — published as `notification/<id>`. The runtime must emit
 *   `runtime-state` (`{state:"start"|"stop", deploy?}`) and, after every (re)load or deploy,
 *   `runtime-deploy` `{revision: rev}` with `retain: true`, as Node-RED does.
 *
 * Errors: throw [AdminApiException] to control status/code; any other exception becomes
 * `400 {code:"unexpected_error", message}`.
 */
public interface AdminRuntime {
    /** Runtime services; also passed to [NodeType.adminRoutes] handlers. */
    public val red: Red

    /** Registered node types: their admin routes are served and their credential definitions mask credentials. */
    public val nodeTypes: List<NodeType>

    /** The active flow configuration (without credentials) and its revision. */
    public suspend fun getFlows(): FlowsState

    /**
     * Deploys [flows] (nodes may carry a `credentials` object the runtime must extract) and returns the new revision.
     * [credentials] is the optional top-level `credentials` of a v2 request.
     */
    public suspend fun setFlows(flows: KgArray, credentials: KgObject?, type: DeploymentType): String

    /** Reloads the flows from storage and restarts them (deployment type `reload`); returns the revision. */
    public suspend fun reloadFlows(): String

    /** Stored credentials of a node, unmasked; null if it has none. admin-api masks passwords. */
    public suspend fun getNodeCredentials(id: String): KgObject?

    /** Per-user editor settings (single anonymous user). */
    public suspend fun getUserSettings(): KgObject

    public suspend fun saveUserSettings(settings: KgObject)

    /**
     * The persisted answer to the editor's update-notification/telemetry prompt (Node-RED runtime setting
     * `telemetryEnabled`), or null if the user has not answered yet — then the editor shows the prompt.
     */
    public suspend fun getTelemetryEnabled(): Boolean?

    public suspend fun setTelemetryEnabled(enabled: Boolean)

    /**
     * Node-RED `runtimeAPI.context.getValue(opts)` (`GET /context/...`, the editor's Context Data sidebar and the
     * typed input's context key completion): per store `{"<store>": {"<key>": {msg, format}}}` for a scope,
     * `{msg, format[, store]}` for a key, `{"<store>": {keys[, format]}}` with [ContextRequest.keysOnly], `{}` for an
     * unknown node. Throw [AdminApiException] for Node-RED's errors (`404 not_found` for an unknown store).
     *
     * The default reports the feature as unsupported (`400 unsupported: context inspection`).
     */
    public suspend fun getContext(request: ContextRequest): KgValue = throw unsupportedContextInspection()

    /**
     * Node-RED `runtimeAPI.context.delete(opts)` (`DELETE /context/...`): deletes [ContextRequest.key] from the store
     * (a persistent store writes it like any other change). The default reports the feature as unsupported.
     */
    public suspend fun deleteContext(request: ContextRequest): Unit = throw unsupportedContextInspection()

    /**
     * Node-RED `runtimeAPI.flows.getState(opts)` (`GET /flows/state`): `{state: "start"|"stop"}`, answered
     * as is. The default reports the feature as unsupported (`400 unsupported: flow run state`).
     */
    public suspend fun getFlowState(): KgObject = throw unsupportedFlowState()

    /**
     * Node-RED `runtimeAPI.flows.setState(opts)` (`POST /flows/state`, only routed while
     * [AdminConfig.runtimeState] is enabled): [state] is the request's `state` or `""`; `"stop"` stops and `"start"`
     * starts the flows (persisting the state) and answers `{state}`. Throw [AdminApiException] for Node-RED's errors
     * (`400 invalid_run_state` for other values, `405 not_allowed` when the runtime does not allow it). The default
     * reports the feature as unsupported.
     */
    public suspend fun setFlowState(state: String): KgObject = throw unsupportedFlowState()

    /**
     * Runs [block] where node code may run: admin-api calls the [NodeType.adminRoutes] handlers (inject button, debug
     * toggle, ...) through this. Runtimes with a dedicated dispatcher (DECISIONS D8) switch to it; the default runs
     * [block] directly.
     */
    public suspend fun <T> withRuntime(block: suspend () -> T): T = block()

    /**
     * A configuration warning of the admin server (e.g. a declared [EditorNodeSet] file that a built-in route
     * shadows), reported once when the server starts. Runtimes forward it to their log; the default writes it to the
     * admin server's logger.
     */
    public fun warn(message: String) {
        adminLogger().warn(message)
    }
}

/**
 * The `opts` of Node-RED's runtime context API: [scope] `global`, `flow` or `node`; [id] the flow or node id (null for
 * `global`); [key] the context key (a property expression, null for the whole scope); [store] the `store` query
 * parameter (null: all stores for a scope, the default store for a key); [keysOnly] the `keysOnly` query parameter.
 */
public data class ContextRequest(
    val scope: String,
    val id: String?,
    val key: String?,
    val store: String?,
    val keysOnly: Boolean = false,
)

private const val HTTP_BAD_REQUEST = 400

private fun unsupportedFlowState() = AdminApiException(HTTP_BAD_REQUEST, "unsupported", "unsupported: flow run state")

private fun unsupportedContextInspection() =
    AdminApiException(HTTP_BAD_REQUEST, "unsupported", "unsupported: context inspection")

/** Node-RED's `{flows, rev}`. */
public class FlowsState(public val flows: KgArray, public val rev: String)

/** The `Node-RED-Deployment-Type` header of `POST /flows`. */
public enum class DeploymentType(public val header: String) {
    FULL("full"),
    NODES("nodes"),
    FLOWS("flows"),
    ;

    public companion object {
        /** Unknown values deploy like `full` (`reload` is handled separately via [AdminRuntime.reloadFlows]). */
        public fun fromHeader(value: String?): DeploymentType = entries.firstOrNull { it.header == value } ?: FULL
    }
}

/** An error with an HTTP status and Node-RED error code, rendered as `{code, message}`. */
public class AdminApiException(
    public val status: Int,
    public val code: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)
