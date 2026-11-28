package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.LinkTargets

/**
 * Port of Node-RED `linkcallTargets` (runtime/lib/nodes/index.js). [getTargetNode] is the dynamic mode lookup
 * (id, then name); static `link call` mode resolves by id itself (`LinkCallNode`).
 *
 * [isSubflowFlow] tells whether a flow id (a node's `z`) is a subflow instance (Node-RED `generateTarget`'s
 * `isSubFlow`); it is evaluated when a node registers. Such targets are skipped by the unique-name fallback.
 */
public class LinkTargetRegistry(
    private val nodes: (String) -> KgNode?,
    private val isSubflowFlow: (String) -> Boolean = { false },
) : LinkTargets {
    private data class Target(val id: String, val name: String, val flowId: String?, val isSubflow: Boolean)

    private val byId = mutableMapOf<String, Target>()
    private val byName = mutableMapOf<String, MutableList<Target>>()

    private fun targetOf(node: KgNode) =
        Target(node.id, node.name ?: node.id, node.z, node.z?.let(isSubflowFlow) ?: false)

    private fun targets(name: String, excludeSubflows: Boolean = false): List<Target> =
        (byName[name] ?: emptyList<Target>()).filter { !excludeSubflows || !it.isSubflow }

    private fun target(name: String, flowId: String?): Target? {
        var possible = targets(name)
        if (possible.isNotEmpty() && flowId != null) possible = possible.filter { it.flowId == flowId }
        return possible.singleOrNull()
    }

    override fun register(node: KgNode) {
        require(node.type == "link in") { "linkcallTargets: node must be a 'link in' node" }
        val t = targetOf(node)
        val existing = target(t.name, t.flowId)
        if (existing == null || existing.id != t.id) byName.getOrPut(t.name) { mutableListOf() } += t
        byId[t.id] = t
    }

    override fun remove(node: KgNode) {
        if (node.type != "link in") return
        val t = targetOf(node)
        byName[t.name]?.let { list ->
            list.removeAll { it.id == t.id }
            if (list.isEmpty()) byName.remove(t.name)
        }
        byId.remove(t.id)
    }

    override fun getTargetNode(source: KgNode, target: String): KgNode {
        var found: KgNode? = if (byId.containsKey(target)) nodes(target) else null
        if (target.isNotEmpty() && found == null) {
            var cached = target(target, source.z)
            if (cached == null) {
                val possible = targets(target, excludeSubflows = true)
                if (possible.size == 1) {
                    cached = possible[0]
                } else if (possible.size > 1) {
                    throw IllegalStateException("Multiple link-in nodes named '$target' found")
                }
            }
            if (cached != null) found = nodes(cached.id)
        }
        if (found != null && found.type == "link in") return found
        throw IllegalStateException("target link-in node '$target' not found")
    }

    /** Forgets all targets. */
    public fun clear() {
        byId.clear()
        byName.clear()
    }
}
