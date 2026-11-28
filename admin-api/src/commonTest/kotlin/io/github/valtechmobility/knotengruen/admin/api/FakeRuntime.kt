package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.Comms
import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Events
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LinkTargets
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.RedUtil
import io.github.valtechmobility.knotengruen.core.model.Settings
import io.github.valtechmobility.knotengruen.core.model.Subscription
import io.github.valtechmobility.knotengruen.core.model.deepClone

/** Synchronous event bus like Node-RED's `RED.events`. */
class FakeEvents : Events {
    private val listeners = mutableListOf<Pair<String, (KgValue) -> Unit>>()

    override fun on(event: String, listener: (KgValue) -> Unit): Subscription {
        val entry = event to listener
        listeners += entry
        return Subscription { listeners -= entry }
    }

    override fun emit(event: String, value: KgValue) {
        listeners.filter { it.first == event }.forEach { it.second(value) }
    }
}

fun obj(vararg entries: Pair<String, Any?>): KgObject = KgValue.of(mapOf(*entries)) as KgObject

/**
 * A fake runtime that behaves like the reference Node-RED for the recorded contract scenario: it stores flows and
 * extracts credentials, emits the deploy notifications, and offers inject/debug admin routes.
 */
class FakeRuntime(private val extraTypes: List<NodeType> = emptyList()) : AdminRuntime {
    val events = FakeEvents()
    private var flows = KgArray()
    private var revision = 0
    private val credentials = mutableMapOf<String, KgObject>()
    private var userSettings = KgObject()
    private var telemetry: Boolean? = null
    private var nextId = 0
    val deployments = mutableListOf<DeploymentType>()
    val warnings = mutableListOf<String>()

    override fun warn(message: String) {
        warnings += message
    }

    override val red: Red = object : Red {
        override val settings: Settings get() = error("not used")
        override val events: Events get() = this@FakeRuntime.events
        override val comms: Comms get() = error("not used")
        override val linkTargets: LinkTargets get() = error("not used")
        override val clock: KnotengruenClock get() = error("not used")
        override val util: RedUtil = object : RedUtil {
            override fun generateId(): String = "generated${nextId++}"
            override suspend fun evaluateNodeProperty(value: KgValue, type: String, node: KgNode, msg: KgObject?) =
                value
        }

        override fun getNode(id: String): KgNode? = null
        override fun t(key: String, params: Map<String, Any?>): String = key
    }

    private fun hasNode(id: String) = flows.items.any { (it as KgObject)["id"] == KgString(id) }

    override val nodeTypes: List<NodeType> = listOf(
        NodeType("junction", "node-red/junction", factory = { error("not used") }),
        NodeType(
            "inject",
            "node-red/inject",
            adminRoutes = listOf(
                AdminRoute("POST", "/inject/{id}") { red, request ->
                    val id = request.pathParams.getValue("id")
                    if (!hasNode(id)) return@AdminRoute AdminResponse(404)
                    red.events.emit(
                        "node-status",
                        obj(
                            "id" to "dbg1",
                            "status" to obj("shape" to "dot", "fill" to "grey", "text" to "hello")
                        )
                    )
                    // like the debug node: the message names the flow the debug node lives in
                    val z = flows.items.map { it as KgObject }.firstOrNull { it["id"] == KgString("dbg1") }?.get("z")
                        ?.let { (it as? KgString)?.value } ?: "tab1"
                    red.events.emit(
                        "comms",
                        obj(
                            "topic" to "debug",
                            "data" to obj(
                                "id" to "dbg1",
                                "z" to z,
                                "path" to z,
                                "name" to "out",
                                "property" to "payload",
                                "msg" to "hello",
                                "format" to "string[5]"
                            )
                        )
                    )
                    AdminResponse(200)
                }
            ),
            factory = { error("not used") }
        ),
        NodeType(
            "debug",
            "node-red/debug",
            adminRoutes = listOf(
                AdminRoute("POST", "/debug/{id}/{state}") { _, request ->
                    when (request.pathParams["state"]) {
                        "enable" -> AdminResponse(200)
                        "disable" -> AdminResponse(201)
                        else -> AdminResponse(404)
                    }
                }
            ),
            factory = { error("not used") }
        ),
        NodeType(
            "http request",
            "node-red/httprequest",
            credentials = mapOf("user" to CredentialDef(), "password" to CredentialDef("password")),
            factory = { error("not used") }
        )
    ) + extraTypes

    /** Like Node-RED's start-up: retained runtime notifications (call after admin-api is listening). */
    fun start() {
        emitRuntimeEvent("runtime-state", obj("state" to "start"))
        emitRuntimeEvent("runtime-deploy", obj("revision" to rev()))
    }

    private fun rev() = "rev$revision"

    private fun emitRuntimeEvent(id: String, payload: KgObject) {
        events.emit("runtime-event", obj("id" to id, "payload" to payload, "retain" to true))
    }

    override suspend fun getFlows() = FlowsState(flows.deepClone() as KgArray, rev())

    override suspend fun setFlows(flows: KgArray, credentials: KgObject?, type: DeploymentType): String {
        deployments += type
        val copy = flows.deepClone() as KgArray
        for (node in copy.items) {
            val n = node as KgObject
            (n.remove("credentials") as? KgObject)?.let { this.credentials[(n["id"] as KgString).value] = it }
        }
        this.flows = copy
        revision++
        restart()
        return rev()
    }

    override suspend fun reloadFlows(): String {
        restart()
        return rev()
    }

    private fun restart() {
        emitRuntimeEvent("runtime-state", obj("state" to "stop", "deploy" to true))
        if (hasNode("dbg1")) {
            events.emit("node-status", obj("id" to "dbg1", "status" to obj("fill" to "grey", "shape" to "ring")))
            events.emit("node-status", obj("id" to "dbg1", "status" to obj()))
        }
        emitRuntimeEvent("runtime-state", obj("state" to "start", "deploy" to true))
        emitRuntimeEvent("runtime-deploy", obj("revision" to rev()))
    }

    /** Stubs of the runtime context API (`runtimeAPI.context` in context_spec.js); null: unsupported (default). */
    var contextGetValue: (suspend (ContextRequest) -> KgValue)? = null
    var contextDelete: (suspend (ContextRequest) -> Unit)? = null

    override suspend fun getContext(request: ContextRequest): KgValue =
        contextGetValue?.invoke(request) ?: super.getContext(request)

    override suspend fun deleteContext(request: ContextRequest) {
        contextDelete?.invoke(request) ?: super.deleteContext(request)
    }

    var flowStateGet: (suspend () -> KgObject)? = null
    var flowStateSet: (suspend (String) -> KgObject)? = null

    override suspend fun getFlowState(): KgObject = flowStateGet?.invoke() ?: super.getFlowState()

    override suspend fun setFlowState(state: String): KgObject =
        flowStateSet?.invoke(state) ?: super.setFlowState(state)

    override suspend fun getNodeCredentials(id: String): KgObject? = credentials[id]

    override suspend fun getUserSettings(): KgObject = userSettings

    override suspend fun saveUserSettings(settings: KgObject) {
        userSettings = settings
    }

    override suspend fun getTelemetryEnabled(): Boolean? = telemetry

    override suspend fun setTelemetryEnabled(enabled: Boolean) {
        telemetry = enabled
    }
}
