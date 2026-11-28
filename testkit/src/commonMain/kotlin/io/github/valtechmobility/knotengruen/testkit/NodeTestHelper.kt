// detekt: port of node-red-node-test-helper; control flow mirrors the upstream code
@file:Suppress("LoopWithTooManyJumpStatements")
@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.AdminRequest
import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.EnvSource
import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime
import io.github.valtechmobility.knotengruen.core.runtime.LogEntry
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.core.runtime.NodeObserver
import io.github.valtechmobility.knotengruen.core.runtime.NodeRegistry
import io.github.valtechmobility.knotengruen.core.runtime.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.withTimeout

/** An `error(err, msg)` call made by a node. */
data class ErrorCall(val error: Any, val msg: KgObject?) {
    /** The error as Node-RED would stringify it (`"Error: …"` for exceptions). */
    val message: String get() = io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf(error)
}

/** Everything a node did through its [NodeEnv] (the test helper's `call:*` spies). */
class NodeCalls {
    val sends = mutableListOf<KgValue>()
    val received = mutableListOf<KgObject>()
    val statuses = mutableListOf<NodeStatus>()
    val errors = mutableListOf<ErrorCall>()
    val logs = mutableListOf<Pair<LogLevel, Any>>()

    val warnings: List<Any> get() = logs.filter { it.first == LogLevel.WARN }.map { it.second }
}

/**
 * The `helper` node type: records every message it receives. Use [awaitMessage] to wait (in virtual time)
 * for the next one.
 */
class HelperNode(env: NodeEnv) : KgNode(env) {
    /** All messages received so far. */
    val messages = mutableListOf<KgObject>()
    private val queue = Channel<KgObject>(Channel.UNLIMITED)
    private val listeners = mutableListOf<(KgObject) -> Unit>()

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        messages += msg
        queue.trySend(msg)
        listeners.toList().forEach { it(msg) }
    }

    /** Calls [listener] for each further message (like `helperNode.on("input", …)`). */
    fun onMessage(listener: (KgObject) -> Unit) {
        listeners += listener
    }

    /** Returns the next message not yet returned by this function, waiting up to [timeoutMs] (virtual time). */
    suspend fun awaitMessage(timeoutMs: Long = 10_000): KgObject = withTimeout(timeoutMs) { queue.receive() }

    /** Waits for the next [count] messages. */
    suspend fun awaitMessages(count: Int, timeoutMs: Long = 10_000): List<KgObject> =
        withTimeout(timeoutMs) { List(count) { queue.receive() } }

    /** True if no message is waiting for [awaitMessage]. */
    val isIdle: Boolean get() = queue.isEmpty

    companion object {
        val type = NodeType("helper", "testkit/helper") { HelperNode(it) }
    }
}

/**
 * Kotlin port of `node-red-node-test-helper`. Typical use in a `runTest`:
 * ```
 * val helper = NodeTestHelper(this)
 * helper.load(listOf(InjectNode.type),
 * """[{"id":"n1","type":"inject","wires":[["n2"]]},{"id":"n2","type":"helper"}]""")
 * helper.getNode("n1")!!.receive()
 * val msg = helper.helperNode("n2").awaitMessage()
 * helper.unload()
 * ```
 * The runtime runs on a [StandardTestDispatcher] sharing the test's scheduler, so `delay`s in nodes use virtual
 * time; use `advanceUntilIdle()`/`advanceTimeBy()` or [HelperNode.awaitMessage] to let messages flow. Its wall clock
 * ([clock], `Date.now()`) follows the same virtual time: by default the real time when the helper is created plus the
 * scheduler's time ([asKnotengruenClock]); pass another [clock] for fixed dates.
 * Like the JS helper, `RED._` returns keys untranslated unless another [translator] is given; keys of namespaces with
 * a catalog in [messages] (node module catalogs such as `ContribNodes().messages`, D48) are translated, so nodes
 * whose upstream code hard-codes its texts read as upstream.
 */
class NodeTestHelper(
    private val testScope: TestScope,
    private val settings: KgObject = KgObject(),
    private val env: Map<String, String> = emptyMap(),
    translator: Translator = I18n.identity,
    messages: List<MessageCatalog> = emptyList(),
    /** The runtime's wall clock (`KnotengruenRuntime.clock`, `Red.clock`). */
    val clock: KnotengruenClock = testScope.testScheduler.asKnotengruenClock(KnotengruenClock.System.nowMillis()),
    /** The runtime's local time zone (date formats, cron). */
    private val timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
) {
    private val translator: Translator = if (messages.isEmpty()) {
        translator
    } else {
        val catalogs = I18n(messages)
        Translator { key, params ->
            if (key.substringBefore(':', "") in catalogs.namespaces) {
                catalogs.translate(key, params)
            } else {
                translator.translate(key, params)
            }
        }
    }

    private var current: KnotengruenRuntime? = null
    private var scope: CoroutineScope? = null
    private val calls = mutableMapOf<String, NodeCalls>()
    private val logEntries = mutableListOf<LogEntry>()
    private val errorLog = mutableListOf<Pair<String, ErrorCall>>()

    /** All `error()` calls of all nodes in call order, as (node id, call). */
    val errorCalls: List<Pair<String, ErrorCall>> get() = errorLog

    /** The runtime of the last [load]. */
    val runtime: KnotengruenRuntime get() = current ?: error("NodeTestHelper.load() has not been called")

    /** All runtime log entries since [load] (the JS helper's `helper.log()`). */
    val logs: List<LogEntry> get() = logEntries

    private val observer = object : NodeObserver {
        private fun of(node: NodeEnv) = calls.getOrPut(node.config.id) { NodeCalls() }
        override fun onSend(node: NodeEnv, output: KgValue) {
            of(node).sends += output
        }
        override fun onReceive(node: NodeEnv, msg: KgObject) {
            of(node).received += msg
        }
        override fun onStatus(node: NodeEnv, status: NodeStatus) {
            of(node).statuses += status
        }
        override fun onError(node: NodeEnv, error: Any, msg: KgObject?) {
            val call = ErrorCall(error, msg)
            of(node).errors += call
            errorLog += node.config.id to call
        }
        override fun onLog(node: NodeEnv, level: LogLevel, message: Any) {
            of(node).logs += level to message
        }
    }

    /** Loads [flow] (JSON text) with the given node [types] (plus `helper`) and starts it. */
    suspend fun load(types: List<NodeType>, flow: String, credentials: String = "{}") =
        load(types, KgJson.parse(flow) as KgArray, KgJson.parse(credentials) as KgObject)

    /**
     * Loads [flow] with the given node [types] (plus `helper`) and starts it.
     * @throws MissingTypesException if the flow uses unregistered types.
     */
    suspend fun load(types: List<NodeType>, flow: KgArray, credentials: KgObject = KgObject()) {
        if (current != null) unload()
        val registry = NodeRegistry().apply {
            register(HelperNode.type)
            registerAll(types)
        }
        val runtimeScope = CoroutineScope(StandardTestDispatcher(testScope.testScheduler) + SupervisorJob())
        val runtime = KnotengruenRuntime(
            registry,
            settings,
            runtimeScope,
            EnvSource.of(env),
            translator,
            observer = observer,
            clock = clock,
            timeZone = timeZone
        )
        runtime.log.addHandler { logEntries += it }
        current = runtime
        scope = runtimeScope
        runtime.setFlows(flow, credentials)
        if (runtime.missingTypes.isNotEmpty()) throw MissingTypesException(runtime.missingTypes)
        runtime.startFlows()
    }

    /** Redeploys [flow] (full deploy) on the loaded runtime. */
    suspend fun setFlows(flow: String, credentials: String? = null) =
        runtime.setFlows(KgJson.parse(flow) as KgArray, credentials?.let { KgJson.parse(it) as KgObject })

    /** Redeploys [flow] with the deploy [type] (`full`, `nodes` or `flows` in the JS helper's `setFlows`). */
    suspend fun setFlows(flow: String, type: DeployType, credentials: String? = null) =
        runtime.setFlows(KgJson.parse(flow) as KgArray, credentials?.let { KgJson.parse(it) as KgObject }, type)

    /** An active node by id. */
    fun getNode(id: String): KgNode? = current?.getNode(id)

    /** The `helper` node [id]. */
    fun helperNode(id: String): HelperNode =
        getNode(id) as? HelperNode ?: error("node '$id' is not an active helper node")

    /** Calls the node [id] made through its env. */
    fun calls(id: String): NodeCalls = calls.getOrPut(id) { NodeCalls() }

    /**
     * Invokes an admin route of a loaded node type (the JS helper's `helper.request()`); [path] is matched
     * against [io.github.valtechmobility.knotengruen.core.model.AdminRoute.path] templates like `/inject/{id}`.
     */
    suspend fun adminRequest(method: String, path: String, body: KgValue = KgUndefined): AdminResponse {
        val rt = runtime
        for (type in rt.registry.all()) {
            for (route in type.adminRoutes) {
                if (!route.method.equals(method, ignoreCase = true)) continue
                val params = matchPath(route.path, path) ?: continue
                return route.handler(rt.red, AdminRequest(params, body))
            }
        }
        return AdminResponse(HTTP_NOT_FOUND)
    }

    /** Stops the flows and discards the runtime. */
    suspend fun unload() {
        val runtime = current
        val runtimeScope = scope
        current = null
        scope = null
        try {
            runtime?.close()
        } finally {
            runtimeScope?.cancel() // even if a node's close fails (MODEL-10)
            calls.clear()
            logEntries.clear()
            errorLog.clear()
        }
    }

    internal companion object {
        fun matchPath(template: String, path: String): Map<String, String>? {
            val t = template.trim('/').split('/')
            val p = path.substringBefore('?').trim('/').split('/')
            if (t.size != p.size) return null
            val params = mutableMapOf<String, String>()
            t.zip(p).forEach { (a, b) ->
                if (a.startsWith("{") && a.endsWith("}")) {
                    params[a.substring(1, a.length - 1)] = b
                } else if (a != b) {
                    return null
                }
            }
            return params
        }
    }
}

private const val HTTP_NOT_FOUND = 404
