// detekt: port of the admin flow endpoints of Node-RED's runtime/lib/api/flows.js;
// control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone

/**
 * The single-flow API (`/flow/:id`) on top of the full flow configuration, following Node-RED
 * `runtime/lib/flows/index.js` (`getFlow`, `addFlow`, `updateFlow`, `removeFlow`) and `flows/util.js#parseConfig`.
 */
internal object FlowOps {
    private const val GLOBAL = "global"
    private const val SUBFLOW_PREFIX = "subflow:"

    private val KgValue.obj get() = this as? KgObject
    private fun KgObject.str(key: String) = (this[key] as? KgString)?.value
    private fun KgObject.isPositioned() = containsKey("x") && containsKey("y")

    private fun nodes(flows: KgArray) = flows.items.mapNotNull { it.obj }

    /** `GET /flow/:id`: null if there is no such flow. */
    fun getFlow(flows: KgArray, id: String): KgObject? {
        val all = nodes(flows)
        val tabs = all.filter { it.str("type") == "tab" }.associateBy { it.str("id") }
        val subflowIds = all.filter { it.str("type") == "subflow" }.mapNotNull { it.str("id") }.toSet()
        val result = KgObject()
        result["id"] = KgString(id)
        if (id == GLOBAL) {
            val configs = all.filter { n ->
                n.str("type") !in CONTAINER_TYPES && !n.isPositioned() &&
                    n.str("z").let { it == null || (it !in tabs && it !in subflowIds) }
            }.map { config ->
                val configId = config.str("id")
                val users = all.filter { n ->
                    n.str("type") !in CONTAINER_TYPES && n.keys().any { k ->
                        k !in USER_SCAN_EXCLUDED && (n[k] as? KgString)?.value == configId
                    }
                }
                clean(config).apply { this["_users"] = KgArray(users.mapTo(mutableListOf()) { it["id"] }) }
            }
            if (configs.isNotEmpty()) result["configs"] = KgArray(configs.toMutableList())
            val subflows = all.filter { it.str("type") == "subflow" }.map { sf -> subflow(sf, all) }
            if (subflows.isNotEmpty()) result["subflows"] = KgArray(subflows.toMutableList())
            return result
        }
        val tab = tabs[id] ?: return null
        tab.str("label")?.takeIf { it.isNotEmpty() }?.let { result["label"] = KgString(it) }
        for (key in listOf("disabled", "info", "env")) if (tab.containsKey(key)) result[key] = tab[key].deepClone()
        val members = all.filter { it.str("z") == id }
        val groups = members.filter { it.str("type") == "group" }
        val positioned = members.filter { it.str("type") !in CONTAINER_TYPES && it.isPositioned() }
        result["nodes"] = KgArray(
            (
                groups.map { clean(it) } + positioned.map { n ->
                    positionedNode(n).apply { if (str("type") == "link out") remove("wires") }
                }
                ).toMutableList()
        )
        val configs = members.filter { it.str("type") !in CONTAINER_TYPES && !it.isPositioned() }.map { clean(it) }
        if (configs.isNotEmpty()) result["configs"] = KgArray(configs.toMutableList())
        return result
    }

    private fun subflow(sf: KgObject, all: List<KgObject>): KgObject {
        val id = sf.str("id")
        val result = clean(sf)
        val members = all.filter { it.str("z") == id }
        // parseConfig adds `configs`, then `nodes` to the subflow (key order of the answer)
        result["configs"] =
            KgArray(
                members.filter {
                    it.str("type") !in CONTAINER_TYPES && !it.isPositioned()
                }.mapTo(mutableListOf()) { clean(it) }
            )
        val nodes = members.filter { it.str("type") !in CONTAINER_TYPES && it.isPositioned() }.map(::positionedNode) +
            members.filter { it.str("type") == "group" }.map(::clean)
        result["nodes"] = KgArray(nodes.toMutableList())
        return result
    }

    /** A positioned node as parseConfig leaves it: a subflow instance gets `subflow: <subflow id>`. */
    private fun positionedNode(node: KgObject) = clean(node).apply {
        str("type")?.takeIf { it.startsWith(SUBFLOW_PREFIX) && it.length > SUBFLOW_PREFIX.length }?.let {
            this["subflow"] = KgString(it.removePrefix(SUBFLOW_PREFIX))
        }
    }

    private fun clean(node: KgObject) = (node.deepClone() as KgObject).apply { remove("credentials") }

    /** `POST /flow`: returns the new configuration; [newId] is the generated flow id. */
    fun addFlow(flows: KgArray, flow: KgObject, newId: String): KgArray {
        if (!flow.containsKey("nodes")) throw IllegalArgumentException("missing nodes property")
        val existing = nodes(flows).mapNotNull { it.str("id") }.toSet()
        val added = mutableListOf<KgValue>(tabNode(flow, newId))
        for (key in listOf("nodes", "configs")) {
            for (node in (flow[key] as? KgArray)?.items.orEmpty()) {
                val n = node.obj ?: continue
                if (n.str("id") in existing) throw IllegalArgumentException("duplicate id")
                val type = n.str("type")
                if (type == "tab" || type == "subflow") throw IllegalArgumentException("invalid node type: $type")
                n["z"] = KgString(newId)
                added += n
            }
        }
        return KgArray((flows.deepClone() as KgArray).items.apply { addAll(added) })
    }

    /** `PUT /flow/:id`: returns the new configuration, or null if there is no such flow. */
    fun updateFlow(flows: KgArray, id: String, flow: KgObject): KgArray? {
        val all = (flows.deepClone() as KgArray).items.mapNotNull { it.obj }
        val tabIds = all.filter { it.str("type") == "tab" }.mapNotNull { it.str("id") }.toSet()
        if (id != GLOBAL && id !in tabIds) return null
        val kept: List<KgObject>
        val added = mutableListOf<KgObject>()
        if (id == GLOBAL) {
            kept = all.filter { it.str("type") == "tab" || it.str("z") in tabIds }
            added += (flow["configs"] as? KgArray)?.items.orEmpty().mapNotNull { it.obj }
            for (sf in (flow["subflows"] as? KgArray)?.items.orEmpty().mapNotNull { it.obj }) {
                added += (sf["nodes"] as? KgArray)?.items.orEmpty().mapNotNull { it.obj }
                added += (sf["configs"] as? KgArray)?.items.orEmpty().mapNotNull { it.obj }
                sf.remove("nodes")
                sf.remove("configs")
                added += sf
            }
        } else {
            kept = all.filter { it.str("z") != id && it.str("id") != id }
            added +=
                tabNode(flow, id).apply {
                    if (flow.containsKey("credentials")) this["credentials"] = flow["credentials"]
                }
            for (key in listOf("nodes", "configs")) {
                (flow[key] as? KgArray)?.items.orEmpty().mapNotNull { it.obj }.forEach {
                    it["z"] = KgString(id)
                    added += it
                }
            }
        }
        return KgArray((kept + added).toMutableList())
    }

    /** `DELETE /flow/:id`: returns the new configuration, or null if there is no such flow. */
    fun removeFlow(flows: KgArray, id: String): KgArray? {
        if (id == GLOBAL) throw IllegalArgumentException("not allowed to remove global")
        val all = nodes(flows)
        if (all.none { it.str("type") == "tab" && it.str("id") == id }) return null
        return KgArray(all.filter { it.str("z") != id && it.str("id") != id }.mapTo(mutableListOf()) { it.deepClone() })
    }

    private fun tabNode(flow: KgObject, id: String) = KgObject().apply {
        this["type"] = KgString("tab")
        this["label"] = flow["label"]
        this["id"] = KgString(id)
        for (key in listOf("info", "disabled", "env")) if (flow.containsKey(key)) this[key] = flow[key]
    }

    private val CONTAINER_TYPES = setOf("tab", "subflow", "group")
    private val USER_SCAN_EXCLUDED = setOf("id", "wires", "type", "_users")
}
