package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeContext
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.runtime.typed.PropertyScope
import io.github.valtechmobility.knotengruen.core.runtime.typed.TypedInputEvaluator

/** Typed-input evaluation behind [io.github.valtechmobility.knotengruen.core.model.RedUtil.evaluateNodeProperty]. */
public fun interface PropertyEvaluator {
    public suspend fun evaluate(value: KgValue, type: String, node: KgNode, msg: KgObject?): KgValue
}

/**
 * The runtime's [PropertyEvaluator]: [TypedInputEvaluator] with the node as scope. Env vars resolve through the
 * node's [NodeEnv.getSetting] chain (node → group → flow → global-config → process env); for a node that is not
 * active in the runtime ([envOf] gives null) only `NR_NODE_NAME`/`NR_NODE_ID` and [processEnv] are available,
 * like Node-RED's `getSetting` for a node without `_flow`.
 */
internal class RuntimePropertyEvaluator(
    private val typed: TypedInputEvaluator,
    private val processEnv: EnvSource = EnvSource.Empty,
    private val envOf: (KgNode) -> NodeEnv?,
) : PropertyEvaluator {
    override suspend fun evaluate(value: KgValue, type: String, node: KgNode, msg: KgObject?): KgValue =
        typed.evaluate(value, type, NodeScope(node), msg)

    private inner class NodeScope(private val node: KgNode) : PropertyScope {
        override fun getSetting(name: String): KgValue {
            envOf(node)?.let { return it.getSetting(name) }
            return when (name) {
                "NR_NODE_NAME" -> node.nodeName
                "NR_NODE_ID" -> KgString(node.id)
                "NR_NODE_PATH" -> KgUndefined
                else -> processEnv[name]?.let { KgString(it) } ?: KgUndefined
            }
        }

        override val context: NodeContext get() = node.context
    }
}
