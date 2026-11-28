// Knotengruen is the stable facade over the runtime internals (DECISIONS D37)
@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime
import io.github.valtechmobility.knotengruen.core.runtime.LogEntry
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.core.runtime.NodeRegistry
import io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf
import io.github.valtechmobility.knotengruen.core.runtime.flow.FlowConfigParser
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.kotlincrypto.hash.sha2.SHA256

/**
 * Creates an embedded Knotengruen runtime configured by [configure] (see [KnotengruenConfig]). Nothing runs until
 * [Knotengruen.start]. Texts are translated with Node-RED's en-US catalogs and those of the node modules
 * ([KnotengruenMessages.Default]).
 */
public fun Knotengruen(configure: KnotengruenConfig.() -> Unit = {}): Knotengruen =
    Knotengruen(KnotengruenMessages.Default, configure)

/**
 * Creates an embedded Knotengruen runtime like `Knotengruen { … }` whose texts come from [messages], e.g.
 * [KnotengruenMessages.None] for an app without message catalogs (texts are keys; DECISIONS D48).
 */
public fun Knotengruen(messages: KnotengruenMessages, configure: KnotengruenConfig.() -> Unit = {}): Knotengruen =
    Knotengruen(KnotengruenConfig().apply(configure), messages)

/**
 * An embedded Knotengruen runtime (runs flows compatible with Node-RED 5.0.8) without the HTTP admin API (DECISIONS
 * D14).
 *
 * Typical lifecycle: create with [Knotengruen] `{ ... }`, collect the observability flows you need, [setFlows] (or let
 * [start] load them from the configured storage), [start], and finally [close].
 *
 * Threading (DECISIONS D8): flows run on [KnotengruenConfig.dispatcher] limited to parallelism 1, i.e. never on two
 * threads at once. Every suspending function of this class may be called from any thread or dispatcher; it switches to
 * the runtime dispatcher itself. Lifecycle and deploy calls are serialised. Observability flows are hot: they only see
 * what happens while they are collected and drop the oldest items if a collector falls more than [OBSERVER_BUFFER]
 * items behind; use [KnotengruenConfig.logger] for logs that must not be missed.
 */
public class Knotengruen internal constructor(config: KnotengruenConfig, messages: KnotengruenMessages) {
    /** Lifecycle state of a [Knotengruen]. */
    public enum class State {
        /** Created; flows may be set but do not run. */
        CREATED,

        /** Flows are running (or waiting for a deploy without flows). */
        STARTED,

        /** Flows were stopped; [start] starts them again. */
        STOPPED,

        /** Closed for good; every further call except [close] fails. */
        CLOSED,
    }

    /**
     * Node-RED's flow run state (`GET /flows/state`, the editor's Deploy menu "Stop flows"/"Start flows"), see
     * [flowState].
     */
    public enum class FlowState {
        /** Node-RED `"start"`: the flows were started (also while they wait for missing node types). */
        STARTED,

        /** Node-RED `"stop"`: not started yet, stopped, or kept stopped by [stopFlows]. */
        STOPPED,
    }

    /** The node modules passed to [KnotengruenConfig.nodes], in registration order. */
    public val nodeModules: List<NodeModule> = config.modules.toList()

    /** All registered node types (modules first, then [KnotengruenConfig.nodeTypes]). */
    public val nodeTypes: List<NodeType>

    private val storage: FlowStorage? = config.storage

    // limitedParallelism(1) makes any host dispatcher single-threaded (D8); it keeps a test dispatcher's virtual time
    private val scope =
        CoroutineScope(SupervisorJob() + (config.dispatcher ?: Dispatchers.Default).limitedParallelism(1))
    private val runtime: KnotengruenRuntime
    private val lock = Mutex()
    private val stateFlow = MutableStateFlow(State.CREATED)
    private var revision: String = revisionOf(KgArray())
    private var flowsLoaded = false
    private var storageReady = false
    private var flowStateLoaded = false
    private val flowStateFlow = MutableStateFlow(FlowState.STOPPED)

    /** A [start] failed with missing types: like Node-RED, the next successful deploy starts the flows (EMB-2). */
    private var startRequested = false

    /** Indexes of host loggers that threw (reported once each). */
    private val failedLoggers = mutableSetOf<Int>()

    private val eventFlow = hotFlow<RuntimeEvent>()
    private val statusFlow = hotFlow<NodeStatusUpdate>()
    private val debugFlow = hotFlow<KgObject>()
    private val logFlow = hotFlow<LogEvent>()
    private val errorFlow = hotFlow<UncaughtError>()

    init {
        val registry = NodeRegistry().apply {
            nodeModules.forEach { registerModule(it) }
            registerAll(config.extraTypes)
        }
        nodeTypes = registry.all()
        runtime = KnotengruenRuntime(
            registry,
            config.settings.deepClone() as KgObject,
            scope,
            envSource = config.env,
            translator = I18n(messages.catalogs(nodeModules)),
            clock = config.clock
        )
        val loggers = config.loggers.toList()
        runtime.log.addHandler { entry -> onLog(entry, loggers) }
        runtime.events.on("node-status") { onStatus(it as KgObject) }
        runtime.events.on("runtime-event") { onRuntimeEvent(it as KgObject) }
        runtime.events.on("flows:started") { syncFlowState() }
        runtime.events.on("flows:stopped") { syncFlowState() }
        runtime.events.on("flows:started") { eventFlow.tryEmit(RuntimeEvent.FlowsStarted) }
        runtime.events.on("flows:stopped") { eventFlow.tryEmit(RuntimeEvent.FlowsStopped) }
        runtime.comms.subscribe { if (it.topic == "debug") (it.data as? KgObject)?.let { d -> debugFlow.tryEmit(d) } }
    }

    /** The current lifecycle state. */
    public val state: StateFlow<State> = stateFlow.asStateFlow()

    /**
     * The flow run state (Node-RED's `flows.state()`): [FlowState.STARTED] while the flows run, [FlowState.STOPPED]
     * before [start], after [stop] or [stopFlows], and while a stored [stopFlows] keeps the flows of a started runtime
     * stopped. Unlike [state] it does not tell whether the runtime itself is started.
     */
    public val flowState: StateFlow<FlowState> = flowStateFlow.asStateFlow()

    /** Lifecycle and deploy notifications. */
    public val events: Flow<RuntimeEvent> = eventFlow.asSharedFlow()

    /** Node status changes (what the editor shows under nodes). */
    public val statuses: Flow<NodeStatusUpdate> = statusFlow.asSharedFlow()

    /**
     * Output of debug nodes with "debug window" enabled: exactly the object the editor's debug sidebar receives
     * (`{id, z, path, name, topic, property, msg, format, ...}`, with `msg` encoded and truncated like Node-RED).
     */
    public val debugMessages: Flow<KgObject> = debugFlow.asSharedFlow()

    /**
     * Every ERROR log record that names a node: errors reported by nodes that no catch node handled (`node.error`,
     * `done(err)`), and also node constructor errors, subflow-instance start errors and flow start errors (their
     * [UncaughtError.nodeId] is the flow id).
     */
    public val uncaughtErrors: Flow<UncaughtError> = errorFlow.asSharedFlow()

    /** Runtime log records up to [level] (default INFO: FATAL, ERROR, WARN and INFO). */
    public fun logs(level: LogLevel = LogLevel.INFO): Flow<LogEvent> = logFlow.filter { it.level.level <= level.level }

    /**
     * Starts the flows. On the first start with a [KnotengruenConfig.storage] and no [setFlows] call before, the flows
     * are loaded from the storage first. Does nothing if already started.
     *
     * A start that fails with [MissingTypesException] is remembered, like Node-RED's runtime that is started and waits
     * for the missing types: the next successful [setFlows] or [reload] starts the flows without another `start()`
     * ([stop] cancels this). Other failures are not remembered.
     * @throws MissingTypesException if the stored flows use unregistered node types (nothing is started).
     * @throws io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreException if a context store
     * cannot be opened   (e.g. an invalid `localfilesystem` file).
     * @throws io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException if the stored credentials
     * are encrypted.
     * @throws kotlinx.io.IOException if the storage cannot be read.
     * @throws IllegalStateException if closed.
     */
    public suspend fun start(): Unit = op {
        if (stateFlow.value == State.STARTED) return@op
        startRequested = false
        loadFlowState()
        try {
            if (!flowsLoaded && storage != null) load()
        } catch (e: MissingTypesException) {
            startRequested = true
            throw e
        }
        runFlows()
    }

    /**
     * Stops the flows without stopping the runtime, like the editor's Deploy menu "Stop flows" (Node-RED
     * `runtimeAPI.flows.setState({state: "stop"})`): the nodes are closed, the deployed flows stay ([getFlows]), a
     * deploy saves new flows without starting them, and [state] stays [State.STARTED]. The state is kept in the
     * [KnotengruenConfig.storage] (`FileFlowStorage`: `runtimeFlowState` in `.config.runtime.json`), so a restarted
     * runtime loads the flows but does not start them until [startFlows]; storages without
     * [FlowStorage.saveRuntimeFlowState] keep it only in memory. Before [start] (or after [stop]) only the state is
     * set. A `runtimeFlowState` runtime setting ([KnotengruenConfig.setting]) takes precedence, like Node-RED's
     * `settings.js`: then this call stops the running flows but changes no state. A failure to save the state is
     * logged as WARN. The context stores stay open (like Node-RED): `localfilesystem` files changed meanwhile are not
     * read again and are overwritten by the next write of their scope; use [stop] for that.
     * @throws IllegalStateException if closed.
     */
    public suspend fun stopFlows(): Unit = op {
        setRuntimeFlowState(FLOW_STATE_STOP)
        if (stateFlow.value == State.STARTED) runtime.stop()
    }

    /**
     * Starts flows stopped by [stopFlows] (the editor's "Start flows", Node-RED `setState({state: "start"})`) and
     * stores that state. On a started runtime the flows are started (as in Node-RED also when they already run: then
     * only the `runtime-state` notification is repeated); before [start] (or after [stop]) only the state is set.
     * Flows with missing node types wait for them as after a deploy. @throws IllegalStateException if closed.
     */
    public suspend fun startFlows(): Unit = op {
        setRuntimeFlowState(FLOW_STATE_START)
        if (stateFlow.value == State.STARTED) runtime.startFlows()
    }

    /** Node-RED `settings.set('runtimeFlowState', state)` (errors ignored there; logged here). */
    private suspend fun setRuntimeFlowState(state: String) {
        flowStateLoaded = true
        if (!runtime.runtimeFlowStateWritable) return
        runtime.runtimeFlowState = state
        val storage = storage ?: return
        try {
            initStorage(storage)
            storage.saveRuntimeFlowState(state)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runtime.log.log(LogLevel.WARN, "cannot save the flow state '$state': ${errorMessageOf(e)}")
        }
    }

    /** Node-RED reads `runtimeFlowState` with the runtime settings at start-up. */
    private suspend fun loadFlowState() {
        if (flowStateLoaded) return
        val storage = storage ?: return
        initStorage(storage)
        storage.getRuntimeFlowState()?.let { runtime.runtimeFlowState = it }
        flowStateLoaded = true
    }

    private fun syncFlowState() {
        flowStateFlow.value = if (runtime.flowState == FLOW_STATE_START) FlowState.STARTED else FlowState.STOPPED
    }

    private suspend fun runFlows() {
        runtime.startFlows()
        startRequested = false
        setState(State.STARTED)
    }

    /**
     * Stops all flows and closes the context stores, like Node-RED's runtime `stop()` (`stopFlows()` then
     * `closeContextsPlugin()`); [start] opens the stores again and runs the flows. A `localfilesystem` store writes its
     * pending changes and reads its files again on [start]; a configured `memory` store starts empty again (Node-RED
     * creates the stores anew in `start()`); without `contextStorage` the default memory store keeps flow and global
     * context (node context is deleted when the nodes close, as on every stop). Use [stopFlows] to stop the flows only.
     * Does nothing unless started.
     * @throws IllegalStateException if closed.
     * @throws Exception whatever flushing the context threw (e.g. kotlinx-io `IOException`); the flows are stopped.
     */
    public suspend fun stop(): Unit = op {
        startRequested = false
        if (stateFlow.value != State.STARTED) return@op
        try {
            runtime.stop()
        } finally {
            // also if stopping failed: the next start() must load the stores again
            setState(State.STOPPED)
            runtime.closeContextStores()
        }
    }

    /**
     * Stops the flows, closes the context stores and releases the runtime dispatcher. Idempotent; afterwards every
     * other call fails with [IllegalStateException].
     *
     * `close()` always ends in [State.CLOSED] with every runtime coroutine (node timers, the context flush timer)
     * cancelled — also when the caller is cancelled or stopping/flushing throws (the exception is rethrown afterwards).
     * Once no other lifecycle call is in progress, stopping the flows and flushing the context are **not cancellable**:
     * `close()` then returns after at most about [KnotengruenConfig.nodeCloseTimeout] (default 15 s) plus the flush, so
     * hosts with a deadline (e.g. `Service.onDestroy`) set `nodeCloseTimeout` below it. Waiting for a deploy in
     * progress comes on top (worst case about 2 × `nodeCloseTimeout` plus storage I/O). If the caller is cancelled
     * while it still waits for another lifecycle call, the runtime is cancelled without stopping or flushing; the state
     * stays [State.CLOSED] and [RuntimeClosedListener]s are notified when that call has finished.
     * @throws Exception whatever stopping the flows or flushing the context threw (e.g. kotlinx-io `IOException`),
     *   after the runtime has been closed.
     */
    public suspend fun close() {
        if (stateFlow.value == State.CLOSED) return
        var locked = false
        try {
            lock.withLock {
                locked = true
                try {
                    if (!closed.value) withContext(NonCancellable) { runtime.withRuntime { this.close() } }
                } finally {
                    markClosed()
                    withContext(NonCancellable) { notifyClosed() }
                }
            }
        } finally {
            // cancelled (or failed) while another lifecycle call holds the lock: cancel the runtime now; that call
            // notifies the node modules when it releases the lock (see op)
            if (!locked) markClosed()
        }
    }

    /** Never leaves [State.CLOSED] (a lifecycle call may still finish after a cancelled [close]). */
    private fun setState(state: State) = stateFlow.update { if (it == State.CLOSED) it else state }

    private val closed = MutableStateFlow(false)
    private val closeNotified = MutableStateFlow(false)

    private fun markClosed() {
        stateFlow.value = State.CLOSED
        if (closed.compareAndSet(expect = false, update = true)) scope.cancel()
    }

    /** Tells [RuntimeClosedListener] modules once, on the runtime dispatcher, while holding the lifecycle lock. */
    private suspend fun notifyClosed() {
        if (!closeNotified.compareAndSet(expect = false, update = true)) return
        runtime.withRuntime {
            nodeModules.distinct().filterIsInstance<RuntimeClosedListener>().forEach {
                try {
                    it.onRuntimeClosed(red)
                } catch (_: Exception) {
                    // a module's cleanup must not keep the runtime from closing
                }
            }
        }
    }

    /**
     * Deploys [flows] (Node-RED flow JSON: an array of node objects) and returns the new revision. Nodes may carry a
     * `credentials` object. [credentials] (`{nodeId: {...}}`), if given, replaces the stored credentials **of the
     * nodes it names**, as Node-RED's `flows.setFlows` does; credentials of other nodes still in [flows] are kept,
     * those of nodes no longer in [flows] are removed. Running flows are restarted according to [type]; otherwise
     * the flows start with [start] (or right away if a [start] failed with [MissingTypesException] before). With a
     * storage, flows (and changed credentials) are saved before they are deployed.
     * @throws MissingTypesException if the flows use unregistered node types; nothing is deployed or saved, a
     *   [RuntimeEvent.MissingTypes] event is emitted.
     * @throws IllegalArgumentException if [flows] is not an array of objects.
     * @throws kotlinx.io.IOException if the storage cannot save the flows (the new flows are not deployed).
     * @throws io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreException if the flows are started
     * because of an   earlier failed [start] and a context store cannot be opened (the flows are saved and deployed,
     * not running).
     * @throws IllegalStateException if closed.
     */
    public suspend fun setFlows(
        flows: KgArray,
        credentials: KgObject? = null,
        type: DeployType = DeployType.FULL,
    ): String {
        require(flows.items.all { it is KgObject }) { "flows must be an array of node objects" }
        return op { deploy(flows.deepClone() as KgArray, credentials?.deepClone() as KgObject?, type) }
    }

    /**
     * [setFlows] with flow JSON text.
     * @throws IllegalArgumentException if [flowsJson] is not valid JSON or not an array of objects.
     */
    public suspend fun setFlows(
        flowsJson: String,
        credentials: KgObject? = null,
        type: DeployType = DeployType.FULL,
    ): String {
        val parsed = try {
            KgJson.parse(flowsJson)
        } catch (e: Exception) {
            throw IllegalArgumentException("invalid flow JSON: ${e.message}", e)
        }
        require(parsed is KgArray) { "flows must be a JSON array" }
        return setFlows(parsed, credentials, type)
    }

    /** The deployed flows (without credentials) and their revision. @throws IllegalStateException if closed. */
    public suspend fun getFlows(): DeployedFlows = op { DeployedFlows(runtime.flows, revision) }

    /**
     * Reloads flows and credentials from the storage and deploys them (restarting running flows, or starting them if
     * a [start] failed with [MissingTypesException] before); returns the revision.
     * @throws IllegalStateException without storage or if closed.
     * @throws MissingTypesException if the stored flows use unregistered node types (the deployed flows stay).
     */
    public suspend fun reload(): String = op {
        checkNotNull(storage) { "reload() needs a FlowStorage (KnotengruenConfig.storage)" }
        // Node-RED's API reload (`flows.load(true)`) starts the flows again unless the flow state keeps them stopped
        load(forceStart = stateFlow.value == State.STARTED)
        if (startRequested) runFlows()
        revision
    }

    /**
     * Removes all node, flow **and global** context in every configured context store (memory, and the
     * `localfilesystem` files below `<userDir>/context`, including pending writes) and resets the global context to
     * [KnotengruenConfig.functionGlobalContext]. For hosts that replace the flows completely; a normal deploy keeps the
     * global context and only removes contexts of nodes and flows that are no longer deployed (Node-RED's `clean`).
     * Allowed only while flows are not running (before the first [start] or after [stop]).
     * @throws IllegalStateException if flows are running or if closed.
     * @throws io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreException if the context stores
     * cannot be opened.
     */
    public suspend fun clearContext(): Unit = op {
        check(stateFlow.value != State.STARTED) { "clearContext() needs stopped flows: call stop() first" }
        try {
            runtime.clearContext()
        } finally {
            // flows are not running (before the first start or after stop()): keep the stores closed, so start()
            // loads them again and reads files written after this call
            runtime.closeContextStores()
        }
    }

    /** Access to runtime internals for advanced hosts (admin API wiring, custom integrations). */
    public val advanced: Advanced = Advanced()

    /** Runtime internals. Everything here must be used on the runtime dispatcher, see [withRuntime]. */
    public inner class Advanced internal constructor() {
        /** The flow engine. */
        public val runtime: KnotengruenRuntime get() = this@Knotengruen.runtime

        /** The node-facing `RED` object. */
        public val red: Red get() = this@Knotengruen.runtime.red

        /** The configured flow storage, if any. */
        public val storage: FlowStorage? get() = this@Knotengruen.storage

        /** Runs [block] on the runtime dispatcher. @throws IllegalStateException if closed. */
        public suspend fun <T> withRuntime(block: suspend KnotengruenRuntime.() -> T): T {
            checkOpen()
            return this@Knotengruen.runtime.withRuntime(block)
        }

        /**
         * Like [withRuntime], but first waits until a lifecycle or deploy call in progress ([start], [stop],
         * [setFlows], [reload], [clearContext], [close]) has finished, and keeps such calls out while [block] runs,
         * so [block] never sees half-stopped flows. Used by the host channels' `send`. Do not call it from code a
         * deploy waits for (a node's `onClose`: deadlock until `nodeCloseTimeout`) and do not nest it (the lock is
         * not reentrant: deadlock). @throws IllegalStateException if closed.
         */
        public suspend fun <T> withRuntimeSerialized(block: suspend KnotengruenRuntime.() -> T): T =
            op { this@Knotengruen.runtime.block() }

        /**
         * [Knotengruen.setFlows] with Node-RED's own handling of unknown node types (store and wait, as the editor
         * expects; DECISIONS D21): flows using unregistered types are saved and deployed anyway, but nothing is
         * started — the runtime emits the retained `runtime-state` `missing-types` notification instead. Returns the
         * new revision. A later [Knotengruen.start]/[Knotengruen.reload] of such stored flows still fails with
         * [MissingTypesException].
         * @throws IllegalArgumentException if [flows] is not an array of objects.
         * @throws IllegalStateException if closed.
         */
        public suspend fun setFlowsAllowingMissingTypes(
            flows: KgArray,
            credentials: KgObject? = null,
            type: DeployType = DeployType.FULL,
        ): String {
            require(flows.items.all { it is KgObject }) { "flows must be an array of node objects" }
            return op {
                deploy(
                    flows.deepClone() as KgArray,
                    credentials?.deepClone() as KgObject?,
                    type,
                    checkMissingTypes = false
                )
            }
        }
    }

    // ---- internals -------------------------------------------------------------------------------------------

    private suspend fun <T> op(block: suspend () -> T): T = lock.withLock {
        checkOpen()
        try {
            runtime.withRuntime { block() }
        } finally {
            // a close() cancelled while this call held the lock left the notification to us
            if (closed.value) withContext(NonCancellable) { notifyClosed() }
        }
    }

    private fun checkOpen() = check(stateFlow.value != State.CLOSED) { "Knotengruen has been closed" }

    private suspend fun initStorage(storage: FlowStorage) {
        if (storageReady) return
        storage.init(runtime.settings) { level, message -> runtime.log.log(level, message) }
        storageReady = true
    }

    /** Node-RED `flows.load()`: stored flows + credentials, deployed as a full deploy without saving. */
    private suspend fun load(forceStart: Boolean = false) {
        val storage = storage ?: return
        initStorage(storage)
        val flows = storage.getFlows()
        val credentials = storage.getCredentials()
        checkTypes(flows)
        runtime.credentials.clear()
        credentials.entries().forEach { (id, creds) -> if (creds is KgObject) runtime.credentials.add(id, creds) }
        runtime.credentials.export() // loaded credentials are not dirty
        runtime.events.emit("runtime-event", runtimeEvent("runtime-state", null))
        revision = revisionOf(flows)
        runtime.setFlows(flows, null, DeployType.FULL, revision, isLoad = true, forceStart = forceStart)
        flowsLoaded = true
    }

    /** Node-RED `flows.setFlows` (types full/nodes/flows). */
    private suspend fun deploy(
        flows: KgArray,
        credentials: KgObject?,
        type: DeployType,
        checkMissingTypes: Boolean = true,
    ): String {
        if (checkMissingTypes) checkTypes(flows)
        val store = runtime.credentials
        store.clean(flows) // moves node `credentials` into the store
        credentials?.entries()?.forEach { (id, creds) -> if (creds is KgObject) store.add(id, creds) }
        val credentialsDirty = credentials != null || store.dirty
        val rev = revisionOf(flows)
        storage?.let { storage ->
            initStorage(storage)
            val exported = store.export()
            if (credentialsDirty) storage.saveCredentials(exported)
            storage.saveFlows(flows)
        }
        revision = rev
        flowsLoaded = true
        runtime.setFlows(flows, null, type, rev)
        if (startRequested) runFlows()
        return rev
    }

    private fun checkTypes(flows: KgArray) {
        val missing = FlowConfigParser.parse(flows.deepClone() as KgArray) { it in runtime.registry }.missingTypes
        if (missing.isEmpty()) return
        val payload = KgObject().also {
            it["type"] = KgString("warning")
            it["error"] = KgString("missing-types")
            it["text"] = KgString("notification.warnings.missing-types")
            it["types"] = KgArray(missing.mapTo(mutableListOf()) { t -> KgString(t) })
        }
        runtime.events.emit("runtime-event", runtimeEvent("runtime-state", payload))
        throw MissingTypesException(missing)
    }

    private fun runtimeEvent(id: String, payload: KgObject?) = KgObject().also {
        it["id"] = KgString(id)
        if (payload != null) it["payload"] = payload
        it["retain"] = KgBool(true)
    }

    private fun onRuntimeEvent(event: KgObject) {
        if (event["id"] == KgString("runtime-state")) syncFlowState()
        val payload = event["payload"] as? KgObject ?: return
        when ((event["id"] as? KgString)?.value) {
            "runtime-deploy" -> (payload["revision"] as? KgString)?.let {
                eventFlow.tryEmit(RuntimeEvent.Deployed(it.value))
            }

            "runtime-state" -> if (payload["error"] == KgString("missing-types")) {
                val types = (payload["types"] as? KgArray)?.items?.map { it.toJsString() } ?: emptyList()
                eventFlow.tryEmit(RuntimeEvent.MissingTypes(types))
            }
        }
    }

    private fun onStatus(event: KgObject) {
        val id = (event["id"] as? KgString)?.value ?: return
        val status = event["status"] as? KgObject
        fun prop(key: String) = status?.get(key)?.takeIf { it != KgUndefined }?.toJsString()
        statusFlow.tryEmit(NodeStatusUpdate(id, NodeStatus(prop("fill"), prop("shape"), prop("text"))))
    }

    private fun onLog(entry: LogEntry, loggers: List<Pair<LogLevel, (LogEvent) -> Unit>>) {
        val event = LogEvent(
            level = entry.level,
            message = messageText(entry.msg),
            nodeId = entry.id,
            nodeType = entry.type,
            nodeName = entry.name,
            flowId = entry.z,
            cause = entry.msg as? Throwable,
            timestamp = logTimestamp()
        )
        loggers.forEachIndexed { i, (level, handler) ->
            if (entry.level.level <= level.level) {
                try {
                    handler(event)
                } catch (e: Exception) {
                    loggerFailed(i, e)
                }
            }
        }
        logFlow.tryEmit(event)
        if (entry.level == LogLevel.ERROR && entry.id != null) {
            errorFlow.tryEmit(
                UncaughtError(entry.id!!, entry.type, entry.name, entry.z, event.message, entry.sourceMsg, event.cause)
            )
        }
    }

    /** A host logger threw: isolate it (EMB-4) and report it once per logger on [logs], not to the loggers. */
    private fun loggerFailed(index: Int, e: Exception) {
        if (!failedLoggers.add(index)) return
        logFlow.tryEmit(
            LogEvent(
                level = LogLevel.WARN,
                message = "KnotengruenConfig.logger #${index + 1} failed and is ignored for this record: " +
                    errorMessageOf(e),
                cause = e,
                timestamp = logTimestamp()
            )
        )
    }

    /** The runtime clock for log records; a failing host clock must not break logging (falls back to the system). */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // any failure of the host's clock; logging goes on
    private fun logTimestamp(): Long = try {
        runtime.clock.nowMillis()
    } catch (e: Exception) {
        KnotengruenClock.System.nowMillis()
    }

    private fun messageText(msg: Any): String = when (msg) {
        is KgObject, is KgArray -> KgJson.stringifyOrNull(msg as KgValue) ?: (msg as KgValue).toJsString()
        else -> errorMessageOf(msg)
    }

    public companion object {
        /** Items each observability flow buffers per collector before dropping the oldest. */
        public const val OBSERVER_BUFFER: Int = 1024

        private fun <T> hotFlow(): MutableSharedFlow<T> =
            MutableSharedFlow(extraBufferCapacity = OBSERVER_BUFFER, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        /** Node-RED's flow revision: SHA-256 hex of `JSON.stringify(flows)`. */
        internal fun revisionOf(flows: KgArray): String =
            SHA256().digest(KgJson.stringify(flows).encodeToByteArray()).joinToString("") {
                (it.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_BYTE_WIDTH, '0')
            }
    }
}

private const val BYTE_MASK = 0xff
private const val FLOW_STATE_START = "start"
private const val FLOW_STATE_STOP = "stop"
private const val HEX_RADIX = 16
private const val HEX_BYTE_WIDTH = 2
