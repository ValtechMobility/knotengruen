// detekt: port of Node-RED runtime/lib/nodes/Node.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.ConfigChange
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsRegExp
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeConfig
import io.github.valtechmobility.knotengruen.core.model.NodeContext
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.LogEntry
import io.github.valtechmobility.knotengruen.core.runtime.isTruthyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One message on its way from a node output to a destination (Node-RED SendEvent). */
internal class SendEvent(val msg: KgObject, val sourcePort: Int, val destinationId: String, val cloneMessage: Boolean)

/**
 * The runtime side of a node (port of Node-RED's `Node.js`): wiring, send/receive, done/error/status routing,
 * logging and close. Implements the [NodeEnv] handed to the node implementation.
 */
internal class NodeInstance(
    val flow: Flow,
    override val config: NodeConfig,
    override val configChange: ConfigChange = ConfigChange.UNCHANGED,
) : NodeEnv {
    private val runtime get() = flow.runtime
    val id: String = config.id
    val type: String = config.type
    val z: String? = config.z
    val g: String? = config.g
    val name: String? = config.name

    /** Node-RED `node.name` ([KgNode.nodeName]; while the node is constructed, the base `Node`'s truthy name). */
    val nodeName: KgValue
        get() = if (::node.isInitialized) node.nodeName else config["name"].takeIf { it.isTruthy() } ?: KgUndefined

    /** Node-RED `_log`: a log record carries `name` only if `node.name` is truthy. */
    private val logName: String? get() = nodeName.takeIf { it.isTruthy() }?.toJsString()
    val alias: String? = config.alias
    val path: String = "${flow.path}/${alias ?: id}"

    lateinit var node: KgNode

    private val job = SupervisorJob(runtime.job)
    override val nodeScope: CoroutineScope = CoroutineScope(
        runtime.dispatcherContext + job + CoroutineExceptionHandler { _, e -> logEntry(LogLevel.ERROR, e) }
    )

    private var inputClosed = false
    private var createdContext: NodeContext? = null

    var wires: List<List<String>> = config.wires
        private set
    private var wireCount = 0
    private var singleWire: String? = null

    init {
        updateWires(wires)
    }

    /** Node-RED `updateWires`: no wires → send is a no-op; exactly one wire → fast path. */
    fun updateWires(newWires: List<List<String>>) {
        wires = newWires
        wireCount = newWires.sumOf { it.size }
        singleWire = if (newWires.size == 1 && newWires[0].size == 1) newWires[0][0] else null
    }

    override val red: Red get() = runtime.red

    override val context: NodeContext
        get() = createdContext ?: runtime.contextProvider.nodeContext(alias ?: id, z).also { createdContext = it }

    override fun getSetting(name: String): KgValue = when (name) {
        "NR_NODE_NAME" -> nodeName
        "NR_NODE_ID" -> KgString(id)
        "NR_NODE_PATH" -> KgString(path)
        else -> (g?.let { flow.groups[it] } ?: flow).getSetting(name)
    }

    // ---- send -------------------------------------------------------------------------------------------------

    override fun send(output: KgValue) {
        runtime.observer?.onSend(this, output)
        if (wireCount == 0) return
        when (output) {
            KgNull, KgUndefined -> return

            is KgObject -> {
                val wire = singleWire
                if (wire != null) {
                    ensureMsgId(output)
                    flow.send(listOf(SendEvent(output, 0, wire, cloneMessage = false)))
                } else {
                    sendPorts(listOf(output))
                }
            }

            is KgArray -> sendPorts(output.items)

            else -> reportNonMessage(output)
        }
    }

    private fun sendPorts(ports: List<KgValue>) {
        val events = mutableListOf<SendEvent>()
        var msgSent = false
        var sentMessageId: KgValue? = null
        var hasMissingIds = false
        wires.forEachIndexed { port, targets ->
            if (port >= ports.size) return@forEachIndexed
            val portValue = ports[port]
            if (portValue == KgNull || portValue == KgUndefined) return@forEachIndexed
            val msgs = if (portValue is KgArray) portValue.items else listOf(portValue)
            for (target in targets) {
                for (m in msgs) {
                    if (m == KgNull || m == KgUndefined) continue
                    if (m !is KgObject) {
                        reportNonMessage(m)
                        continue
                    }
                    if (!m["_msgid"].isTruthy()) hasMissingIds = true
                    if (sentMessageId == null || !sentMessageId.isTruthy()) sentMessageId = m["_msgid"]
                    events += SendEvent(m, port, target, cloneMessage = msgSent)
                    msgSent = true
                }
            }
        }
        val msgId = sentMessageId?.takeIf { it.isTruthy() } ?: KgString(runtime.generateId())
        if (hasMissingIds) events.forEach { if (!it.msg["_msgid"].isTruthy()) it.msg["_msgid"] = msgId }
        flow.send(events)
    }

    /**
     * Primitives: Node-RED's "non-message-returned" error. Other JS objects (Buffer, Date, arrays, opaque values) are
     * delivered as messages by Node-RED, but messages here are [KgObject]s (D4/D9): reported as unsupported.
     */
    private fun reportNonMessage(value: KgValue) {
        val type = value.jsTypeOf()
        if (type != "object") {
            error(runtime.runtimeMessage("nodes.flow.non-message-returned", "type" to type), null)
            return
        }
        val name = when (value) {
            is KgBuffer -> "Buffer"
            is KgDate -> "Date"
            is KgArray -> "Array"
            is KgOpaque -> if (value.value is JsRegExp) "RegExp" else "object"
            else -> "object"
        }
        error("unsupported: message of type $name", null)
    }

    private fun ensureMsgId(msg: KgObject) {
        if (!msg["_msgid"].isTruthy()) msg["_msgid"] = KgString(runtime.generateId())
    }

    // ---- receive ----------------------------------------------------------------------------------------------

    /** Node-RED `receive`: runs the input handler immediately (until its first suspension). */
    override fun receive(msg: KgObject) {
        ensureMsgId(msg)
        if (inputClosed) return
        nodeScope.launch(start = CoroutineStart.UNDISPATCHED) { handleInput(msg) }
    }

    /** Asynchronous delivery from a wire (Node-RED `setImmediate(() => node.receive(msg))`). */
    fun deliver(msg: KgObject) {
        if (runtime.syncDelivery) {
            receive(msg)
        } else {
            nodeScope.launch {
                ensureMsgId(msg)
                handleInput(msg)
            }
        }
    }

    private suspend fun handleInput(msg: KgObject) {
        if (inputClosed) return
        runtime.observer?.onReceive(this, msg)
        try {
            node.onInput(msg, Send { send(it) }, Done { err -> complete(msg, err) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error(e, msg)
        }
    }

    /** Node-RED `_complete`: an error goes to catch nodes, success to complete nodes. */
    private fun complete(msg: KgObject, error: Any?) {
        if (isTruthyError(error)) error(error!!, msg) else flow.handleComplete(this, msg)
    }

    // ---- status / error / log ---------------------------------------------------------------------------------

    override fun status(status: NodeStatus) {
        val obj = KgObject()
        status.fill?.let { obj["fill"] = KgString(it) }
        status.shape?.let { obj["shape"] = KgString(it) }
        status.text?.let { obj["text"] = KgString(it) }
        statusObject(obj)
    }

    /** `node.status(obj)` with an arbitrary status object (used by the subflow-status node). */
    fun statusObject(status: KgObject) {
        runtime.observer?.let { observer ->
            fun prop(key: String) = status[key].takeIf { it != KgUndefined }?.toJsString()
            observer.onStatus(this, NodeStatus(prop("fill"), prop("shape"), prop("text")))
        }
        flow.nodeStatus(this, status)
    }

    override fun error(error: Any, msg: KgObject?) {
        runtime.observer?.onError(this, error, msg)
        val handled = msg != null && flow.handleError(this, error, msg)
        if (!handled) logEntry(LogLevel.ERROR, error, msg)
    }

    override fun log(level: LogLevel, message: Any) {
        runtime.observer?.onLog(this, level, message)
        logEntry(level, message)
    }

    private fun logEntry(level: LogLevel, message: Any, sourceMsg: KgObject? = null) = flow.log(
        LogEntry(level, message, id = id, type = type, name = logName, z = z, alias = alias, sourceMsg = sourceMsg)
    )

    // ---- close ------------------------------------------------------------------------------------------------

    /** Node-RED `stopNode`: close with `nodeCloseTimeout`, then stop input and cancel [nodeScope]. */
    suspend fun close(removed: Boolean) {
        val finished = withTimeoutOrNull(runtime.nodeCloseTimeout) {
            try {
                node.onClose(removed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Node-RED swallows errors thrown by close handlers
            }
            true
        }
        if (finished == null) {
            error(runtime.runtimeMessage("nodes.flows.stopping-error", "message" to "Close timed out"), null)
        }
        inputClosed = true
        if (createdContext != null) runtime.contextProvider.delete(alias ?: id, z)
        job.cancel()
    }

    /** Cancels coroutines of a node whose constructor failed. */
    fun abandon() {
        inputClosed = true
        job.cancel()
    }
}
