// detekt: port of Node-RED runtime/lib/flows/Subflow.js; control flow mirrors the upstream code
@file:Suppress(
    "ComplexCondition",
    "CyclomaticComplexMethod",
    "LongMethod",
    "LoopWithTooManyJumpStatements",
    "NestedBlockDepth"
)

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.ConfigChange
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.JsInspect
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeConfig
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime

/**
 * One subflow instance (port of `flows/Subflow.js`): a flow whose nodes are copies of the subflow template's nodes
 * with ids `instanceId-templateId` (`_alias` = template id, `z` = instance id). The instance node ([instanceNode])
 * lives in the parent flow and forwards its input to the subflow's input wires; the template's outputs are wired to
 * the instance node's wires. An optional `subflow-status` node turns messages into the instance node's status.
 *
 * Env vars: `NR_SUBFLOW_NAME/ID/PATH` (and `NR_NODE_*` when asked on the subflow itself), the template env overlaid by
 * the instance env, then the instance's group (if any) or the parent flow.
 */
internal class Subflow private constructor(
    runtime: KnotengruenRuntime,
    private val parentFlow: Flow,
    global: ParsedFlowConfig,
    private val subflowDef: FlowDefinition,
    private val instanceDef: KgObject,
    definition: FlowDefinition,
    path: String,
    /** Template node id → its copy in this instance (Node-RED `node_map`). */
    private val nodeMap: Map<String, KgObject>,
    /** The instance's [ConfigChange]; every node of the instance is created with it. */
    val configChange: ConfigChange,
) : Flow(runtime, parentFlow, global, definition, path) {
    override val typeName: String = "subflow"
    private val instanceId: String = instanceDef.id
    private val subflowId: String = subflowDef.id
    private val outs: List<KgObject> =
        (subflowDef.raw["out"] as? KgArray)?.items?.filterIsInstance<KgObject>() ?: emptyList()

    lateinit var instanceNode: NodeInstance
        private set
    private var statusNode: NodeInstance? = null

    /** True when this instance or one of its enclosing subflow instances runs the subflow template [id]. */
    fun runsSubflow(id: String): Boolean = subflowId == id || (parentFlow as? Subflow)?.runsSubflow(id) == true

    /** `start` failed: the instance stays registered in the parent flow without an instance node (Node-RED). */
    var failedToStart: Boolean = false

    /** The instance node's input wires before outputs were appended (Node-RED `_originalWires`). */
    private var originalInstanceWires: List<List<String>> = emptyList()

    /** Wires of internal nodes before outputs were appended, by internal id (Node-RED `node._originalWires`). */
    private val originalWires = mutableMapOf<String, KgValue>()

    private fun wiresOf(w: KgValue): List<KgObject> =
        ((w as? KgObject)?.get("wires") as? KgArray)?.items?.filterIsInstance<KgObject>() ?: emptyList()

    private fun parentWires(i: Int): List<String> = NodeConfig(instanceDef).wires.getOrElse(i) { emptyList() }

    override suspend fun start(diff: DeployDiff?) {
        val status = subflowDef.raw["status"]
        val statusId = "$instanceId:status"
        if (status.isTruthy()) {
            val cfg = KgObject().also {
                it["id"] = KgString(statusId)
                it["type"] = KgString("subflow-status")
                it["z"] = KgString(instanceId)
            }
            statusNode = NodeInstance(parentFlow, NodeConfig(cfg)).also { it.node = SubflowStatusNode(it, this) }
        }

        val instanceWires = mutableListOf<MutableList<String>>()
        (subflowDef.raw["in"] as? KgArray)?.items?.forEach { port ->
            instanceWires += wiresOf(port).mapTo(mutableListOf()) { w ->
                val target =
                    nodeMap[w["id"].toJsString()]
                        ?: throw IllegalStateException(
                            "Unknown node referenced inside subflow: ${w["id"].toJsString()}"
                        )
                target.id
            }
        }
        originalInstanceWires = instanceWires.map { it.toList() }

        fun instancePort(port: Int): MutableList<String> {
            while (instanceWires.size <= port) instanceWires += mutableListOf<String>()
            return instanceWires[port]
        }

        outs.forEachIndexed { i, out ->
            wiresOf(out).forEach { w ->
                val port = (w["port"] as? KgNumber)?.value?.toInt() ?: 0
                val targetId = w["id"].toJsString()
                if (targetId == subflowId) {
                    // a subflow input wired straight to a subflow output
                    instancePort(port) += parentWires(i)
                } else {
                    val node = nodeMap[targetId]
                    if (node != null) {
                        originalWires.getOrPut(node.id) { node["wires"].deepClone() }
                        appendWires(node, port, parentWires(i))
                    } else {
                        error("Unknown node referenced inside subflow: $targetId")
                    }
                }
            }
        }
        if (status.isTruthy()) {
            wiresOf(status).forEach { w ->
                val port = (w["port"] as? KgNumber)?.value?.toInt() ?: 0
                val targetId = w["id"].toJsString()
                if (targetId == subflowId) {
                    instancePort(port) += statusId
                } else {
                    val node = nodeMap[targetId]
                    if (node != null) {
                        originalWires.getOrPut(node.id) { node["wires"].deepClone() }
                        appendWires(node, port, listOf(statusId))
                    } else {
                        error("Unknown node referenced inside subflow: $targetId")
                    }
                }
            }
        }

        val cfg = KgObject()
        cfg["id"] = KgString(instanceId)
        cfg["type"] = instanceDef["type"]
        instanceDef["g"].takeIf { it != KgUndefined }?.let { cfg["g"] = it }
        instanceDef["z"].takeIf { it != KgUndefined }?.let { cfg["z"] = it }
        instanceDef["name"].takeIf { it != KgUndefined }?.let { cfg["name"] = it }
        cfg["wires"] = wiresValue(instanceWires)
        instanceNode =
            NodeInstance(this, NodeConfig(cfg), configChange).also { it.node = SubflowInstanceNode(it, this) }

        super.start(diff)
    }

    /**
     * The instance node's `updateWires` override: restores the original wiring of the internal nodes and appends
     * [newWires] (the instance's new output wires) again.
     */
    fun updateInstanceWires(newWires: List<List<String>>) {
        if (!subflowDef.raw["out"].isTruthy()) return
        val instanceWires = originalInstanceWires.mapTo(mutableListOf()) { it.toMutableList() }
        outs.forEach { out ->
            wiresOf(out).forEach { w ->
                val targetId = w["id"].toJsString()
                if (targetId != subflowId) {
                    val node = nodeMap[targetId]
                    if (node != null) originalWires[node.id]?.let { node["wires"] = it.deepClone() }
                }
            }
        }
        val modified = LinkedHashMap<String, KgObject>()
        var instanceModified = false
        outs.forEachIndexed { i, out ->
            wiresOf(out).forEach { w ->
                val port = (w["port"] as? KgNumber)?.value?.toInt() ?: 0
                val targetId = w["id"].toJsString()
                val added = newWires.getOrElse(i) { emptyList() }
                if (targetId == subflowId) {
                    while (instanceWires.size <= port) instanceWires += mutableListOf<String>()
                    instanceWires[port] += added
                    instanceModified = true
                } else {
                    val node = nodeMap[targetId] ?: return@forEach
                    appendWires(node, port, added)
                    modified[node.id] = node
                }
            }
        }
        modified.forEach { (id, node) -> activeNodes[id]?.updateWires(NodeConfig(node).wires) }
        if (instanceModified) instanceNode.updateWires(instanceWires)
    }

    /**
     * Stops all internal nodes and clears their status. The subflow-status node is not an active node (as in
     * Node-RED) and has no close handler; its coroutine job is cancelled here so redeploys do not leak jobs.
     */
    override suspend fun stop(stopList: List<String>?, removed: Set<String>) {
        val nodes = activeNodes.keys.toList()
        super.stop(stopList, removed)
        statusNode?.abandon()
        nodes.forEach { id -> runtime.events.emit("node-status", KgObject().also { it["id"] = KgString(id) }) }
    }

    override fun getSetting(key: String): KgValue {
        when (key) {
            "NR_NODE_NAME", "NR_SUBFLOW_NAME" -> return instanceDef["name"]
            "NR_NODE_ID", "NR_SUBFLOW_ID" -> return KgString(instanceId)
            "NR_NODE_PATH", "NR_SUBFLOW_PATH" -> return KgString(path)
        }
        var k = key
        if (!key.startsWith(PARENT_ENV_PREFIX)) {
            if (env.has(key)) return env.get(key)
        } else {
            k = key.substring(PARENT_ENV_PREFIX.length)
        }
        // unlike a flow, the parent of a subflow can be a group
        val g = instanceDef.str("g")
        if (g != null) parentFlow.groups[g]?.let { return it.getSetting(k) }
        return parentFlow.getSetting(k)
    }

    override fun getNode(id: String, cancelBubble: Boolean): NodeInstance? {
        statusNode?.let { if (it.id == id) return it }
        return super.getNode(id, cancelBubble)
    }

    override fun isBrokenSubflowInstance(id: String, cancelBubble: Boolean): Boolean =
        statusNode?.id != id && super.isBrokenSubflowInstance(id, cancelBubble)

    /** Status calls of the instance node go straight to the parent flow (Node-RED overrides `node.status`). */
    override fun nodeStatus(node: NodeInstance, status: KgObject): Boolean =
        if (node === instanceNode) parentFlow.handleStatus(node, status) else super.nodeStatus(node, status)

    override fun handleStatus(
        node: NodeInstance,
        status: KgObject,
        reportingNode: NodeInstance?,
        muteStatus: Boolean,
    ): Boolean {
        var handled = super.handleStatus(node, status, reportingNode, muteStatus)
        if (!handled && (statusNode == null || node === instanceNode)) {
            // no status node in the subflow and no subflow-status node: report it as the instance's status
            handled = parentFlow.handleStatus(node, status, instanceNode, true)
        }
        return handled
    }

    override fun handleError(
        node: NodeInstance,
        logMessage: Any,
        msg: KgObject?,
        reportingNode: NodeInstance?,
    ): Boolean = super.handleError(node, logMessage, msg, reportingNode) ||
        parentFlow.handleError(node, logMessage, msg, instanceNode)

    /** The subflow-status node's output: sets the instance node's status. */
    internal fun setInstanceStatus(status: KgObject) = instanceNode.statusObject(status)

    companion object {
        fun create(
            runtime: KnotengruenRuntime,
            parent: Flow,
            global: ParsedFlowConfig,
            subflowDef: FlowDefinition,
            instanceDef: KgObject,
            path: String,
            configChange: ConfigChange,
        ): Subflow {
            val instanceId = instanceDef.id
            val nodeMap = LinkedHashMap<String, KgObject>()
            fun copy(defs: Map<String, KgObject>): KgObject {
                val out = KgObject()
                defs.values.forEach { def ->
                    val node = createNodeInSubflow(instanceId, def)
                    nodeMap[node.str("_alias")!!] = node
                    out[node.id] = node
                }
                return out
            }
            val groups = copy(subflowDef.groups)
            val configs = copy(subflowDef.configs)
            val nodes = copy(subflowDef.nodes)
            remapSubflowNodes(configs, nodeMap)
            remapSubflowNodes(nodes, nodeMap)
            remapSubflowNodes(groups, nodeMap)

            val raw = KgObject()
            raw["id"] = KgString(instanceId)
            raw["configs"] = configs
            raw["nodes"] = nodes
            raw["groups"] = groups
            raw["subflows"] = KgObject()
            raw["env"] = mergedEnv(runtime, subflowDef, instanceDef)
            return Subflow(
                runtime, parent, global, subflowDef, instanceDef, FlowDefinition(raw), path, nodeMap, configChange
            )
        }

        /** Template env (cred values from the template's credentials) overlaid by the instance env. */
        private fun mergedEnv(runtime: KnotengruenRuntime, subflowDef: FlowDefinition, instanceDef: KgObject): KgArray {
            val templateCredentials = runtime.credentials.get(subflowDef.id) ?: KgObject()
            val instanceCredentials = runtime.credentials.get(instanceDef.str("_alias") ?: instanceDef.id) ?: KgObject()
            val env = KgObject()
            (subflowDef.raw["env"] as? KgArray)?.items?.forEach { item ->
                val e = item.deepClone() as? KgObject ?: return@forEach
                val name = e["name"].toJsString()
                env[name] = e
                if (e["type"] == KgString("cred")) e["value"] = templateCredentials[name]
            }
            (instanceDef["env"] as? KgArray)?.items?.forEach { item ->
                val e = item.deepClone() as? KgObject ?: return@forEach
                val name = e["name"].toJsString()
                val old = env[name] as? KgObject
                old?.get("ui")?.takeIf { it.isTruthy() }?.let { e["ui"] = it }
                env[name] = e
                if (e["type"] == KgString("cred")) {
                    e["value"] =
                        if (old == null ||
                            instanceCredentials.containsKey(name)
                        ) {
                            instanceCredentials[name]
                        } else {
                            templateCredentials[name]
                        }
                }
            }
            return KgArray(env.entries().mapTo(mutableListOf()) { it.second })
        }

        /**
         * Copies a template node for an instance: new id `instanceId-id`, `_alias` = template id, `z` = instance id.
         */
        private fun createNodeInSubflow(instanceId: String, def: KgObject): KgObject {
            val node = def.deepClone() as KgObject
            node["_alias"] = KgString(def.id)
            node["id"] = KgString("$instanceId-${def.id}")
            node["z"] = KgString(instanceId)
            return node
        }

        /**
         * Remaps wires, catch/status/complete scopes and any property holding a template node id to the copies' ids.
         */
        private fun remapSubflowNodes(nodes: KgObject, nodeMap: Map<String, KgObject>) {
            for (id in nodes.keys()) {
                val node = nodes[id] as KgObject
                val wires = node["wires"]
                if (wires.isTruthy() && wires is KgArray) {
                    wires.items.forEach { port ->
                        if (port is KgArray) {
                            port.items.indices.forEach { k ->
                                port.items[k] = nodeMap[port.items[k].toJsString()]?.let { KgString(it.id) } ?: KgNull
                            }
                        }
                    }
                }
                val type = node.type
                val scope = node["scope"]
                if ((type == "complete" || type == "catch" || type == "status") && scope is KgArray) {
                    node["scope"] =
                        KgArray(scope.items.mapTo(mutableListOf()) { KgString(nodeMap[it.toJsString()]?.id ?: "") })
                } else {
                    for (prop in node.keys()) {
                        if (prop == "_alias") continue
                        val value = node[prop]
                        if (value is KgObject) continue
                        nodeMap[value.toJsString()]?.let { node[prop] = KgString(it.id) }
                    }
                }
            }
        }

        /** `node.wires[port] = (node.wires[port] || []).concat(ids)`. */
        private fun appendWires(node: KgObject, port: Int, ids: List<String>) {
            val wires = node["wires"] as? KgArray ?: KgArray().also { node["wires"] = it }
            while (wires.items.size <= port) wires.items += KgArray()
            val existing = wires.items[port] as? KgArray ?: KgArray()
            wires.items[port] = KgArray((existing.items + ids.map { KgString(it) }).toMutableList())
        }

        private fun wiresValue(wires: List<List<String>>) = KgArray(
            wires.mapTo(mutableListOf()) { port ->
                KgArray(port.mapTo(mutableListOf<KgValue>()) { KgString(it) })
            }
        )
    }
}

/** The subflow instance node: re-sends its input on the subflow's input wires (legacy handler, no done). */
internal class SubflowInstanceNode(env: NodeEnv, private val subflow: Subflow) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) = send(msg)

    override suspend fun onClose(removed: Boolean) {
        status(NodeStatus.Clear)
        subflow.stop()
    }
}

/** Node-RED's internal `subflow-status` node: maps `msg.payload`/`msg.status` to the instance node's status. */
internal class SubflowStatusNode(env: NodeEnv, private val subflow: Subflow) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val payload = msg["payload"]
        if (payload != KgUndefined) {
            if (payload is KgString) {
                subflow.setInstanceStatus(KgObject().also { it["text"] = payload })
                return
            }
            if (payload is KgObject &&
                (
                    payload.containsKey("text") || payload.containsKey("fill") || payload.containsKey("shape") ||
                        payload.size == 0
                    )
            ) {
                subflow.setInstanceStatus(payload)
                return
            }
            var text = JsInspect.inspect(payload)
            if (text.length > STATUS_TEXT_LENGTH) text = text.substring(0, STATUS_TEXT_LENGTH) + "..."
            subflow.setInstanceStatus(KgObject().also { it["text"] = KgString(text) })
        } else {
            val status = msg["status"]
            if (status == KgUndefined) return
            if (status is KgObject) {
                val text = status["text"]
                if (status.containsKey("text") && text.toJsString().startsWith("common.")) {
                    status["text"] = KgString("node-red:" + text.toJsString())
                }
                subflow.setInstanceStatus(status)
            } else {
                subflow.setInstanceStatus(KgObject().also { it["text"] = KgString(status.toJsString()) })
            }
        }
    }
}

private const val STATUS_TEXT_LENGTH = 32
