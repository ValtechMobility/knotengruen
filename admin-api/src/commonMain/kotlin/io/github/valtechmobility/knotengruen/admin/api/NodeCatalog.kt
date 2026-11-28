package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString

/**
 * The editor side of the node sets: the core sets read from `@node-red/nodes` like Node-RED's registry loader
 * (`@node-red/registry/lib/loader.js`, `registry.js`): one set per `core/<category>/<file>.html`, named after the file
 * without its numeric prefix, filtered to [nodeSets]; followed by the [extraNodeSets] of other modules.
 */
internal class NodeCatalog(
    private val nodes: AssetSource,
    nodeSets: List<String>,
    private val version: String,
    /** Types registered by the runtime per node set; appended to the set's types like `registerNodeConstructor`. */
    private val runtimeTypes: Map<String, List<String>> = emptyMap(),
    extraNodeSets: List<EditorNodeSet> = emptyList(),
) {
    class NodeSet(
        val module: String,
        val version: String,
        val id: String,
        val name: String,
        val types: List<String>,
        /** The HTML without embedded help scripts. */
        val config: String,
        /** Help embedded in the HTML (`data-help-name` scripts) by language. */
        val embeddedHelp: Map<String, String>,
        /** Core sets: `core/<category>/<file>.html` relative locale path (`<category>/<file>.html`). */
        val helpFile: String?,
    )

    val sets: List<NodeSet> = scan(nodeSets.toSet()) + extraNodeSets.map { set ->
        parse(set.module, set.version, set.name, set.html, null, set.types)
    }

    /** Module names in catalog order. */
    val modules: List<String> = sets.map { it.module }.distinct()

    private fun scan(wanted: Set<String>): List<NodeSet> = nodes.list("core").flatMap { category ->
        nodes.list("core/$category").filter { it.endsWith(".html") }.mapNotNull { file ->
            val name = file.removeSuffix(".html").replace(LEADING_NUMBER, "")
            if ("$MODULE/$name" !in wanted) return@mapNotNull null
            val content = nodes.readText("core/$category/$file") ?: return@mapNotNull null
            parse(MODULE, version, name, content, "$category/$file", emptyList())
        }
    }

    private fun parse(
        module: String,
        version: String,
        name: String,
        content: String,
        helpFile: String?,
        declared: List<String>,
    ): NodeSet {
        val id = "$module/$name"
        val htmlTypes = TEMPLATE_NAME.findAll(content).map { it.groupValues[1] }.toList()
        val types = (htmlTypes + declared + runtimeTypes[id].orEmpty()).distinct()
        val main = StringBuilder()
        val help = linkedMapOf<String, String>()
        var index = 0
        for (match in HELP_SCRIPT.findAll(content)) {
            main.append(content, index, match.range.first)
            index = match.range.last + 1
            val lang = HELP_LANG.find(match.value)?.groupValues?.get(1) ?: DEFAULT_LANG
            help[lang] = (help[lang] ?: "") + match.value
        }
        main.append(content, index, content.length)
        return NodeSet(module, version, id, name, types, main.toString(), help, helpFile)
    }

    fun find(id: String): NodeSet? = sets.firstOrNull { it.id == id }

    /** `GET /nodes` (JSON): the node list. */
    fun nodeList(): KgArray = KgArray(sets.mapTo(mutableListOf()) { info(it) })

    /** `GET /nodes/:module/:set` (JSON). */
    fun info(set: NodeSet): KgObject = KgObject().apply {
        this["id"] = KgString(set.id)
        this["name"] = KgString(set.name)
        this["types"] = KgArray(set.types.mapTo(mutableListOf()) { KgString(it) })
        this["enabled"] = KgBool(true)
        this["local"] = KgBool(false)
        this["user"] = KgBool(false)
        this["module"] = KgString(set.module)
        this["version"] = KgString(set.version)
    }

    /** `GET /nodes/:module` (JSON), or null for an unknown module. */
    fun moduleInfo(module: String): KgObject? {
        val moduleSets = sets.filter { it.module == module }.takeIf { it.isNotEmpty() } ?: return null
        return KgObject().apply {
            this["name"] = KgString(module)
            this["version"] = KgString(moduleSets.first().version)
            // registry getModuleInfo: `local`/`user` of the module config, which the core module does not have
            if (module != MODULE) {
                this["local"] = KgBool(false)
                this["user"] = KgBool(false)
            }
            this["nodes"] = KgArray(moduleSets.mapTo(mutableListOf()) { info(it) })
            this["plugins"] = KgArray()
        }
    }

    /** `GET /nodes` (HTML): all node configs with help in [lang]. */
    fun allConfigs(lang: String): String = buildString {
        for (set in sets) {
            append("\n<!-- --- [red-module:").append(set.id).append("] --- -->\n")
            append(set.config)
            append(help(set, lang) ?: "")
        }
    }

    /** `GET /nodes/:module/:set` (HTML). */
    fun config(set: NodeSet, lang: String): String =
        "<!-- --- [red-module:${set.id}] --- -->\n" + set.config + (help(set, lang) ?: "null")

    /** Node-RED `loader.getNodeHelp`: embedded help, locale file, `ll` of `ll-CC`, then the default language. */
    private fun help(set: NodeSet, lang: String): String? = set.embeddedHelp[lang]
        ?: readHelp(set, lang)
        ?: lang.split("-").takeIf { it.size == 2 }?.let { readHelp(set, it[0]) }
        ?: if (lang == DEFAULT_LANG) null else help(set, DEFAULT_LANG)

    private fun readHelp(set: NodeSet, lang: String): String? {
        val helpFile = set.helpFile ?: return null
        return AssetPaths.join(listOf("locales", lang) + helpFile.split("/"))?.let { nodes.readText(it) }
    }

    companion object {
        const val MODULE = "node-red"
        const val DEFAULT_LANG = "en-US"
        private val LEADING_NUMBER = Regex("^\\d+-")
        private val TEMPLATE_NAME =
            Regex("<script (?:[^>]*)data-template-name\\s*=\\s*['\"]([^'\"]*)['\"]", RegexOption.IGNORE_CASE)
        private val HELP_SCRIPT = Regex("<script[^>]* data-help-name=[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
        private val HELP_LANG = Regex("^<script[^>]* data-lang\\s*=\\s*['\"](.+?)['\"]", RegexOption.IGNORE_CASE)
    }
}
