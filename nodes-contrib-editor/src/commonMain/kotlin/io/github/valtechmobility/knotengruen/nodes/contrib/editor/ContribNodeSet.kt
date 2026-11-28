package io.github.valtechmobility.knotengruen.nodes.contrib.editor

import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.CounterNode
import io.github.valtechmobility.knotengruen.nodes.contrib.ThrottleNode

/**
 * Editor side of [ContribNodes] (which holds the node behaviour; D48) for admin hosts (R-CONTRIB-1): each set is
 * served to the Node-RED editor like the node set of the original npm package — module [module] in version
 * [version], set [name] (the key in the package's `node-red.nodes`), the package's unchanged editor [html] (node
 * definition and en-US help) and its [icons] (served at `/icons/<module>/<icon>`). [files] are further static editor
 * files by path below the admin root. The files are taken unchanged from the packages' npm tarballs and bundled as
 * [EditorFiles] below `<module>/` (`fromNpm`).
 * Neither this module nor the runtime depends on the admin modules (D15): admin-embed turns these into its
 * `EditorNodeSet`.
 */
public class ContribNodeSet private constructor(
    /** npm package name. */
    public val module: String,
    /** Package version the node set is ported from. */
    public val version: String,
    /** Node set name within [module]. */
    public val name: String,
    /** Node types of the set. */
    public val types: List<String>,
    /** Bundled HTML file (path in [EditorFiles.ALL]). */
    private val htmlPath: String,
    /** Icons by file name. */
    public val icons: Map<String, EditorFiles.File>,
    /** Static editor files by path below the admin root (empty for both packages; kept for packages that ship some). */
    public val files: Map<String, EditorFiles.File> = emptyMap(),
) {
    /** Node definitions and en-US help, unchanged from the package. */
    public val html: String by lazy { EditorFiles.ALL.getValue(htmlPath).bytes().decodeToString() }

    /** Node set id (`NodeType.nodeSet`). */
    public val id: String get() = "$module/$name"

    public companion object {
        /** npm module of [THROTTLE]. */
        public const val THROTTLE_MODULE: String = ContribNodes.THROTTLE_MODULE

        /** Node set id of `throttle`. */
        public const val THROTTLE_ID: String = ContribNodes.THROTTLE_ID

        /** npm module of [COUNTER]. */
        public const val COUNTER_MODULE: String = ContribNodes.COUNTER_MODULE

        /** Node set id of `counter`. */
        public const val COUNTER_ID: String = ContribNodes.COUNTER_ID

        /** `node-red-contrib-throttle` 0.1.7. */
        public val THROTTLE: ContribNodeSet =
            packageSet(THROTTLE_MODULE, ContribNodes.THROTTLE_VERSION, ThrottleNode.TYPE)

        /** `node-red-contrib-counter` 0.1.6. */
        public val COUNTER: ContribNodeSet = packageSet(COUNTER_MODULE, ContribNodes.COUNTER_VERSION, CounterNode.TYPE)

        /** All sets of [ContribNodes]. */
        public val ALL: List<ContribNodeSet> = listOf(THROTTLE, COUNTER)

        /** The sets of which at least one type is among [types] (e.g. the registered types of a runtime). */
        public fun forTypes(types: List<NodeType>): List<ContribNodeSet> =
            ALL.filter { set -> types.any { it.nodeSet == set.id } }

        /** A package with one set [type] (`<type>.html`, `icons/<type>.png`), as both ported packages are laid out. */
        private fun packageSet(module: String, version: String, type: String): ContribNodeSet {
            val icon = "$type.png"
            return ContribNodeSet(
                module,
                version,
                type,
                listOf(type),
                "$module/$type.html",
                mapOf(icon to EditorFiles.ALL.getValue("$module/icons/$icon"))
            )
        }
    }
}
