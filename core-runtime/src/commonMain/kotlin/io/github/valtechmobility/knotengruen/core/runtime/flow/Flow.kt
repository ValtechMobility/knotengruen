// detekt: port of Node-RED runtime/lib/flows/Flow.js; control flow mirrors the upstream code
@file:Suppress(
    "CyclomaticComplexMethod",
    "LongMethod",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth"
)

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeConfig
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsErrorStack
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime
import io.github.valtechmobility.knotengruen.core.runtime.LogEntry
import io.github.valtechmobility.knotengruen.core.runtime.env.evaluateEnvProperties
import io.github.valtechmobility.knotengruen.core.runtime.errorCauseOf
import io.github.valtechmobility.knotengruen.core.runtime.errorCodeOf
import io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * The parent of a flow: the global flow for tabs, the containing flow for subflows, the runtime root for the global
 * flow.
 */
internal interface FlowParent : SettingScope {
    val id: String?
    fun getNode(id: String): NodeInstance?

    /** True if [id] resolves (like [getNode]) to a subflow instance that failed to start (see [Flow.send]). */
    fun isBrokenSubflowInstance(id: String): Boolean
    fun log(entry: LogEntry)

    /** Node-RED `handleError(node, logMessage, msg, reportingNode)`; true if a catch node received it. */
    fun handleError(node: NodeInstance, logMessage: Any, msg: KgObject?, reportingNode: NodeInstance? = null): Boolean

    /**
     * Node-RED `handleStatus(node, statusMessage, reportingNode, muteStatusEvent)`; true if a status node received it.
     */
    fun handleStatus(
        node: NodeInstance,
        status: KgObject,
        reportingNode: NodeInstance? = null,
        muteStatus: Boolean = false,
    ): Boolean
}

/** Catch/status/complete routing data, read from the node config (Node-RED reads `node.scope`/`node.uncaught`). */
private class RoutingNode(val instance: NodeInstance, val scope: KgValue, val uncaught: Boolean) {
    val scopeIds: List<String>? = (scope as? KgArray)?.stringList()
    val groupScoped = scope == KgString("group")
}

/**
 * A tab or the global flow (port of `flows/Flow.js`): creates nodes and subflow instances, routes messages and
 * error/status/complete events. [Subflow] extends it for subflow instances.
 *
 * For modified deploys the runtime calls [stop] with a stop list, then [update] and [start] with the diff: only
 * nodes that are not active any more are created again and rewired nodes get their new wires.
 */
internal open class Flow(
    val runtime: KnotengruenRuntime,
    private val parent: FlowParent,
    global: ParsedFlowConfig,
    definition: FlowDefinition?,
    /** Node-RED `flow.path`: the flow id, or `parentPath/instanceId` for subflows. */
    val path: String = definition?.id ?: "global",
) : FlowParent {
    private val isGlobal = definition == null
    override val id: String = definition?.id ?: "global"

    var global: ParsedFlowConfig = global
        private set
    private var definition: FlowDefinition? = definition
    private var nodeDefs: Map<String, KgObject> = emptyMap()
    private var configDefs: Map<String, KgObject> = emptyMap()
    private var groupDefs: Map<String, KgObject> = emptyMap()

    val activeNodes = LinkedHashMap<String, NodeInstance>()
    val groups = LinkedHashMap<String, Group>()

    /** Subflow instances started by this flow, by instance node id (Node-RED `subflowInstanceNodes`). */
    val subflowInstances = LinkedHashMap<String, Subflow>()
    protected val env = EnvValues()
    private val catchNodes = mutableListOf<RoutingNode>()
    private val statusNodes = mutableListOf<RoutingNode>()
    private val completeNodeMap = mutableMapOf<String, MutableList<NodeInstance>>()

    /** The flow context (Node-RED creates it in the Flow constructor with the parent flow as `$parent`). */
    val context = runtime.contextProvider.flowContext(id, parent.id)

    /** Node-RED `TYPE` (used as the log type). */
    protected open val typeName: String = "flow"

    init {
        cacheDefinitions()
    }

    private fun cacheDefinitions() {
        nodeDefs = definition?.nodes ?: emptyMap()
        configDefs = definition?.configs ?: global.configs
        groupDefs = definition?.groups ?: emptyMap()
    }

    /** Node-RED `update(global, flow)`: replaces the definitions without touching running nodes. */
    fun update(global: ParsedFlowConfig, definition: FlowDefinition?) {
        this.global = global
        this.definition = definition
        cacheDefinitions()
    }

    /** Creates groups, config nodes, nodes and subflow instances that are not active yet; [diff] rewires nodes. */
    open suspend fun start(diff: DeployDiff? = null) {
        catchNodes.clear()
        statusNodes.clear()
        completeNodeMap.clear()
        if (isGlobal) {
            configDefs.values.filter { it.type == "global-config" && it.containsKey("env") }.forEach { n ->
                val creds = runtime.credentials.get(n.id)?.get("map") as? KgObject
                env.putAll(evaluateEnvProperties(this, n["env"], creds, runtime.typedInput))
            }
        }
        definition?.raw?.takeIf { it["env"].isTruthy() }?.let {
            env.putAll(evaluateEnvProperties(this, it["env"], runtime.credentials.get(id), runtime.typedInput))
        }

        groups.clear()
        val pendingGroups = ArrayDeque(groupDefs.keys)
        var deferredInARow = 0
        while (pendingGroups.isNotEmpty()) {
            val gid = pendingGroups.removeFirst()
            val def = groupDefs.getValue(gid)
            val parentGroup = def.str("g")
            if (parentGroup == null || groups.containsKey(parentGroup)) {
                groups[gid] = Group(groups[parentGroup] ?: this, def)
                deferredInARow = 0
            } else if (groupDefs.containsKey(parentGroup) && deferredInARow <= pendingGroups.size) {
                pendingGroups.addLast(gid)
                deferredInARow++
            } else {
                // Node-RED loops forever on a dangling parent group or a cycle of parent groups (RT-4): a full pass
                // placed nothing, so treat this group as top-level instead
                groups[gid] = Group(this, def)
                deferredInARow = 0
            }
        }
        groups.values.forEach { it.start(runtime.credentials.get(it.id), runtime.typedInput) }

        val pendingConfigs = ArrayDeque(configDefs.keys)
        val attempts = mutableMapOf<String, Int>()
        while (pendingConfigs.isNotEmpty()) {
            val cid = pendingConfigs.removeFirst()
            val def = configDefs.getValue(cid)
            if (activeNodes.containsKey(cid)) continue
            if (def["d"] == KgBool(true)) continue
            val missingDependency = def.keys().any { prop ->
                if (prop == "id" || prop == "wires" || prop == "_users") return@any false
                val ref = (def[prop] as? KgString)?.value ?: return@any false
                val refDef = configDefs[ref] ?: return@any false
                refDef["d"] != KgBool(true) && !activeNodes.containsKey(ref)
            }
            if (missingDependency) {
                pendingConfigs.addLast(cid)
                val n = (attempts[cid] ?: 0) + 1
                attempts[cid] = n
                if (n == MAX_CONFIG_ATTEMPTS) {
                    throw IllegalStateException("Circular config node dependency detected: $cid")
                }
            } else {
                createNode(def)?.let { activeNodes[cid] = it }
            }
        }

        diff?.rewired?.forEach { rid ->
            val instance = activeNodes[rid] ?: return@forEach
            val newWires = NodeConfig(nodeDefs[rid] ?: return@forEach).wires
            subflowInstances[rid]?.updateInstanceWires(newWires) ?: instance.updateWires(newWires)
        }

        for ((nid, def) in nodeDefs) {
            if (def["d"] == KgBool(true)) continue
            val subflowId = def.str("subflow")
            if (subflowId == null) {
                if (!activeNodes.containsKey(nid)) createNode(def)?.let { activeNodes[nid] = it }
            } else if (!subflowInstances.containsKey(nid)) {
                startSubflow(nid, subflowId, def)
            }
        }

        for (instance in activeNodes.values) {
            val cfg = instance.config
            when (instance.type) {
                "catch" -> catchNodes += RoutingNode(instance, cfg["scope"], cfg["uncaught"].isTruthy())

                "status" -> {
                    val scope = cfg["scope"].deepClone()
                    if (scope is KgArray) removeDirectlyWired(scope, instance)
                    statusNodes += RoutingNode(instance, scope, false)
                }

                "complete" -> {
                    val scope = cfg["scope"].deepClone().takeIf { it.isTruthy() } ?: KgArray()
                    if (scope is KgArray) {
                        removeDirectlyWired(scope, instance)
                        scope.stringList().forEach { completeNodeMap.getOrPut(it) { mutableListOf() } += instance }
                    }
                }
            }
        }
        // Scoped catch nodes first; among unscoped ones, uncaught last (stable sort like V8)
        val sorted = catchNodes.sortedWith { a, b ->
            val aScoped = a.scope.isTruthy()
            val bScoped = b.scope.isTruthy()
            when {
                aScoped && !bScoped -> -1
                !aScoped && bScoped -> 1
                aScoped && bScoped -> 0
                a.uncaught && !b.uncaught -> 1
                !a.uncaught && b.uncaught -> -1
                else -> 0
            }
        }
        catchNodes.clear()
        catchNodes += sorted
    }

    /**
     * Creates and starts the subflow instance [nid]; errors are logged and leave the instance inactive. Like Node-RED,
     * an instance whose `start` failed stays registered (never stopped, not restarted until its flow is recreated)
     * and messages sent to it log delivery errors.
     */
    private suspend fun startSubflow(nid: String, subflowId: String, def: KgObject) {
        if ((this as? Subflow)?.runsSubflow(subflowId) == true) {
            // Hardening (RT-13): Node-RED recurses until the stack overflows
            runtime.log.log(LogEntry(LogLevel.ERROR, "recursive subflow: $subflowId", id = nid, type = def.type))
            return
        }
        var created: Subflow? = null
        try {
            val subflowDef = global.subflows[subflowId] ?: throw IllegalStateException("unknown subflow: $subflowId")
            val change = (this as? Subflow)?.configChange ?: runtime.takeConfigChange(nid)
            val subflow =
                Subflow.create(runtime, this, global, subflowDef, def, "$path/${def.str("_alias") ?: nid}", change)
            created = subflow
            subflowInstances[nid] = subflow
            subflow.start(null)
            activeNodes[nid] = subflow.instanceNode
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (created != null) created.failedToStart = true else subflowInstances.remove(nid)
            runtime.log.log(LogEntry(LogLevel.ERROR, e, id = nid, type = def.type))
        }
    }

    /** The status/complete nodes' loopback filter, including its skip-next-element quirk. */
    private fun removeDirectlyWired(scope: KgArray, instance: NodeInstance) {
        val wired = instance.wires.flatten()
        var i = 0
        while (i < scope.items.size) {
            if ((scope.items[i] as? KgString)?.value in wired) scope.items.removeAt(i)
            i++
        }
    }

    private fun createNode(def: KgObject): NodeInstance? {
        val nodeType = runtime.registry[def.type] ?: return null
        val conf = def.deepClone() as KgObject
        conf.remove("credentials")
        val deployed = conf.deepClone() as KgObject
        val alias = conf.str("_alias")
        val nodePath = "$path/${alias ?: conf.id}"
        val lookup: (String) -> KgValue = { name -> settingFor(conf, nodePath, name) }
        conf.keys().forEach { mapEnvVarProperties(conf, it, lookup) }
        val credentials = (runtime.credentials.get(alias ?: conf.id)?.deepClone() as? KgObject) ?: KgObject()
        credentials.keys().forEach { mapEnvVarProperties(credentials, it, lookup) }
        val change = (this as? Subflow)?.configChange ?: runtime.takeConfigChange(conf.id)
        val instance = NodeInstance(this, NodeConfig(conf, credentials, deployed), change)
        return try {
            instance.node = nodeType.factory(instance)
            instance
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            instance.abandon()
            runtime.log.log(LogEntry(LogLevel.ERROR, e, id = conf.id, type = conf.type))
            null
        }
    }

    /** `util.getSetting(conf, name, flow)` for a config object that is not instantiated yet. */
    private fun settingFor(conf: KgObject, nodePath: String, name: String): KgValue = when (name) {
        "NR_NODE_NAME" -> conf["name"]
        "NR_NODE_ID" -> conf["id"]
        "NR_NODE_PATH" -> KgString(nodePath)
        else -> (conf.str("g")?.let { groups[it] } ?: this).getSetting(name)
    }

    // ---- env / lookup -----------------------------------------------------------------------------------------

    override fun getSetting(key: String): KgValue {
        if (key == "NR_FLOW_NAME") return definition?.raw?.get("label") ?: KgUndefined
        if (key == "NR_FLOW_ID") return if (isGlobal) KgUndefined else KgString(id)
        val k = if (key.startsWith(PARENT_ENV_PREFIX)) {
            key.substring(PARENT_ENV_PREFIX.length)
        } else if (env.has(key)) {
            return env.get(key)
        } else {
            key
        }
        return parent.getSetting(k)
    }

    override fun error(message: String) = runtime.log.log(LogEntry(LogLevel.ERROR, message, id = id, type = typeName))

    override fun getNode(id: String): NodeInstance? = getNode(id, cancelBubble = false)

    /**
     * Node-RED `getNode(id, cancelBubble)`: own nodes and subflow instance nodes; with [cancelBubble] the nodes
     * inside this flow's subflow instances are searched instead of asking the parent.
     */
    open fun getNode(id: String, cancelBubble: Boolean): NodeInstance? {
        if (id.isEmpty()) return null
        if (configDefs.containsKey(id) || nodeDefs[id]?.type?.startsWith("subflow:") == false) return activeNodes[id]
        activeNodes[id]?.let { return it }
        if (subflowInstances.containsKey(id)) return null
        if (cancelBubble) {
            for (subflow in subflowInstances.values) subflow.getNode(id, true)?.let { return it }
            return null
        }
        return parent.getNode(id)
    }

    /** True if [id] is a subflow instance of this flow or of one of its (nested) subflow instances. */
    fun hasSubflowInstance(id: String): Boolean =
        subflowInstances.containsKey(id) || subflowInstances.values.any { it.hasSubflowInstance(id) }

    override fun isBrokenSubflowInstance(id: String): Boolean = isBrokenSubflowInstance(id, cancelBubble = false)

    /** The [getNode] lookup, true where Node-RED would find a subflow instance whose start failed. */
    open fun isBrokenSubflowInstance(id: String, cancelBubble: Boolean): Boolean {
        if (id.isEmpty()) return false
        if (configDefs.containsKey(id) || nodeDefs[id]?.type?.startsWith("subflow:") == false) return false
        if (activeNodes.containsKey(id)) return false
        subflowInstances[id]?.let { return it.failedToStart }
        if (cancelBubble) {
            for (subflow in subflowInstances.values) {
                if (subflow.getNode(id, true) != null) return false
                if (subflow.isBrokenSubflowInstance(id, true)) return true
            }
            return false
        }
        return parent.isBrokenSubflowInstance(id)
    }

    override fun log(entry: LogEntry) = parent.log(if (entry.path == null) entry.copy(path = path) else entry)

    // ---- routing ----------------------------------------------------------------------------------------------

    fun send(events: List<SendEvent>) {
        for (event in events) {
            val destination = getNode(event.destinationId)
            if (destination == null) {
                if (isBrokenSubflowInstance(event.destinationId)) logDeliveryToBrokenSubflowInstance()
                continue
            }
            val msg = if (event.cloneMessage) KgUtil.cloneMessage(event.msg) as KgObject else event.msg
            destination.deliver(msg)
        }
    }

    /**
     * Node-RED's `deliverMessageToDestination` for a subflow instance whose start failed: its `receive` is not a
     * function, so it logs (via `Log.error`, no node fields) the `_path`/`type` it does not have and the TypeError.
     */
    private fun logDeliveryToBrokenSubflowInstance() {
        runtime.log.log(LogEntry(LogLevel.ERROR, "Error delivering message to node:undefined [undefined]"))
        runtime.log.log(
            LogEntry(LogLevel.ERROR, jsErrorStack(JsTypeError("sendEvent.destination.node.receive is not a function")))
        )
    }

    /** Group hops from [reporter]'s group up to [target]'s group, or null if the target must be skipped. */
    private fun distance(target: RoutingNode, reporter: NodeInstance): Int? {
        val targetGroup = target.instance.g
        if (targetGroup != null && target.groupScoped && reporter.g == null) return null
        if (target.scopeIds != null && reporter.id !in target.scopeIds) return null
        var d = 0
        if (reporter.g != null) {
            var containing = groups[reporter.g]
            while (containing != null && containing.id != targetGroup) {
                d++
                containing = containing.g?.let { groups[it] }
            }
            if (containing == null && targetGroup != null && target.groupScoped) return null
        }
        return d
    }

    private fun source(node: NodeInstance) = KgObject().also {
        it["id"] = KgString(node.id)
        it["type"] = KgString(node.type)
        it["name"] = node.nodeName
    }

    /** A status call of [node] (Node-RED `node.status(s)` → `_flow.handleStatus(node, s)`). */
    open fun nodeStatus(node: NodeInstance, status: KgObject): Boolean = handleStatus(node, status)

    override fun handleStatus(
        node: NodeInstance,
        status: KgObject,
        reportingNode: NodeInstance?,
        muteStatus: Boolean,
    ): Boolean {
        val reporter = reportingNode ?: node
        if (!muteStatus) {
            if (status.containsKey("text") &&
                status["text"] !is KgString
            ) {
                status["text"] = KgString(status["text"].toJsString())
            }
            runtime.events.emit(
                "node-status",
                KgObject().also {
                    it["id"] = KgString(node.id)
                    it["status"] = status
                }
            )
        }
        val candidates = statusNodes.mapNotNull { t -> distance(t, reporter)?.let { it to t } }.sortedBy { it.first }
        candidates.forEach { (_, target) ->
            val message = KgObject()
            val s = status.deepClone() as KgObject
            if (status.containsKey("text")) s["text"] = KgString(status["text"].toJsString())
            s["source"] = source(node)
            message["status"] = s
            target.instance.receive(message)
        }
        return candidates.isNotEmpty()
    }

    override fun handleError(
        node: NodeInstance,
        logMessage: Any,
        msg: KgObject?,
        reportingNode: NodeInstance?,
    ): Boolean {
        val reporter = reportingNode ?: node
        var count = 1
        val previous = msg?.get("error") as? KgObject
        val previousSource = previous?.get("source") as? KgObject
        if (previousSource != null && previousSource["id"] == KgString(node.id)) {
            count = ((previousSource["count"] as? KgNumber)?.value?.toInt() ?: 0) + 1
            if (count == MAX_LOOP_COUNT) {
                node.log(LogLevel.WARN, runtime.runtimeMessage("nodes.flow.error-loop"))
                return false
            }
        }
        val candidates = catchNodes.mapNotNull { t -> distance(t, reporter)?.let { it to t } }
            .sortedWith(compareBy({ it.first }, { if (it.second.uncaught) 1 else 0 }))
        var handled = false
        var handledByUncaught = false
        for ((_, target) in candidates) {
            if (target.uncaught && !handledByUncaught) {
                if (handled) continue
                handledByUncaught = true
            }
            val errorMessage = msg?.let { KgUtil.cloneMessage(it) as KgObject } ?: KgObject()
            if (errorMessage.containsKey("error")) errorMessage["_error"] = errorMessage["error"]
            val error = KgObject()
            error["message"] = KgString(errorMessageOf(logMessage))
            error["source"] = source(node).also { it["count"] = KgNumber(count.toDouble()) }
            errorCodeOf(logMessage)?.let { error["code"] = KgString(it) }
            if (logMessage is Throwable) {
                error["stack"] =
                    KgString(errorMessageOf(logMessage) + "\n" + logMessage.stackTraceToString())
            }
            errorCauseOf(logMessage)?.let { error["cause"] = KgUtil.cloneMessage(it) }
            errorMessage["error"] = error
            target.instance.receive(errorMessage)
            handled = true
        }
        return handled
    }

    fun handleComplete(node: NodeInstance, msg: KgObject) {
        completeNodeMap[node.id]?.forEach { completeNode ->
            val toSend = KgUtil.cloneMessage(msg) as KgObject
            toSend["complete"] = KgObject().also { it["source"] = source(node) }
            completeNode.receive(toSend)
        }
    }

    // ---- stop -------------------------------------------------------------------------------------------------

    /**
     * Stops the nodes of [stopList] (all active nodes if null): regular nodes before config nodes, all in parallel.
     * Ids in [removed] get `removed=true` and a cleared status.
     */
    open suspend fun stop(stopList: List<String>? = null, removed: Set<String> = emptySet()) {
        val (configs, nodes) = (stopList ?: activeNodes.keys.toList()).partition { configDefs.containsKey(it) }
        coroutineScope {
            (nodes + configs).mapNotNull { nid ->
                val instance = activeNodes.remove(nid) ?: return@mapNotNull null
                subflowInstances.remove(nid)
                val isRemoved = nid in removed
                if (isRemoved) runtime.events.emit("node-status", KgObject().also { it["id"] = KgString(instance.id) })
                async { instance.close(isRemoved) }
            }.awaitAll()
        }
    }

    companion object {
        private val envVarOld = Regex("^\\$\\((\\S+)\\)$")
        private val envVarNew = Regex("^\\$\\{(\\S+)\\}$")

        /** Node-RED `mapEnvVarProperties`: replaces whole-string `${VAR}`/`$(VAR)` values, recursively. */
        fun mapEnvVarProperties(container: KgValue, key: Any, getSetting: (String) -> KgValue) {
            val v = when (container) {
                is KgObject -> container[key as String]
                is KgArray -> container[key as Int]
                else -> return
            }
            when (v) {
                is KgBuffer -> return

                is KgArray -> v.items.indices.forEach { mapEnvVarProperties(v, it, getSetting) }

                is KgObject -> v.keys().forEach { mapEnvVarProperties(v, it, getSetting) }

                is KgString -> {
                    val s = v.value
                    if (s.startsWith("$") && (envVarOld.matches(s) || envVarNew.matches(s))) {
                        val r = getSetting(s.substring(2, s.length - 1))
                        if (r != KgUndefined) {
                            when (container) {
                                is KgObject -> container[key as String] = r
                                is KgArray -> container.items[key as Int] = r
                                else -> {}
                            }
                        }
                    }
                }

                else -> {}
            }
        }
    }
}

internal const val PARENT_ENV_PREFIX = "\$parent."
private const val MAX_LOOP_COUNT = 10
private const val MAX_CONFIG_ATTEMPTS = 100
