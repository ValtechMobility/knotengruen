// detekt: port of Node-RED 21-debug.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsInspect
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.looseEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Port of `21-debug.js`: publishes messages (or a property) to the editor's debug sidebar via
 * `RED.comms.publish("debug", …)` in the [EncodeObject] format, logs them (`console`) and/or shows them as node
 * status (`tostatus`, `statusType` auto/msg/counter). JSONata (`targetType`/`statusType` `jsonata`) is unsupported.
 *
 * Node-RED's debug node also forwards WARN/ERROR log events to the sidebar (`RED.log.addHandler`); the node API has
 * no log access, so hosts wire that up with [publishLogEvent].
 */
public class DebugNode(env: NodeEnv) : KgNode(env) {
    /** `21-debug.js` assigns `this.name = n.name`: an empty (or non-string) name is kept as configured. */
    override val nodeName: KgValue get() = config["name"]

    private val unsupported: Exception? =
        if (config["targetType"] == KgString("jsonata") || config["statusType"] == KgString("jsonata")) {
            UnsupportedFeatureException("jsonata")
        } else {
            null
        }

    /** The message property shown (Node-RED `complete`): `"true"` for the whole message. */
    public val complete: String =
        config["complete"].takeIf { it.isTruthy() }?.toJsString()?.let { if (it == "false") "payload" else it }
            ?: "payload"
    private val console = config["console"].takeIf { it.isTruthy() }?.toJsString() ?: "false"
    private val tostatus: KgValue = config["tostatus"].takeIf { it.isTruthy() } ?: KgBool(false)
    private val statusType = config["statusType"].takeIf { it.isTruthy() }?.toJsString() ?: "auto"
    private val statusVal = config["statusVal"].takeIf { it.isTruthy() }?.toJsString() ?: complete
    private val tosidebar: KgValue = config["tosidebar"].takeIf { it != KgUndefined } ?: KgBool(true)
    private val debugLength = setting("debugMaxLength", DEFAULT_MAX_LENGTH)
    private val statusLength = setting("debugStatusLength", DEFAULT_STATUS_LENGTH)

    /** Whether messages are published to the sidebar (toggled by the editor via the admin routes). */
    public var active: Boolean = config["active"].let { it == KgNull || it == KgUndefined || it.isTruthy() }

    private var counter = 0
    private var lastTime = now()
    private var timeout: Job? = null
    private var oldState: String? = null

    init {
        if (tostatus.isTruthy()) {
            status(NodeStatus(fill = "grey", shape = "ring"))
            oldState = "{}"
        }
        if (statusType == "counter") {
            status(NodeStatus(fill = "blue", shape = "ring", text = counter.toString()))
        } else {
            status(NodeStatus(fill = "", shape = "", text = ""))
        }
        unsupported?.let { error(it) }
    }

    private fun setting(name: String, default: Int): Int =
        red.settings[name].takeIf { it.isTruthy() }?.toJsNumber()?.toInt() ?: default

    private fun now(): Double = red.clock.nowMillis().toDouble()

    /** Flow path of this node (Node-RED `node._flow.path`). */
    private val flowPath: String
        get() {
            val nodePath = env.getSetting("NR_NODE_PATH").toJsString()
            return nodePath.removeSuffix("/" + (config.alias ?: id))
        }

    private fun debugMessage(msg: KgObject, value: KgValue, property: String?): KgObject = KgObject().also {
        it["id"] = KgString(id)
        it["z"] = config["z"]
        it["_alias"] = config["_alias"]
        it["path"] = KgString(flowPath)
        it["name"] = config["name"]
        it["topic"] = msg["topic"]
        if (property != null) it["property"] = KgString(property)
        it["msg"] = value
    }

    private fun property(msg: KgObject, expr: String): KgValue = try {
        MessageProperty.get(msg, expr)
    } catch (ignored: Exception) {
        KgUndefined
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        if (unsupported != null) {
            done(unsupported)
            return
        }
        val statusMsg = msg["status"] as? KgObject
        val statusSource = statusMsg?.get("source") as? KgObject
        if (statusSource != null && statusSource["id"] == KgString(id)) {
            done()
            return
        }
        if (tostatus == KgBool(true)) {
            if (statusType == "counter") updateCounter() else updateStatus(msg)
        }
        if (complete == "true") {
            if (console == "true") log("\n" + JsInspect.inspect(msg, depth = 10))
            if (active && tosidebar.isTruthy()) sendDebug(red, debugMessage(msg, msg, null), debugLength)
            done()
        } else {
            val output = property(msg, complete)
            if (console == "true") {
                log(
                    when {
                        output is KgString -> (if ('\n' in output.value) "\n" else "") + output.value
                        output.jsTypeOf() == "object" -> "\n" + JsInspect.inspect(output, depth = 10)
                        else -> JsInspect.inspect(output)
                    }
                )
            }
            if (active &&
                tosidebar.looseEquals(KgBool(true))
            ) {
                sendDebug(red, debugMessage(msg, output, complete), debugLength)
            }
            done()
        }
    }

    private fun updateCounter() {
        val t = now()
        val difference = t - lastTime
        lastTime = t
        counter++
        if (difference > STATUS_DEBOUNCE_MS) {
            status(NodeStatus(fill = "blue", shape = "ring", text = counter.toString()))
        } else {
            timeout?.cancel()
            timeout = nodeScope.launch {
                delay(STATUS_RESET_DELAY_MS)
                status(NodeStatus(fill = "blue", shape = "ring", text = counter.toString()))
            }
        }
    }

    private fun updateStatus(msg: KgObject) {
        val output = if (statusType == "auto") {
            property(msg, complete.takeIf { it != "true" } ?: "payload")
        } else {
            property(msg, statusVal)
        }
        var st: KgValue = if (output is KgString) output else KgString(JsInspect.inspect(output))
        var fill = "grey"
        var shape = "dot"
        if (output is KgObject && output["fill"].isTruthy() && output["shape"].isTruthy() &&
            output["text"].isTruthy()
        ) {
            fill = output["fill"].toJsString()
            shape = output["shape"].toJsString()
            st = output["text"]
        }
        if (statusType == "auto") {
            if (msg.containsKey("error")) {
                fill = "red"
                st = property(msg, "error.message")
            }
            if (msg.containsKey("status")) {
                val s = msg["status"]
                fill = property(s, "fill").takeIf { it.isTruthy() }?.toJsString() ?: "grey"
                shape = property(s, "shape").takeIf { it.isTruthy() }?.toJsString() ?: "ring"
                st = property(s, "text").takeIf { it.isTruthy() } ?: KgString("")
            }
        }
        if (st == KgUndefined || st == KgNull) {
            throw io.github.valtechmobility.knotengruen.core.model.JsTypeError(
                "Cannot read properties of ${st.toJsString()} (reading 'length')"
            )
        }
        if (st is KgString && st.value.length > statusLength) st = KgString(st.value.substring(0, statusLength) + "...")
        val newStatus = KgObject().also {
            it["fill"] = KgString(fill)
            it["shape"] = KgString(shape)
            it["text"] = st
        }
        val state = KgJson.stringify(newStatus)
        if (state != oldState) {
            status(NodeStatus(fill = fill, shape = shape, text = st.toJsString()))
            oldState = state
        }
    }

    private fun property(value: KgValue, expr: String): KgValue = try {
        MessageProperty.get(value, expr)
    } catch (ignored: Exception) {
        KgUndefined
    }

    override suspend fun onClose(removed: Boolean) {
        if (oldState != null) status(NodeStatus.Clear)
        timeout?.cancel()
    }

    public companion object {
        /** The node type; the status counter reads the runtime's wall clock (`Red.clock`). */
        public val type: NodeType = NodeType(
            "debug",
            "node-red/debug",
            adminRoutes = listOf(
                AdminRoute("POST", "/debug/{state}", "debug.write") { red, request ->
                    val state = request.pathParams["state"]
                    if (state != "enable" && state != "disable") return@AdminRoute AdminResponse(HTTP_NOT_FOUND)
                    val nodes = (request.body as? KgObject)?.get("nodes") as? KgArray
                        ?: return@AdminRoute AdminResponse(HTTP_BAD_REQUEST)
                    nodes.items.forEach { id ->
                        (red.getNode(id.toJsString()) as? DebugNode)?.active = state == "enable"
                    }
                    AdminResponse(if (state == "enable") HTTP_OK else HTTP_CREATED)
                },
                AdminRoute("POST", "/debug/{id}/{state}", "debug.write") { red, request ->
                    val state = request.pathParams["state"]
                    if (state != "enable" && state != "disable") return@AdminRoute AdminResponse(HTTP_NOT_FOUND)
                    val node = red.getNode(request.pathParams["id"] ?: "") as? DebugNode
                        ?: return@AdminRoute AdminResponse(HTTP_NOT_FOUND)
                    node.active = state == "enable"
                    AdminResponse(if (state == "enable") HTTP_OK else HTTP_CREATED)
                }
            )
        ) { DebugNode(it) }

        private fun sendDebug(red: Red, msg: KgObject, maxLength: Int) {
            red.comms.publish("debug", EncodeObject.encode(msg, maxLength))
        }

        /**
         * Forwards a WARN/ERROR runtime log event to the debug sidebar, like the debug node's `RED.log` handler.
         * [message] is what the node logged (a String, a [KgValue] or a Throwable); the other arguments are the
         * log record's fields. Other levels are ignored.
         */
        public fun publishLogEvent(
            red: Red,
            level: LogLevel,
            message: Any,
            id: String? = null,
            type: String? = null,
            name: String? = null,
            z: String? = null,
            alias: String? = null,
            path: String? = null,
            timestamp: Double? = null,
        ) {
            if (level != LogLevel.WARN && level != LogLevel.ERROR) return
            val msg = KgObject()
            msg["level"] = KgNumber(level.level.toDouble())
            id?.let { msg["id"] = KgString(it) }
            type?.let { msg["type"] = KgString(it) }
            msg["msg"] = when (message) {
                is KgValue -> message
                is String -> KgString(message)
                else -> KgOpaque(message)
            }
            timestamp?.let { msg["timestamp"] = KgNumber(it) }
            alias?.let { msg["_alias"] = KgString(it) }
            z?.let { msg["z"] = KgString(it) }
            name?.let { msg["name"] = KgString(it) }
            path?.let { msg["path"] = KgString(it) }
            val maxLength = red.settings["debugMaxLength"].takeIf { it.isTruthy() }?.toJsNumber()?.toInt()
                ?: DEFAULT_MAX_LENGTH
            sendDebug(red, msg, maxLength)
        }
    }
}

private const val DEFAULT_MAX_LENGTH = 1000
private const val DEFAULT_STATUS_LENGTH = 32
private const val STATUS_DEBOUNCE_MS = 100
private const val STATUS_RESET_DELAY_MS = 200L
