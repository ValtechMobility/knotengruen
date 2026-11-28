package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.nodes.contrib.messages.ContribMessages

/**
 * Ports of community node packages (DECISIONS D47), behaviour-identical to the published versions:
 * `throttle` (node-red-contrib-throttle 0.1.7) and `counter` (node-red-contrib-counter 0.1.6). Opt-in:
 * `Knotengruen { nodes(CommonNodes, ContribNodes()) }`; admin hosts serve the editor side from `ContribNodeSet`
 * (nodes-contrib-editor, D48).
 *
 * A class (not an object) so that host options of node types are additive constructor parameters, as in
 * `ExtraNodes`. `throttle` reads `Date.now()` from the runtime's clock (`KnotengruenConfig.clock`, time mode).
 */
public class ContribNodes(
    /**
     * Keep the `counter` node's count in its node context (default store, key `count`) instead of in memory, so it
     * survives restarts with a persistent default store (`localfilesystem`), R-CONTRIB-6. Default false:
     * the package's behaviour.
     */
    public val counterStateInContext: Boolean = false,
) : NodeModule {
    override val types: List<NodeType> = listOf(
        ThrottleNode.type,
        if (counterStateInContext) CounterNode.stateInContextType else CounterNode.type
    )

    /** The catalogs of the packages' texts (nodes-contrib-messages, D48); a getter, see [NodeModule.messages]. */
    override val messages: List<MessageCatalog> get() = ContribMessages.catalogs

    /**
     * Names of the ported packages and their node sets (the i18n namespaces of the catalogs). The editor side (the
     * packages' unchanged HTML, icons and files) is `ContribNodeSet` in the nodes-contrib-editor module (D48).
     */
    public companion object {
        /** npm module of `throttle`. */
        public const val THROTTLE_MODULE: String = "node-red-contrib-throttle"

        /** Ported version of [THROTTLE_MODULE]. */
        public const val THROTTLE_VERSION: String = "0.1.7"

        /** Node set id of `throttle`. */
        public const val THROTTLE_ID: String = "$THROTTLE_MODULE/${ThrottleNode.TYPE}"

        /** npm module of `counter`. */
        public const val COUNTER_MODULE: String = "node-red-contrib-counter"

        /** Ported version of [COUNTER_MODULE]. */
        public const val COUNTER_VERSION: String = "0.1.6"

        /** Node set id of `counter`. */
        public const val COUNTER_ID: String = "$COUNTER_MODULE/${CounterNode.TYPE}"
    }
}
