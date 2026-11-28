package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType

/** Registered node types by type name (Node-RED `RED.nodes.registerType`). */
public class NodeRegistry {
    private val types = LinkedHashMap<String, NodeType>()

    public fun register(type: NodeType) {
        types[type.type] = type
    }

    public fun registerAll(types: Iterable<NodeType>): Unit = types.forEach { register(it) }

    public fun registerModule(module: NodeModule): Unit = registerAll(module.types)

    public operator fun get(type: String): NodeType? = types[type]

    public operator fun contains(type: String): Boolean = types.containsKey(type)

    public fun all(): List<NodeType> = types.values.toList()

    public fun clear(): Unit = types.clear()
}
