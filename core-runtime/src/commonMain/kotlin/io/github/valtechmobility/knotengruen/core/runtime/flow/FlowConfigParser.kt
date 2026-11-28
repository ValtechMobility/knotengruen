// detekt: port of Node-RED flows/util.js parseConfig; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone

/**
 * Result of [FlowConfigParser.parse]; [raw] has exactly the shape of Node-RED's `parseConfig` result
 * (`{allNodes, subflows, configs, flows, missingTypes}`), the other properties are typed views on it.
 */
public class ParsedFlowConfig internal constructor(public val raw: KgObject) {
    /** Deep copies of every node in the original config, by id. */
    public val allNodes: Map<String, KgObject> get() = raw.objMap("allNodes")

    /** Tabs (including stub tabs created for unknown `z` ids) by id. */
    public val flows: Map<String, FlowDefinition> get() = raw.objMap("flows").mapValues { FlowDefinition(it.value) }
    public val subflows: Map<String, FlowDefinition> get() = raw.objMap("subflows").mapValues {
        FlowDefinition(it.value)
    }

    /** Global config nodes (no `x`/`y` and no known container); each carries `_users`. */
    public val configs: Map<String, KgObject> get() = raw.objMap("configs")
    public val missingTypes: List<String> get() = (raw["missingTypes"] as KgArray).items.map { (it as KgString).value }
}

/** A tab or subflow definition from [ParsedFlowConfig]. */
public class FlowDefinition internal constructor(public val raw: KgObject) {
    public val id: String get() = (raw["id"] as KgString).value
    public val nodes: Map<String, KgObject> get() = raw.objMap("nodes")
    public val configs: Map<String, KgObject> get() = raw.objMap("configs")
    public val groups: Map<String, KgObject> get() = raw.objMap("groups")
}

private fun KgObject.objMap(key: String): Map<String, KgObject> {
    val o = this[key] as? KgObject ?: return emptyMap()
    return o.entries().associate { (k, v) -> k to (v as KgObject) }
}

/** Port of Node-RED `flows/util.js` `parseConfig` and `diffNodes`. */
public object FlowConfigParser {
    private val subflowInstance = Regex("^subflow:(.+)$")

    /**
     * Splits a flow config array into tabs, subflows, groups, flow nodes (those with `x` and `y`) and config nodes,
     * rebuilds link-out wires and collects types for which [isKnownType] is false.
     * Container objects in the result share node objects (they are mutated, like in Node-RED); the input array
     * itself is not modified.
     */
    public fun parse(config: KgArray, isKnownType: (String) -> Boolean): ParsedFlowConfig {
        val nodes = config.items.map { it.deepClone() as KgObject }
        val allNodes = KgObject()
        val subflows = KgObject()
        val configs = KgObject()
        val flows = KgObject()
        val missingTypes = mutableListOf<String>()

        nodes.forEach { n ->
            allNodes[n.id] = n.deepClone()
            when (n.type) {
                "tab" -> {
                    flows[n.id] = n
                    n["subflows"] = KgObject()
                    n["configs"] = KgObject()
                    n["nodes"] = KgObject()
                    n["groups"] =
                        KgObject()
                }

                "subflow" -> {
                    subflows[n.id] = n
                    n["configs"] = KgObject()
                    n["nodes"] = KgObject()
                    n["groups"] = KgObject()
                    n["instances"] =
                        KgArray()
                }
            }
        }

        val linkWires = LinkedHashMap<String, LinkedHashSet<String>>()
        val linkOutNodes = mutableListOf<KgObject>()
        nodes.forEach { n ->
            val type = n.type
            if (type != "subflow" && type != "tab" && type != "group") {
                val subflowId = subflowInstance.find(type)?.groupValues?.get(1)
                val missing = if (subflowId != null) !subflows.containsKey(subflowId) else !isKnownType(type)
                if (missing && type !in missingTypes) missingTypes += type
                val z = n.str("z")
                val container = (z?.let { flows[it] } as? KgObject) ?: (z?.let { subflows[it] } as? KgObject)
                if (n.containsKey("x") && n.containsKey("y")) {
                    if (subflowId != null) {
                        n["subflow"] = KgString(subflowId)
                        ((subflows[subflowId] as? KgObject)?.get("instances") as? KgArray)?.items?.add(n)
                    }
                    (container?.get("nodes") as? KgObject)?.set(n.id, n)
                } else if (container != null) {
                    (container["configs"] as KgObject)[n.id] = n
                } else {
                    configs[n.id] = n
                    n["_users"] = KgArray()
                }
                val links = (n["links"] as? KgArray)?.items?.mapNotNull { (it as? KgString)?.value }
                if (type == "link in" && links != null) {
                    links.forEach { linkWires.getOrPut(it) { LinkedHashSet() } += n.id }
                } else if (type == "link out" && links != null) {
                    val set = linkWires.getOrPut(n.id) { LinkedHashSet() }
                    set += links
                    linkOutNodes += n
                }
            } else if (type == "group") {
                val z = n.str("z")
                val parent = (z?.let { flows[it] } as? KgObject) ?: (z?.let { subflows[it] } as? KgObject)
                (parent?.get("groups") as? KgObject)?.set(n.id, n)
            }
        }
        linkOutNodes.forEach { n ->
            // JS Object.keys order: integer-like ids first
            val keys = KgObject().also { o -> linkWires.getValue(n.id).forEach { o[it] = KgString(it) } }.keys()
            n["wires"] = KgArray(mutableListOf(KgArray(keys.mapTo(mutableListOf()) { KgString(it) })))
        }

        val addedTabs = mutableMapOf<String, KgObject>()
        nodes.forEach { n ->
            val type = n.type
            if (type != "subflow" && type != "tab" && type != "group") {
                n.keys().forEach { prop ->
                    if (prop != "id" && prop != "wires" && prop != "type" && prop != "_users") {
                        val ref = n[prop] as? KgString
                        if (ref != null && configs.containsKey(ref.value)) {
                            ((configs[ref.value] as KgObject)["_users"] as KgArray).items.add(KgString(n.id))
                        }
                    }
                }
                val z = n.str("z")
                if (!z.isNullOrEmpty() && !subflows.containsKey(z)) {
                    if (!flows.containsKey(z)) {
                        val tab = KgObject()
                        tab["type"] = KgString("tab")
                        tab["id"] = KgString(z)
                        tab["subflows"] = KgObject()
                        tab["configs"] = KgObject()
                        tab["nodes"] = KgObject()
                        flows[z] = tab
                        addedTabs[z] = tab
                    }
                    addedTabs[z]?.let { tab ->
                        val target = if (n.containsKey("x") && n.containsKey("y")) "nodes" else "configs"
                        (tab[target] as KgObject)[n.id] = n
                    }
                }
            }
        }

        val raw = KgObject()
        raw["allNodes"] = allNodes
        raw["subflows"] = subflows
        raw["configs"] = configs
        raw["flows"] = flows
        raw["missingTypes"] = KgArray(missingTypes.mapTo(mutableListOf()) { KgString(it) })
        return ParsedFlowConfig(raw)
    }

    /** Node-RED `diffConfigs`: what changed between two parsed configurations ([oldConfig] null = nothing deployed). */
    internal fun diffConfigs(oldConfig: ParsedFlowConfig?, newConfig: ParsedFlowConfig): DeployDiff =
        computeDiff(oldConfig, newConfig)

    /** Node-RED `diffNodes`: true if any property other than x/y/wires (and group layout props) differs. */
    public fun diffNodes(oldNode: KgObject?, newNode: KgObject): Boolean {
        if (oldNode == null) return true
        fun keysOf(n: KgObject): List<String> {
            val group = n.str("type") == "group"
            return n.keys().filter {
                it != "x" && it != "y" && it != "wires" &&
                    (!group || (it != "nodes" && it != "style" && it != "w" && it != "h"))
            }
        }
        val oldKeys = keysOf(oldNode)
        val newKeys = keysOf(newNode)
        if (oldKeys.size != newKeys.size) return true
        return newKeys.any { !KgUtil.compareObjects(oldNode[it], newNode[it]) }
    }
}

internal fun KgObject.str(key: String): String? = (this[key] as? KgString)?.value
internal val KgObject.id: String get() = str("id") ?: ""
internal val KgObject.type: String get() = str("type") ?: ""
internal fun KgValue.stringList(): List<String> =
    (this as? KgArray)?.items?.mapNotNull { (it as? KgString)?.value } ?: emptyList()
