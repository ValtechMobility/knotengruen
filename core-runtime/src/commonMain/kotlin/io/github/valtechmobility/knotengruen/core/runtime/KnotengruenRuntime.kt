// detekt: port of Node-RED runtime/lib/flows/index.js (start/stop/deploy);
// control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.ConfigChange
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.LinkTargets
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.core.model.RedUtil
import io.github.valtechmobility.knotengruen.core.model.Settings
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextInspector
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextManager
import io.github.valtechmobility.knotengruen.core.runtime.flow.DeployDiff
import io.github.valtechmobility.knotengruen.core.runtime.flow.Flow
import io.github.valtechmobility.knotengruen.core.runtime.flow.FlowConfigParser
import io.github.valtechmobility.knotengruen.core.runtime.flow.FlowParent
import io.github.valtechmobility.knotengruen.core.runtime.flow.NodeInstance
import io.github.valtechmobility.knotengruen.core.runtime.flow.ParsedFlowConfig
import io.github.valtechmobility.knotengruen.core.runtime.typed.TypedInputEvaluator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Node-RED deploy types: `FULL` restarts everything; `NODES` restarts only changed/removed nodes; `FLOWS` also
 * restarts nodes wired to them and rewired nodes. Flows whose `env` changed and added/removed tabs always restart
 * completely; a changed `global-config` node forces a full deploy.
 */
public enum class DeployType(internal val key: String) { FULL("full"), NODES("nodes"), FLOWS("flows") }

/**
 * Thrown by [KnotengruenRuntime.startFlows] callers that require all node types to be registered (e.g. the testkit).
 */
public class MissingTypesException(public val types: List<String>) :
    Exception("missing node types: ${types.joinToString(", ")}")

/**
 * The flow engine (port of `runtime/lib/flows/index.js` + `Flow.js` + `Node.js`).
 *
 * Concurrency (DECISIONS D8): every node callback runs on the dispatcher of [scope], which must be
 * single-threaded (e.g. `Dispatchers.Default.limitedParallelism(1)` or a test dispatcher). All methods of this class,
 * of [red] and of the [NodeEnv]s it creates must be called from that dispatcher (`withContext(dispatcher) { … }`
 * from other threads, e.g. admin API handlers).
 *
 * Message delivery along wires is asynchronous and FIFO (each delivery is a new coroutine, like `setImmediate`);
 * `receive()` and catch/status/complete routing run the target's input handler immediately until it suspends,
 * like Node-RED's synchronous `emit("input")`.
 *
 * Settings used: `nodeCloseTimeout` (ms; falsy → 15000, other values < 1 → 1, like Node-RED), `runtimeSyncDelivery`
 * (truthy), `envVarExcludes`, and the context
 * settings of [ContextManager] (`contextStorage`, `functionGlobalContext`, `exportGlobalContextKeys`).
 */
public class KnotengruenRuntime @InternalKnotengruenApi constructor(
    @property:InternalKnotengruenApi
    public val registry: NodeRegistry,
    settings: KgObject = KgObject(),
    scope: CoroutineScope,
    private val envSource: EnvSource = EnvSource.Empty,
    /**
     * Translator for `RED._`; keys without namespace use `node-red`. No default (D48): the catalogs are not part of
     * core-runtime — pass e.g. `I18n(CoreRuntimeMessages.catalogs)` (core-runtime-messages) or [I18n.keys].
     */
    @property:InternalKnotengruenApi
    public val translator: Translator,
    contextProvider: ContextProvider? = null,
    evaluator: PropertyEvaluator? = null,
    /** Receives a copy of every node API call (used by the testkit). */
    @property:InternalKnotengruenApi
    public val observer: NodeObserver? = null,
    private val idGenerator: () -> String = KgUtil::generateId,
    /**
     * The runtime's wall clock (JS `Date.now()`): typed input `date` and every node reading the time ([Red.clock]).
     */
    public val clock: KnotengruenClock = KnotengruenClock.System,
    /** Local time zone of the typed input `date` (moment formats). */
    timeZone: KnotengruenTimeZone = KnotengruenTimeZone.systemDefault(),
) {
    /** The runtime settings (Node-RED `settings.js` values). */
    public val settings: RuntimeSettings = RuntimeSettings(settings)

    /** Runtime log; hosts read it through `Knotengruen.logger`/`Knotengruen.logs`. */
    @InternalKnotengruenApi
    public val log: RuntimeLog = RuntimeLog()

    /** Runtime event bus (also reachable for nodes as [Red.events]). */
    @InternalKnotengruenApi
    public val events: EventBus = EventBus()

    /** Editor comms (debug sidebar, status); hosts read debug output through `Knotengruen.debugMessages`. */
    @InternalKnotengruenApi
    public val comms: RuntimeComms = RuntimeComms(events)

    /** Node credentials; changing them directly bypasses `Knotengruen`'s flow storage. */
    @InternalKnotengruenApi
    public val credentials: CredentialStore = CredentialStore(registry, log, translator)

    /** `link call` targets. */
    @InternalKnotengruenApi
    public val linkTargets: LinkTargetRegistry =
        LinkTargetRegistry({ getNode(it) }) { flowId -> activeFlows.values.any { it.hasSubflowInstance(flowId) } }

    /** Node/flow/global context stores (Node-RED `context/index.js`). */
    @InternalKnotengruenApi
    public val contextProvider: ContextProvider = contextProvider ?: ContextManager(
        this.settings,
        log,
        translator,
        // store timers always run on the runtime's dispatcher, even if a host calls start() elsewhere
        CoroutineScope(scope.coroutineContext.minusKey(Job) + SupervisorJob(scope.coroutineContext[Job]))
    )

    /**
     * Admin access to the context stores (editor Context Data sidebar); null for a custom
     * [ContextProvider] that does not implement [ContextInspector].
     */
    @InternalKnotengruenApi
    public val contextInspector: ContextInspector? get() = contextProvider as? ContextInspector

    /** Typed-input evaluation (Node-RED `evaluateNodeProperty`), also used for flow/group env properties. */
    @InternalKnotengruenApi
    public val typedInput: TypedInputEvaluator = TypedInputEvaluator(clock, timeZone, envSource)

    /** `RED.util.evaluateNodeProperty`. */
    @InternalKnotengruenApi
    public val evaluator: PropertyEvaluator = evaluator ?: RuntimePropertyEvaluator(typedInput, envSource) { envOf(it) }

    internal val job: Job = SupervisorJob(scope.coroutineContext[Job])
    internal val dispatcherContext: CoroutineContext = scope.coroutineContext.minusKey(Job)
    internal val nodeCloseTimeout: Long = closeTimeoutMs(settings["nodeCloseTimeout"])

    // Node-RED: asyncMessageDelivery = !settings.runtimeSyncDelivery (JS truthiness)
    internal val syncDelivery: Boolean = settings["runtimeSyncDelivery"].isTruthy()
    private val envVarExcludes: Set<String> = (settings["envVarExcludes"] as? KgArray)
        ?.items?.mapNotNull { (it as? KgString)?.value }?.toSet() ?: emptySet()

    private var activeConfig: KgArray = KgArray()
    private var activeFlowConfig: ParsedFlowConfig? = null
    private val activeFlows = LinkedHashMap<String, Flow>()

    /** True while flows are running. */
    public var started: Boolean = false
        private set

    /**
     * Node-RED's flow run state (`flows.state()`, `GET /flows/state`): `"start"` after the flows were started (also
     * while they wait for missing node types), `"stop"` before the first start, after a stop and while the
     * [runtimeFlowState] keeps them stopped.
     */
    public var flowState: String = FLOW_STATE_STOP
        private set

    /**
     * Node-RED's persisted runtime setting `runtimeFlowState` (`"start"`/`"stop"`, set by the editor's "Stop/Start
     * flows"): while it is `"stop"`, [startFlows] and deploys of a forced load do not start the nodes. The host keeps
     * and persists it (`Knotengruen.stopFlows()`); like Node-RED's `settings.get`, a `runtimeFlowState` entry of the
     * runtime [settings] takes precedence.
     */
    @InternalKnotengruenApi
    public var runtimeFlowState: String? = null

    /** The effective `settings.get('runtimeFlowState') || 'start'`. */
    private val effectiveRuntimeFlowState: String
        get() {
            val local = settings[RUNTIME_FLOW_STATE]
            val value = if (settings.has(RUNTIME_FLOW_STATE)) local else runtimeFlowState?.let { KgString(it) }
            return if (value?.isTruthy() == true) (value as? KgString)?.value ?: "" else FLOW_STATE_START
        }

    /** Whether [runtimeFlowState] can be changed: not if the runtime settings fix it (Node-RED: read-only). */
    @InternalKnotengruenApi
    public val runtimeFlowStateWritable: Boolean get() = !settings.has(RUNTIME_FLOW_STATE)

    /** The node-facing `RED` object. */
    public val red: Red = object : Red {
        override val settings: Settings get() = this@KnotengruenRuntime.settings
        override val events get() = this@KnotengruenRuntime.events
        override val comms get() = this@KnotengruenRuntime.comms
        override val linkTargets: LinkTargets get() = this@KnotengruenRuntime.linkTargets
        override val clock: KnotengruenClock get() = this@KnotengruenRuntime.clock
        override val util: RedUtil = object : RedUtil {
            override fun generateId(): String = this@KnotengruenRuntime.generateId()
            override suspend fun evaluateNodeProperty(value: KgValue, type: String, node: KgNode, msg: KgObject?) =
                this@KnotengruenRuntime.evaluator.evaluate(value, type, node, msg)
        }
        override fun getNode(id: String): KgNode? = this@KnotengruenRuntime.getNode(id)
        override fun t(key: String, params: Map<String, Any?>): String = translator.translate(key, params)
    }

    private val root = object : FlowParent {
        override val id: String? = null

        // flowAPI.getNode is flows.get: lets wires (e.g. link out → link in) reach nodes on other tabs
        override fun getNode(id: String): NodeInstance? = getInstance(id)
        override fun isBrokenSubflowInstance(id: String): Boolean {
            for (flow in activeFlows.values.reversed()) {
                if (flow.getNode(id, cancelBubble = true) != null) return false
                if (flow.isBrokenSubflowInstance(id, cancelBubble = true)) return true
            }
            return false
        }
        override fun handleError(node: NodeInstance, logMessage: Any, msg: KgObject?, reportingNode: NodeInstance?) =
            false
        override fun handleStatus(
            node: NodeInstance,
            status: KgObject,
            reportingNode: NodeInstance?,
            muteStatus: Boolean,
        ) = false
        override fun getSetting(key: String): KgValue =
            if (key in envVarExcludes) KgUndefined else envSource[key]?.let { KgString(it) } ?: KgUndefined
        override fun error(message: String) = log.log(LogLevel.ERROR, message)
        override fun log(entry: LogEntry) = this@KnotengruenRuntime.log.log(entry)
    }

    internal fun generateId(): String = idGenerator()

    internal fun runtimeMessage(key: String, vararg params: Pair<String, Any?>): String =
        translator.translate("${I18n.RUNTIME_NAMESPACE}:$key", params.toMap())

    /** The deployed flow configuration (without credentials). */
    public val flows: KgArray get() = activeConfig.deepClone() as KgArray

    /** Node types used by the deployed flows that are not registered. */
    public val missingTypes: List<String> get() = activeFlowConfig?.missingTypes ?: emptyList()

    /** Any active node by id (Node-RED `flows.get`). */
    public fun getNode(id: String): KgNode? = getInstance(id)?.node

    /**
     * The context id ([ContextInspector.inspect]) Node-RED's admin context API shows for the active node [id]
     * (`runtime/lib/api/context.js`): a subflow instance node shows its subflow's flow context (the instance id),
     * other nodes their own context (`<_alias||id>:<z>`, `<_alias||id>` without `z`); null if no active node has
     * this id.
     */
    @InternalKnotengruenApi
    public fun nodeContextId(id: String): String? {
        val instance = getInstance(id) ?: return null
        if (instance.type.startsWith("subflow:")) return instance.id
        val key = instance.alias ?: instance.id
        return instance.z?.let { "$key:$it" } ?: key
    }

    /** The [NodeEnv] of an active node. */
    @InternalKnotengruenApi
    public fun envOf(node: KgNode): NodeEnv? = getInstance(node.id)?.takeIf { it.node === node }

    private fun getInstance(id: String): NodeInstance? {
        // Node-RED maps ids to the last started flow containing them (activeNodesToFlow), which matters for config
        // nodes whose `z` is an unknown tab: they are created in the global flow and in the stub tab
        for (flow in activeFlows.values.reversed()) flow.getNode(id, cancelBubble = true)?.let { return it }
        return null
    }

    /** Calls [block] for every node config of the deployed flows (Node-RED `eachNode`). */
    public fun eachNode(block: (KgObject) -> Unit) {
        activeFlowConfig?.allNodes?.values?.forEach(block)
    }

    /**
     * Deploys [config] (Node-RED `setFlows`). Credentials are taken from [credentials] if given, plus any
     * `credentials` properties of the nodes. If flows are running, the nodes affected by the deploy [type] are
     * stopped (nodes that are gone or disabled get `removed = true`) and started again with the new configuration.
     *
     * With a [revision] (Node-RED's flow `rev`), a retained `runtime-deploy` event `{revision}` is emitted after every
     * deploy, also when flows are not running, as Node-RED does; without one, only deploys of running flows emit it
     * (with an empty payload).
     */
    @InternalKnotengruenApi
    public suspend fun setFlows(
        config: KgArray,
        credentials: KgObject? = null,
        type: DeployType = DeployType.FULL,
        revision: String? = null,
        /** Node-RED's `type === "load"`: flows loaded from storage; "Updated flows" is not logged. */
        isLoad: Boolean = false,
        /**
         * Node-RED's `forceStart` (an Admin API reload): (re)start the flows even if they are not running; the
         * [runtimeFlowState] still applies.
         */
        forceStart: Boolean = false,
    ) {
        val newConfig = config.deepClone() as KgArray
        val parsed = FlowConfigParser.parse(newConfig) { it in registry }
        val diff = FlowConfigParser.diffConfigs(activeFlowConfig, parsed)
        recordConfigChanges(activeFlowConfig, parsed, diff)
        // credentials must not cause false-positive diffs on the next deploy
        parsed.allNodes.values.forEach { it.remove("credentials") }
        this.credentials.clean(newConfig)
        credentials?.entries()?.forEach { (id, creds) -> if (creds is KgObject) this.credentials.add(id, creds) }
        activeConfig = newConfig
        activeFlowConfig = parsed
        if (forceStart || started) {
            stopFlows(type, diff, isDeploy = true)
            contextProvider.clean(contextIds(parsed))
            if (!isLoad) log.log(LogLevel.INFO, runtimeMessage("nodes.flows.updated-flows"))
            startFlows(type, diff, isDeploy = true)
            events.emit("runtime-event", runtimeEvent("runtime-deploy", deployPayload(revision), retain = true))
        } else {
            if (!isLoad) log.log(LogLevel.INFO, runtimeMessage("nodes.flows.updated-flows"))
            if (revision != null) {
                events.emit("runtime-event", runtimeEvent("runtime-deploy", deployPayload(revision), retain = true))
            }
        }
    }

    /** [ConfigChange] per node id for the next creation of the node (R-CORE-24); absent = UNCHANGED. */
    private val pendingConfigChanges = mutableMapOf<String, ConfigChange>()

    /**
     * Records which nodes the deploy [diff] counts as changed: `changed`, nodes of `flowChanged` tabs, all nodes on
     * `globalConfigChanged`, and `added` nodes (a re-enabled tab) — if [old] had the node. Nodes [old] did not have
     * are UNKNOWN (also when the diff marks them changed, e.g. instances of a subflow whose template got new nodes):
     * new nodes have no state, and nodes of the first flows may have state from an earlier process.
     */
    private fun recordConfigChanges(old: ParsedFlowConfig?, parsed: ParsedFlowConfig, diff: DeployDiff) {
        val oldNodes = old?.allNodes ?: emptyMap()
        diff.removed.forEach { pendingConfigChanges.remove(it) }
        val changed = (diff.changed + diff.added).toMutableSet()
        if (diff.globalConfigChanged) changed += parsed.allNodes.keys
        val changedTabs = diff.flowChanged.toSet()
        parsed.allNodes.forEach { (id, node) -> if ((node["z"] as? KgString)?.value in changedTabs) changed += id }
        // only ids a flow creates nodes for: no tabs, subflow definitions, groups or subflow template nodes
        val templates = parsed.subflows.keys
        parsed.allNodes.forEach { (id, node) ->
            val type = (node["type"] as? KgString)?.value
            if (type == "tab" || type == "subflow" || type == "group") return@forEach
            if ((node["z"] as? KgString)?.value in templates) return@forEach
            when {
                id !in oldNodes -> pendingConfigChanges.getOrPut(id) { ConfigChange.UNKNOWN }
                id in changed -> pendingConfigChanges[id] = ConfigChange.CHANGED
            }
        }
    }

    /** The [ConfigChange] of node [id] for the instance being created now; later instances get UNCHANGED. */
    internal fun takeConfigChange(id: String): ConfigChange = pendingConfigChanges.remove(id) ?: ConfigChange.UNCHANGED

    private fun deployPayload(revision: String?) = KgObject().also { p ->
        revision?.let { p["revision"] = KgString(it) }
    }

    /** Ids whose contexts survive a deploy: all nodes plus the contents of every subflow instance (`instance-node`). */
    private fun contextIds(parsed: ParsedFlowConfig): Set<String> {
        val known = parsed.allNodes.keys.toMutableSet()
        parsed.subflows.values.forEach { subflow ->
            (subflow.raw["instances"] as? KgArray)?.items?.forEach { instance ->
                val instanceId = ((instance as KgObject)["id"] as? KgString)?.value ?: return@forEach
                (subflow.nodes.keys + subflow.configs.keys).forEach { known += "$instanceId-$it" }
            }
        }
        return known
    }

    /** Deploys [config] and starts it. */
    @InternalKnotengruenApi
    public suspend fun start(config: KgArray, credentials: KgObject? = null) {
        setFlows(config, credentials)
        if (!started) startFlows()
    }

    /** Stops all flows. */
    @InternalKnotengruenApi
    public suspend fun stop(): Unit = stopFlows(DeployType.FULL, null)

    /**
     * Closes the context stores (Node-RED's runtime `stop()`: `closeContextsPlugin` after stopping the flows;
     * `localfilesystem` flushes). The next flow start opens them again, as Node-RED's `start()` does.
     */
    @InternalKnotengruenApi
    public suspend fun closeContextStores() {
        contextProvider.close()
    }

    /** Stops all flows and closes the context stores (runtime shutdown). */
    @InternalKnotengruenApi
    public suspend fun close() {
        stopFlows(DeployType.FULL, null)
        contextProvider.close()
    }

    /**
     * Removes all node, flow and global context in every configured store (memory and `localfilesystem` files) and
     * resets the global context to `functionGlobalContext`. Opens the stores first if flows never started.
     * @throws IllegalStateException while flows are running.
     */
    @InternalKnotengruenApi
    public suspend fun clearContext() {
        check(!started) { "clearContext() needs stopped flows" }
        contextProvider.load()
        contextProvider.clear()
    }

    /**
     * Runs [block] on the runtime dispatcher (DECISIONS D8). Hosts (e.g. admin API handlers on other threads) must
     * use this for every call into the runtime, its [red] object or node contexts.
     */
    public suspend fun <T> withRuntime(block: suspend KnotengruenRuntime.() -> T): T =
        withContext(dispatcherContext) { block() }

    /**
     * Starts the deployed flows. With missing types nothing is started (a `runtime-state` event with
     * `error: "missing-types"` is emitted, like Node-RED).
     */
    @InternalKnotengruenApi
    public suspend fun startFlows(): Unit = startFlows(DeployType.FULL, null)

    /** The active tab/global flow [id] (tests). */
    internal fun activeFlow(id: String): Flow? = activeFlows[id]

    /** [isDeploy]: part of a deploy; the `runtime-state` events then carry `deploy: true` like Node-RED's. */
    private suspend fun startFlows(deployType: DeployType, diff: DeployDiff?, isDeploy: Boolean = false) {
        val type = if (diff?.globalConfigChanged == true) DeployType.FULL else deployType
        val parsed = activeFlowConfig ?: FlowConfigParser.parse(KgArray()) { true }.also { activeFlowConfig = it }
        contextProvider.load()
        started = true
        flowState = FLOW_STATE_START
        if (parsed.missingTypes.isNotEmpty()) {
            log.log(LogLevel.INFO, runtimeMessage("nodes.flows.missing-types"))
            parsed.missingTypes.forEach { log.log(LogLevel.INFO, " - $it") }
            val payload = KgObject().also {
                it["state"] = KgString("stop")
                it["error"] = KgString("missing-types")
                it["type"] =
                    KgString("warning")
                it["text"] = KgString("notification.warnings.missing-types")
                it["types"] = KgArray(parsed.missingTypes.mapTo(mutableListOf()) { t -> KgString(t) })
            }
            events.emit("runtime-event", runtimeEvent("runtime-state", payload, retain = true))
            return
        }
        if (effectiveRuntimeFlowState == FLOW_STATE_STOP) {
            log.log(LogLevel.INFO, runtimeMessage("nodes.flows.stopped-flows"))
            // state first (Node-RED sets it after the event): listeners see the state the event reports
            flowState = FLOW_STATE_STOP
            started = false
            events.emit(
                "runtime-event",
                runtimeEvent("runtime-state", stateFlowPayload(FLOW_STATE_STOP, isDeploy), true)
            )
            return
        }
        log.log(
            LogLevel.INFO,
            runtimeMessage(
                if (type ==
                    DeployType.FULL
                ) {
                    "nodes.flows.starting-flows"
                } else {
                    "nodes.flows.starting-modified-${type.key}"
                }
            )
        )
        events.emit("flows:starting", KgObject())
        if (type == DeployType.FULL) {
            if (!activeFlows.containsKey("global")) activeFlows["global"] = Flow(this, root, parsed, null)
            val globalFlow = activeFlows.getValue("global")
            parsed.flows.values.forEach { def ->
                if (!def.raw["disabled"].isTruthy() &&
                    !activeFlows.containsKey(def.id)
                ) {
                    activeFlows[def.id] = Flow(this, globalFlow, parsed, def)
                }
            }
        } else {
            activeFlows["global"]?.update(parsed, null)
                ?: run { activeFlows["global"] = Flow(this, root, parsed, null) }
            val globalFlow = activeFlows.getValue("global")
            parsed.flows.values.forEach { def ->
                if (!def.raw["disabled"].isTruthy()) {
                    activeFlows[def.id]?.update(parsed, def)
                        ?: run { activeFlows[def.id] = Flow(this, globalFlow, parsed, def) }
                }
            }
        }
        for (flow in activeFlows.values.toList()) {
            // Node-RED prints the stack and keeps starting the other flows (flows/index.js start)
            try {
                flow.start(diff)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                log.log(LogEntry(LogLevel.ERROR, e, id = flow.id))
            }
        }
        events.emit("flows:started", KgObject())
        events.emit("nodes-started", KgObject())
        events.emit("runtime-event", runtimeEvent("runtime-state", stateFlowPayload(FLOW_STATE_START, isDeploy), true))
        log.log(
            LogLevel.INFO,
            runtimeMessage(
                if (type ==
                    DeployType.FULL
                ) {
                    "nodes.flows.started-flows"
                } else {
                    "nodes.flows.started-modified-${type.key}"
                }
            )
        )
    }

    private suspend fun stopFlows(deployType: DeployType, diff: DeployDiff?, isDeploy: Boolean = false) {
        if (!started) return
        log.log(
            LogLevel.INFO,
            runtimeMessage(
                if (deployType ==
                    DeployType.FULL
                ) {
                    "nodes.flows.stopping-flows"
                } else {
                    "nodes.flows.stopping-modified-${deployType.key}"
                }
            )
        )
        val type = if (diff?.globalConfigChanged == true) DeployType.FULL else deployType
        started = false
        flowState = FLOW_STATE_STOP
        val stopList = when (type) {
            DeployType.NODES -> diff?.let { it.changed + it.removed }
            DeployType.FLOWS -> diff?.let { it.changed + it.removed + it.linked + it.rewired }
            DeployType.FULL -> null
        }
        val removed = diff?.removed?.toSet() ?: emptySet()
        events.emit("flows:stopping", KgObject())
        // the global flow is stopped last
        val order = activeFlows.keys.filter { it != "global" } + listOfNotNull(activeFlows.keys.find { it == "global" })
        coroutineScope {
            order.map { id ->
                val flow = activeFlows.getValue(id)
                val flowStateChanged =
                    diff != null && (id in diff.flowChanged || id in diff.added || id in diff.removed)
                if (type == DeployType.FULL || flowStateChanged ||
                    (diff != null && id in diff.removed)
                ) {
                    activeFlows.remove(id)
                }
                async { flow.stop(if (flowStateChanged) null else stopList, removed) }
            }.awaitAll()
        }
        log.log(
            LogLevel.INFO,
            runtimeMessage(
                if (deployType ==
                    DeployType.FULL
                ) {
                    "nodes.flows.stopped-flows"
                } else {
                    "nodes.flows.stopped-modified-${deployType.key}"
                }
            )
        )
        events.emit("flows:stopped", KgObject())
        events.emit("runtime-event", runtimeEvent("runtime-state", stateFlowPayload(FLOW_STATE_STOP, isDeploy), true))
        events.emit("nodes-stopped", KgObject())
    }

    /** `{state, deploy}` of Node-RED's `runtime-state` events (`deploy` only when true: JSON drops `undefined`). */
    private fun stateFlowPayload(state: String, isDeploy: Boolean) = KgObject().also {
        it["state"] = KgString(state)
        if (isDeploy) it["deploy"] = KgBool(true)
    }

    private fun runtimeEvent(id: String, payload: KgObject, retain: Boolean) = KgObject().also {
        it["id"] = KgString(id)
        it["payload"] = payload
        it["retain"] = KgBool(retain)
    }
}

private const val DEFAULT_NODE_CLOSE_TIMEOUT_MS = 15000L
private const val RUNTIME_FLOW_STATE = "runtimeFlowState"
private const val FLOW_STATE_START = "start"
private const val FLOW_STATE_STOP = "stop"
private const val NODE_TIMER_MAX_MS = 2147483647.0

/**
 * Node-RED `setTimeout(…, settings.nodeCloseTimeout || 15000)`: falsy → 15000 ms; Node's `setTimeout` turns delays
 * that are not numbers in [1, 2^31-1] into 1 ms, so the close handler always runs (RT-5).
 */
private fun closeTimeoutMs(value: KgValue): Long {
    if (!value.isTruthy()) return DEFAULT_NODE_CLOSE_TIMEOUT_MS
    val ms = value.toJsNumber()
    return if (ms >= 1 && ms <= NODE_TIMER_MAX_MS) ms.toLong() else 1L
}
