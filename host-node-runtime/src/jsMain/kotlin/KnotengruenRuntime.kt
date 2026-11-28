// The exported JS API of the npm package `knotengruen-runtime` (DECISIONS D15, D55). It lives in the root package
// because Kotlin/JS nests CommonJS exports by package name; the root package keeps them flat
// (`require("knotengruen-runtime").createRuntime`). Everything here only adapts runtime-embed / nodes-host to
// Promises, listeners and plain JS objects; the conversions live in
// io.github.valtechmobility.knotengruen.host.node.runtime.
@file:OptIn(ExperimentalJsExport::class)

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.host.node.runtime.JsEvents
import io.github.valtechmobility.knotengruen.host.node.runtime.JsValues
import io.github.valtechmobility.knotengruen.host.node.runtime.Listeners
import io.github.valtechmobility.knotengruen.host.node.runtime.Options
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.js.Promise

/** Options of [createRuntime]: Node-RED settings plus facade keys; declared in the package's `.d.ts`. */
external interface RuntimeOptions

/**
 * Creates a Knotengruen runtime with all node modules of this project (common, function, sequence, network) and the
 * `host in` / `host out` bridge nodes. Nothing runs until [KnotengruenRuntime.start].
 * @throws Error with `code` `INVALID_ARGUMENT` for invalid options.
 */
@JsExport
fun createRuntime(options: RuntimeOptions? = null): KnotengruenRuntime = try {
    KnotengruenRuntime(options)
} catch (e: IllegalArgumentException) {
    throw JsEvents.error(e).unsafeCast<Throwable>()
}

/**
 * An embedded Knotengruen runtime for flows compatible with Node-RED 5.0.8 (no HTTP admin API). Create it with
 * [createRuntime].
 */
@JsExport
class KnotengruenRuntime internal constructor(options: RuntimeOptions?) {
    private val listeners = Listeners(EVENTS)

    /** The Kotlin runtime behind this facade, for Kotlin/JS extensions such as knotengruen-admin (not exported). */
    @JsExport.Ignore
    val knotengruen: Knotengruen = Options.build(options.asDynamic()) { listeners.emit("log", JsEvents.log(it)) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val collectors = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val channels = mutableMapOf<String, HostChannel>()

    init {
        forward(knotengruen.statuses, "status") { JsEvents.status(it) }
        forward(knotengruen.debugMessages, "debug") { JsValues.toJs(it) }
        forward(knotengruen.uncaughtErrors, "uncaughtError") { JsEvents.uncaughtError(it) }
        forward(knotengruen.events, "runtime") { JsEvents.runtime(it) }
    }

    /** `"created"`, `"started"`, `"stopped"` or `"closed"`. */
    val state: String get() = knotengruen.state.value.name.lowercase()

    /** The registered node types (e.g. `"inject"`, `"host in"`). */
    val nodeTypes: Array<String> get() = knotengruen.nodeTypes.map { it.type }.toTypedArray()

    /** Starts the flows (loading them from `flows.json` first when `fileStorage` is on). */
    fun start(): Promise<Unit> = promise { knotengruen.start() }

    /**
     * Stops the flows and closes the context stores like Node-RED's `RED.stop()` (`localfilesystem` writes its cache);
     * [start] opens the stores again and runs the flows.
     */
    fun stop(): Promise<Unit> = promise { knotengruen.stop() }

    /**
     * The flow run state, `"start"` or `"stop"` (Node-RED `flows.state()`): `"stop"` before [start], after [stop] and
     * while [stopFlows] keeps the flows of a started runtime stopped.
     */
    val flowState: String get() = if (knotengruen.flowState.value == Knotengruen.FlowState.STARTED) "start" else "stop"

    /**
     * Stops the flows without stopping the runtime, like the editor's Deploy menu "Stop flows": the deployed flows
     * stay, deploys save without starting them, and with `fileStorage` the state is kept in `.config.runtime.json`,
     * so a restarted runtime does not start the flows until [startFlows].
     */
    fun stopFlows(): Promise<Unit> = promise { knotengruen.stopFlows() }

    /** Starts flows stopped by [stopFlows] and keeps that state ("Start flows"). */
    fun startFlows(): Promise<Unit> = promise { knotengruen.startFlows() }

    /** Stops the flows and releases the runtime for good; idempotent. Listeners are removed. */
    fun close(): Promise<Unit> = promise {
        knotengruen.close()
        listeners.clear()
        channels.values.forEach { it.close() }
        collectors.cancel()
    }

    /**
     * Deploys [flows] (flow JSON text or an array of node objects) and resolves to the new revision. [credentials]
     * (`{nodeId: {...}}`) replaces all stored credentials; [type] is `"full"` (default), `"nodes"` or `"flows"`.
     * Rejects with `code` `MISSING_TYPES` (and `types`) if the flows use unknown node types; nothing is deployed then.
     */
    fun setFlows(flows: Any, credentials: Any? = null, type: String? = null): Promise<String> {
        // convert synchronously: the caller may modify its objects after the call
        val converted = runCatching {
            val creds = credentials?.let {
                JsValues.fromJs(it) as? KgObject
                    ?: throw IllegalArgumentException("credentials must be an object")
            }
            val deployType = when (type) {
                null, "full" -> DeployType.FULL
                "nodes" -> DeployType.NODES
                "flows" -> DeployType.FLOWS
                else -> throw IllegalArgumentException("type must be \"full\", \"nodes\" or \"flows\"")
            }
            Triple(if (flows is String) flows else JsValues.fromJs(flows), creds, deployType)
        }
        return promise {
            val (f, creds, deployType) = converted.getOrThrow()
            when (f) {
                is String -> knotengruen.setFlows(f, creds, deployType)
                is KgArray -> knotengruen.setFlows(f, creds, deployType)
                else -> throw IllegalArgumentException("flows must be a JSON string or an array")
            }
        }
    }

    /** Resolves to `{flows, rev}`: the deployed flows (without credentials) and their revision. */
    fun getFlows(): Promise<dynamic> = promise {
        val deployed = knotengruen.getFlows()
        val result: dynamic = js("({})")
        result.flows = JsValues.toJs(deployed.flows)
        result.rev = deployed.revision
        result
    }

    /** Reloads the flows from `flows.json` (needs `fileStorage`) and resolves to the revision. */
    fun reload(): Promise<String> = promise { knotengruen.reload() }

    /**
     * Adds [listener] for [event] (`"status"`, `"debug"`, `"log"`, `"uncaughtError"`, `"runtime"`); returns a
     * function that removes it. Listeners are called asynchronously, never during a call of this API.
     */
    fun on(event: String, listener: (dynamic) -> Unit): () -> Unit = rethrow { listeners.add(event, listener) }

    /** Removes [listener] from [event]. */
    fun off(event: String, listener: (dynamic) -> Unit): Unit = rethrow { listeners.remove(event, listener) }

    /** The host channel [name], connected to `host in` / `host out` nodes with that channel. */
    fun channel(name: String): HostChannel = channels.getOrPut(name) { HostChannel(name, this) }

    // ---- internals -------------------------------------------------------------------------------------------

    internal fun hostChannel(name: String) = knotengruen.host.channel(name)

    internal fun <T> promise(block: suspend () -> T): Promise<T> = Promise { resolve, reject ->
        scope.launch {
            val result = try {
                block()
            } catch (e: Throwable) {
                reject(JsEvents.error(e).unsafeCast<Throwable>())
                return@launch
            }
            resolve(result)
        }
    }

    internal fun <T> collect(flow: Flow<T>, onEach: (T) -> Unit): Job =
        // UNDISPATCHED: the hot flow is subscribed before this returns, so nothing emitted afterwards is missed
        collectors.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { onEach(it) } }

    private fun <T> forward(flow: Flow<T>, event: String, convert: (T) -> Any?) =
        collect(flow) { if (listeners.has(event)) listeners.emit(event, convert(it)) }

    private companion object {
        val EVENTS = setOf("status", "debug", "log", "uncaughtError", "runtime")
    }
}

/** A channel between the host and `host in` / `host out` nodes; obtained with [KnotengruenRuntime.channel]. */
@JsExport
class HostChannel internal constructor(
    /** The channel name configured in the nodes. */
    val name: String,
    private val runtime: KnotengruenRuntime,
) {
    private val listeners = Listeners(setOf("message"))
    private var collector: Job? = null

    /**
     * Sends [msg] (a plain object; converted immediately) from every running `host in` node of this channel and
     * resolves to their number (0 if none runs). A missing `_msgid` is added.
     */
    fun send(msg: Any): Promise<Int> {
        val converted = runCatching {
            JsValues.fromJs(msg) as? KgObject
                ?: throw IllegalArgumentException("msg must be an object")
        }
        return runtime.promise { runtime.hostChannel(name).send(converted.getOrThrow()) }
    }

    /**
     * Adds [listener] for `"message"`: called with every message reaching a `host out` node of this channel while
     * at least one listener is registered. Returns a function that removes the listener.
     */
    fun on(event: String, listener: (dynamic) -> Unit): () -> Unit = rethrow {
        listeners.add(event, listener)
        if (collector == null) {
            collector =
                runtime.collect(runtime.hostChannel(name).messages) { listeners.emit("message", JsValues.toJs(it)) }
        }
        val remove = { off(event, listener) }
        remove
    }

    /** Removes [listener]; the channel stops buffering messages when the last listener is removed. */
    fun off(event: String, listener: (dynamic) -> Unit): Unit = rethrow {
        listeners.remove(event, listener)
        if (!listeners.has("message")) {
            collector?.cancel()
            collector = null
        }
    }

    internal fun close() {
        listeners.clear()
        collector?.cancel()
        collector = null
    }
}

/** Runs [block], turning Kotlin argument errors into JS `Error`s with a `code`. */
private inline fun <T> rethrow(block: () -> T): T = try {
    block()
} catch (e: IllegalArgumentException) {
    throw JsEvents.error(e).unsafeCast<Throwable>()
}
