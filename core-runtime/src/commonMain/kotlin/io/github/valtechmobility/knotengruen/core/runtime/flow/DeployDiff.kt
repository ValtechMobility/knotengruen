// detekt: port of Node-RED flows/util.js diffConfigs; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsString

/**
 * Result of [FlowConfigParser.diffConfigs] (Node-RED `diffConfigs`): node/tab ids, in JS `Object.keys` order.
 * - [added]: new nodes and nodes of tabs that were enabled;
 * - [changed]: nodes with a material change (incl. containers, config-node users, group members and all instances of
 *   changed subflows);
 * - [removed]: deleted or newly disabled nodes and tabs, and the nodes of such tabs;
 * - [rewired]: nodes whose wires changed; [linked]: nodes wired (transitively) to any of the above;
 * - [flowChanged]: tabs whose `env` changed; [globalConfigChanged]: a `global-config` node changed.
 */
internal class DeployDiff(
    val added: List<String>,
    val changed: List<String>,
    val removed: List<String>,
    val rewired: List<String>,
    val linked: List<String>,
    val flowChanged: List<String>,
    val globalConfigChanged: Boolean,
) {
    override fun toString(): String =
        "DeployDiff(added=$added, changed=$changed, removed=$removed, rewired=$rewired, linked=$linked, " +
            "flowChanged=$flowChanged, globalConfigChanged=$globalConfigChanged)"
}

/** JS property-key coercion of a referenced id (`obj[value]`). */
private fun key(v: KgValue): String = if (v is KgString) v.value else v.toJsString()

/** The ids a `wires` value refers to, iterated like Node-RED does (`wires[j][k]`, strings by character). */
private fun wireTargets(wires: KgValue): List<String> {
    val ports = wires as? KgArray ?: return emptyList()
    return ports.items.flatMap { port ->
        when (port) {
            is KgArray -> port.items.map { key(it) }
            is KgString -> port.value.map { it.toString() }
            else -> emptyList()
        }
    }
}

/** Port of `flows/util.js` `diffConfigs`. */
internal fun computeDiff(oldConfig: ParsedFlowConfig?, newConfig: ParsedFlowConfig): DeployDiff {
    val oldFlows = oldConfig?.raw?.get("flows") as? KgObject ?: KgObject()
    val oldAll = oldConfig?.raw?.get("allNodes") as? KgObject ?: KgObject()
    val newFlows = newConfig.raw["flows"] as KgObject
    val newAll = newConfig.raw["allNodes"] as KgObject

    val changedSubflows = KgObject()
    val added = KgObject()
    val removed = KgObject()
    val changed = KgObject()
    val flowChanged = KgObject()
    val wiringChanged = KgObject()
    var globalConfigChanged = false
    val linkMap = LinkedHashMap<String, MutableList<String>>()
    val allNestedGroups = mutableListOf<KgObject>()

    fun KgValue.type(): String? = ((this as? KgObject)?.get("type") as? KgString)?.value

    /** `changed[z] = newConfig.allNodes[z]`, tracking subflows; returns true if the container is a subflow. */
    fun markContainer(z: KgValue): Boolean? {
        val container = newAll[key(z)]
        if (!container.isTruthy()) return null
        changed[key(z)] = container
        if (container.type() == "subflow") {
            changedSubflows[key(z)] = container
            return true
        }
        return false
    }

    // Tabs that have been removed or whose disabled state changed
    oldFlows.keys().forEach { id -> if (!newFlows.containsKey(id)) removed[id] = oldAll[id] }
    oldFlows.keys().forEach { id ->
        if (newFlows.containsKey(id)) {
            val originalState = ((oldFlows[id] as KgObject)["disabled"]).takeIf { it.isTruthy() } ?: KgBool(false)
            val newState = ((newFlows[id] as KgObject)["disabled"]).takeIf { it.isTruthy() } ?: KgBool(false)
            if (originalState != newState) {
                if (originalState.isTruthy()) added[id] = oldAll[id] else removed[id] = oldAll[id]
            }
        }
    }

    for (id in oldAll.keys()) {
        val node = oldAll[id] as KgObject
        if (node.type != "tab") {
            if (node["wires"].isTruthy()) {
                val links = linkMap.getOrPut(node.id) { mutableListOf() }
                wireTargets(node["wires"]).forEach { w ->
                    links += w
                    (oldAll[w] as? KgObject)?.let { nn -> linkMap.getOrPut(nn.id) { mutableListOf() } += node.id }
                }
            }
            val z = key(node["z"])
            if (removed[z].isTruthy() || !newAll.containsKey(id)) {
                removed[id] = node
                if (!removed[z].isTruthy()) markContainer(node["z"])
            } else if (added[z].isTruthy()) {
                added[id] = node
            } else {
                val newNode = newAll[id] as KgObject
                if (!node["d"].isTruthy() && newNode["d"].isTruthy()) removed[id] = node
                if (FlowConfigParser.diffNodes(node, newNode) || newNode["credentials"].isTruthy()) {
                    changed[id] = newNode
                    if (newNode.type == "subflow") changedSubflows[id] = newNode
                    if (markContainer(newNode["z"]) == true) changed.remove(id)
                    if (newNode.type == "global-config") globalConfigChanged = true
                }
                if (!KgUtil.compareObjects(node["wires"], newNode["wires"])) {
                    wiringChanged[id] = newNode
                    if (markContainer(newNode["z"]) == true) wiringChanged.remove(id)
                }
            }
        } else if (!removed[id].isTruthy()) {
            if (KgJson.stringifyOrNull(node["env"]) !=
                KgJson.stringifyOrNull((newAll[id] as? KgObject)?.get("env") ?: KgUndefined)
            ) {
                flowChanged[id] = newAll[id]
            }
        }
    }

    // Added nodes, group members of changed groups and the new wiring
    for (id in newAll.keys()) {
        val node = newAll[id] as KgObject
        if (node.type == "group") {
            if (node["g"].isTruthy()) allNestedGroups += node
            if (changed[node.id].isTruthy()) {
                (node["nodes"] as? KgArray)?.items?.forEach { nid ->
                    if (!changed[key(nid)].isTruthy()) changed[key(nid)] = KgBool(true)
                }
            }
        }
        if (node["wires"].isTruthy()) {
            val links = linkMap.getOrPut(node.id) { mutableListOf() }
            wireTargets(node["wires"]).forEach { w ->
                if (w !in links) links += w
                (newAll[w] as? KgObject)?.let { nn ->
                    val back = linkMap.getOrPut(nn.id) { mutableListOf() }
                    if (node.id !in back) back += node.id
                }
            }
        }
        if (!oldAll.containsKey(id)) {
            added[id] = node
            if (markContainer(node["z"]) == true) added.remove(id)
        }
    }

    // Nodes referencing changed/removed nodes (config nodes) are changed too; repeat until stable
    do {
        var madeChange = false
        for (id in newAll.keys()) {
            val node = newAll[id] as KgObject
            for (prop in node.keys()) {
                if (prop == "z" || prop == "id" || prop == "wires") continue
                val ref = key(node[prop])
                val changeOrigin = changed[ref]
                if (!changeOrigin.isTruthy() && !removed[ref].isTruthy()) continue
                if (changed[node.id].isTruthy()) continue
                if (changeOrigin.isTruthy() && prop == "g" && changeOrigin.type() == "group") {
                    // ignore a change of the group if the node's group did not change
                    val oldNode = oldAll[node.id] as? KgObject
                    if (oldNode != null && node["g"] == oldNode["g"]) continue
                }
                madeChange = true
                changed[node.id] = node
                markContainer(node["z"])
            }
        }
    } while (madeChange)

    // Nodes inside subflow templates are represented by their (changed) subflow
    for (id in newAll.keys()) {
        val node = newAll[id] as KgObject
        if (newAll[key(node["z"])].type() == "subflow") changed.remove(node.id)
    }

    // All children of changed groups are changed
    do {
        var madeChange = false
        for (group in allNestedGroups) {
            if (!changed[group.id].isTruthy() && group["g"].isTruthy() && changed[key(group["g"])].isTruthy()) {
                changed[group.id] = KgBool(true)
                madeChange = true
            }
            if (changed[group.id].isTruthy()) {
                (group["nodes"] as? KgArray)?.items?.forEach { nid ->
                    if (!changed[key(nid)].isTruthy()) {
                        changed[key(nid)] = KgBool(true)
                        madeChange = true
                    }
                }
            }
        }
    } while (madeChange)

    // All instances of changed subflows are changed (recursively for subflows used inside subflows)
    val changedSubflowStack = changedSubflows.keys().toMutableList()
    while (changedSubflowStack.isNotEmpty()) {
        val subflowId = changedSubflowStack.removeAt(changedSubflowStack.size - 1)
        for (id in newAll.keys()) {
            val node = newAll[id] as KgObject
            if (node.type != "subflow:$subflowId" || changed[node.id].isTruthy()) continue
            changed[node.id] = node
            val z = key(node["z"])
            if (!changed[z].isTruthy() && newAll[z].isTruthy()) {
                changed[z] = newAll[z]
                if (newAll[z].type() == "subflow") {
                    changedSubflowStack += z
                    changed.remove(node.id)
                }
            }
        }
    }

    // Traverse the links of all modified nodes to mark the connected nodes
    val linked = mutableListOf<String>()
    val modifiedNodes = (added.keys() + changed.keys() + removed.keys() + wiringChanged.keys()).toMutableList()
    val visited = mutableSetOf<String>()
    while (modifiedNodes.isNotEmpty()) {
        val node = modifiedNodes.removeAt(modifiedNodes.size - 1)
        if (!visited.add(node)) continue
        val links = linkMap[node] ?: continue
        if (!changed[node].isTruthy() && !added[node].isTruthy() && !removed[node].isTruthy() &&
            !wiringChanged[node].isTruthy()
        ) {
            linked += node
        }
        modifiedNodes += links
    }

    return DeployDiff(
        added = added.keys(),
        changed = changed.keys(),
        removed = removed.keys(),
        rewired = wiringChanged.keys(),
        linked = linked,
        flowChanged = flowChanged.keys(),
        globalConfigChanged = globalConfigChanged
    )
}
