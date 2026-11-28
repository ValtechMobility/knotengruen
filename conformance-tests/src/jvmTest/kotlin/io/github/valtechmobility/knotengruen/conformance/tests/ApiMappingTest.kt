package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `docs/reference/api-mapping.md` lists every public Node-RED 5.0.8 API item the reference sources define, so a
 * missing counterpart is a documented "missing", never a silent gap. The inventories are read from the reference
 * packages (`tools/reference/node_modules`): a new or renamed item there (after an upstream bump) fails this test
 * until the document has a row for it; a row for an item the reference no longer has fails as stale.
 *
 * A table follows the marker `<!-- api-area: <id> -->`; the backticked tokens of the first column name the items, the
 * column headed "Status" holds `same`, `renamed`, `differs` or `missing`. That every link of the page resolves is
 * checked for all Markdown files by [MarkdownLinksTest].
 */
class ApiMappingTest {
    private val doc = RepoPaths.readText("docs/reference/api-mapping.md")
    private val docLines = doc.lines()

    private fun ref(path: String) = RepoPaths.readText("tools/reference/node_modules/$path")

    private fun redPackage(path: String) = ref("@node-red/$path")

    // ---- inventories read from the reference sources ---------------------------------------------------------

    /** Object keys (4-space indentation) of the block that starts at the line matching [start] and ends at `}`. */
    private fun keysOfBlock(text: String, start: Regex, indent: Int = 4): List<String> {
        val lines = text.lines()
        val from = lines.indexOfFirst { start.containsMatchIn(it) }
        check(from >= 0) { "block $start not found" }
        val body = lines.drop(from + 1).takeWhile { !it.startsWith("}") }
        val key = Regex("^ {$indent}(?:get )?\"?([A-Za-z_]\\w*)\"?\\s*(?::|\\(|,|$)")
        return body.mapNotNull { key.find(it)?.groupValues?.get(1) }
    }

    private fun prefixed(prefix: String, names: Collection<String>) = names.map { "$prefix.$it" }

    private val redEmbedding: List<String> by lazy {
        prefixed("RED", keysOfBlock(ref("node-red/lib/red.js"), Regex("^module\\.exports = \\{")))
    }

    private val nodeApiSource: String by lazy {
        redPackage("registry/lib/util.js").substringAfter("function createNodeApi")
    }

    private fun nestedFunctions(block: String): List<String> {
        val start = nodeApiSource.indexOf("\n        $block: {")
        check(start >= 0) { "createNodeApi block $block not found" }
        val body = nodeApiSource.substring(start + 1).lines().drop(1).takeWhile { !it.startsWith("        }") }
        return body.mapNotNull { Regex("^ {12}(\\w+): function").find(it)?.groupValues?.get(1) }
    }

    private val nodeApi: List<String> by lazy {
        val top = Regex("^ {8}(\\w+):", RegexOption.MULTILINE).findAll(
            nodeApiSource.substringBefore(
                "\n    copyObjectProperties"
            ).substringAfter("var red = {").substringBefore("\n    }\n")
        ).map { it.groupValues[1] }.toList()
        val assigned = Regex("^ {4}red(?:\\.(\\w+)|\\[\"(\\w+)\"]) = ", RegexOption.MULTILINE)
            .findAll(nodeApiSource).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        val copied = Regex("red\\.nodes,\\[([^\\]]*)]").find(nodeApiSource)!!.groupValues[1]
            .split(',').map { it.trim().trim('"') }
        val nodes = copied + Regex("^ {4}red\\.nodes\\.(\\w+) = ", RegexOption.MULTILINE)
            .findAll(nodeApiSource).map { it.groupValues[1] }.toList()
        prefixed(
            "RED",
            top + assigned
        ) + prefixed("RED.nodes", nodes) + prefixed("RED.comms", nestedFunctions("comms")) +
            prefixed("RED.plugins", nestedFunctions("plugins")) + prefixed("RED.library", nestedFunctions("library"))
    }

    private val nodeInstance: List<String> by lazy {
        val source = redPackage("runtime/lib/nodes/Node.js")
        val methods = Regex("^Node\\.prototype\\.([a-z]\\w*) = ", RegexOption.MULTILINE)
            .findAll(source).map { it.groupValues[1] }.toList()
        val constructor = source.substringAfter("\nfunction Node(n) {").substringBefore("\n}\n")
        val fields = Regex("^ {4,8}this\\.([a-z]\\w*) = ", RegexOption.MULTILINE)
            .findAll(constructor).map { it.groupValues[1] }.toList()
        prefixed("node", (fields + methods).distinct())
    }

    private val util: List<String> by lazy {
        prefixed("RED.util", keysOfBlock(redPackage("util/lib/util.js"), Regex("^module\\.exports = \\{")))
    }

    private val log: List<String> by lazy {
        prefixed("RED.log", keysOfBlock(redPackage("util/lib/log.js"), Regex("^var log = module\\.exports = \\{")))
    }

    private val events: List<String> by lazy {
        val source = redPackage("util/lib/events.js")
        val names = Regex("^events\\.(\\w+) = ", RegexOption.MULTILINE).findAll(source).map { it.groupValues[1] } +
            Regex("@name (\\w+)").findAll(source).map { it.groupValues[1] }
        prefixed("RED.events", names.distinct().toList())
    }

    private val hooks: List<String> by lazy {
        val source = redPackage("util/lib/hooks.js")
        val ids = Regex("\"(\\w+)\"").findAll(source.substringAfter("VALID_HOOKS = [").substringBefore("]"))
            .map { it.groupValues[1] }.toList()
        val api = Regex("^ {4}(\\w+),?$", RegexOption.MULTILINE)
            .findAll(source.substringAfter("\nmodule.exports = {")).map { it.groupValues[1] }.toList()
        prefixed("RED.hooks", api) + ids
    }

    private val settingsApi: List<String> by lazy {
        val keys = keysOfBlock(redPackage("runtime/lib/settings.js"), Regex("^var persistentSettings = \\{"))
        // createNodeApi copies all but these (registry/lib/util.js)
        val hidden = Regex("runtime\\.settings,red\\.settings,null,\\[([^\\]]*)]").find(nodeApiSource)!!.groupValues[1]
            .split(',').map { it.trim().trim('"') }
        prefixed("RED.settings", keys - hidden.toSet())
    }

    private val runtimeTop: List<String> by lazy {
        prefixed("RED.runtime", keysOfBlock(redPackage("runtime/lib/index.js"), Regex("^module\\.exports = \\{")))
    }

    private fun runtimeApi(name: String): List<String> {
        val keys = redPackage("runtime/lib/api/$name.js").lines().let { lines ->
            val from = lines.indexOfFirst { it.contains("module.exports = {") }
            lines.drop(from + 1).takeWhile { !it.startsWith("}") }
        }.mapNotNull { Regex("^ {4}(\\w+):").find(it)?.groupValues?.get(1) }
        // `init` is wiring between the runtime's own parts, not part of the API
        return prefixed("RED.runtime.$name", keys - "init")
    }

    private val runtimeApis: List<String> by lazy {
        listOf("flows", "nodes", "settings", "library", "context", "plugins", "comms", "diagnostics", "projects")
            .flatMap { runtimeApi(it) }
    }

    private val storagePlugin: List<String> by lazy {
        prefixed(
            "storage",
            keysOfBlock(redPackage("runtime/lib/storage/localfilesystem/index.js"), Regex("^var localfilesystem = \\{"))
        )
    }

    private val contextStore: List<String> by lazy {
        val names = listOf("memory", "localfilesystem").flatMap { file ->
            Regex("^\\w+\\.prototype\\.([a-z]\\w*) = ", RegexOption.MULTILINE)
                .findAll(redPackage("runtime/lib/nodes/context/$file.js")).map { it.groupValues[1] }.toList()
        }
        prefixed("store", names.distinct())
    }

    private val settingsKeys: List<String> by lazy {
        // top-level entries of the sample settings.js, commented out or not
        Regex("^ {4}(?://\\s?)?([a-z]\\w*)\\s*:", RegexOption.MULTILINE)
            .findAll(ref("node-red/settings.js")).map { it.groupValues[1] }.distinct().toList() - sampleOnlyKeys
    }

    /** Keys of the sample file that are not Node-RED settings (a node-red-dashboard example). */
    private val sampleOnlyKeys = setOf("ui")

    /** Settings read by the reference code but not in the sample file; checked to exist in the reference sources. */
    private val extraSettingsKeys = listOf(
        "nodeCloseTimeout", "envVarExcludes", "runtimeSyncDelivery", "runtimeMetricInterval", "httpRequestTimingLog",
        "httpAdminCors", "storageModule", "paletteCategories", "nodesExcludes", "nodesIncludes",
        "webSocketKeepAliveTime", "autoInstallModulesRetry"
    )

    private val routeSources = listOf(
        "@node-red/editor-api/lib/admin/index.js" to "",
        "@node-red/editor-api/lib/index.js" to "",
        "@node-red/editor-api/lib/auth/index.js" to "",
        "@node-red/editor-api/lib/editor/index.js" to "",
        "@node-red/editor-api/lib/editor/projects.js" to "/projects",
        "@node-red/editor-api/lib/editor/sshkeys.js" to "/settings/user/keys"
    )

    /** `METHOD /path` tokens (normalised, see [normalisePath]) of all routes the Admin API registers. */
    private val routes: List<String> by lazy {
        val call = Regex(
            "^\\s*(?:adminApp|editorApp|app)\\.(get|post|put|delete)\\(\\s*(\"[^\"]*\"|'[^']*'|/\\^.*?/)\\s*,",
            RegexOption.MULTILINE
        )
        routeSources.flatMap { (file, mount) ->
            call.findAll(ref(file)).filter { !it.value.trimStart().startsWith("//") }.map { m ->
                val raw = m.groupValues[2]
                val path = if (raw.startsWith("/^")) raw else raw.trim('"', '\'')
                m.groupValues[1].uppercase() + " " + normalisePath(mount, path)
            }.toList()
        }.distinct()
    }

    /** Sub-applications mounted with `use` (all methods below the path), listed once by the doc as `USE /path`. */
    private val mounts = listOf("USE /theme")

    private fun normalisePath(mount: String, path: String): String {
        var p = path
        if (p.startsWith("/^")) {
            p = p.removePrefix("/^").removeSuffix("/").removeSuffix("$").replace("\\/", "/")
            p = p.replace("(?:$|/(.*))", "/*").replace("(.*)", "*")
            p = replaceGroups(p).removeSuffix("/?")
        }
        p = mount + p
        return p.replace(Regex(":\\w+(\\([^)]*\\))?"), ":").replace(Regex("\\{\\w+}"), ":").replace(Regex("/+$"), "")
            .ifEmpty { "/" }
    }

    private fun replaceGroups(s: String): String {
        val out = StringBuilder()
        var depth = 0
        for (c in s) {
            when {
                c == '(' -> {
                    if (depth == 0) out.append(':')
                    depth++
                }

                c == ')' -> depth--

                depth == 0 -> out.append(c)
            }
        }
        return out.toString()
    }

    // ---- the documented tables --------------------------------------------------------------------------------

    private class Area(val id: String, val expected: List<String>, val extra: List<String> = emptyList())

    private val areas: List<Area> by lazy {
        listOf(
            Area("red-embedding", redEmbedding),
            Area("red-node-api", nodeApi),
            Area(
                "node-instance",
                nodeInstance,
                listOf("node.credentials", "node.wires", "node.on(\"input\")", "node.on(\"close\")")
            ),
            Area("util", util),
            Area("log", log),
            Area("events", events, listOf("RED.events.removeListener", "RED.events.off")),
            Area("hooks", hooks),
            Area("settings-api", settingsApi),
            Area("runtime-api", runtimeTop),
            Area("runtime-sub-apis", runtimeApis),
            Area("storage-plugin", storagePlugin),
            Area("context-store", contextStore),
            Area("settings-keys", settingsKeys + extraSettingsKeys),
            Area("admin-routes", routes + mounts, listOf("WS /comms", "GET /debug/view/*", "POST /debug/:id/:state"))
        )
    }

    private fun splitCells(line: String): List<String> =
        line.trim().removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|")).map {
            it.trim().replace("\\|", "|")
        }

    /** The table below the marker of [id]: header cells and body rows (cells). */
    private fun table(id: String): Pair<List<String>, List<List<String>>> {
        val marker = docLines.indexOfFirst { it.trim() == "<!-- api-area: $id -->" }
        assertTrue(marker >= 0, "docs/reference/api-mapping.md has no `<!-- api-area: $id -->` marker")
        val rows = docLines.drop(marker + 1).dropWhile { it.isBlank() }.takeWhile { it.startsWith("|") }
        assertTrue(rows.size > 2, "area $id: no table below the marker")
        return splitCells(rows[0]) to rows.drop(2).map { splitCells(it) }
    }

    private fun tokens(cell: String) = Regex("`([^`]+)`").findAll(cell).map { it.groupValues[1] }.toList()

    private fun documented(area: Area): List<String> = table(area.id).second.flatMap { tokens(it[0]) }

    private fun normaliseToken(area: Area, token: String): String =
        if (area.id == "admin-routes" && token.contains(' ')) {
            val (method, path) = token.split(' ', limit = 2)
            "$method ${normalisePath("", path)}"
        } else {
            token
        }

    @Test
    fun `every inventory is read from the reference sources and not empty`() {
        // guards the extractors against an upstream layout change: a collapsed inventory would pass vacuously
        val minimum = mapOf(
            "red-embedding" to 15, "red-node-api" to 30, "node-instance" to 18, "util" to 15, "log" to 18,
            "events" to 4, "hooks" to 14, "settings-api" to 9, "runtime-api" to 20, "runtime-sub-apis" to 70,
            "storage-plugin" to 10, "context-store" to 7, "settings-keys" to 55, "admin-routes" to 75
        )
        areas.forEach {
            assertTrue(it.expected.size >= minimum.getValue(it.id), "${it.id}: only ${it.expected.size} items")
        }
        assertEquals(minimum.keys, areas.map { it.id }.toSet())
    }

    @Test
    fun `every Node-RED API item has a row in docs api-mapping`() {
        val problems = areas.flatMap { area ->
            val documented = documented(area).map { normaliseToken(area, it) }.toSet()
            area.expected.filter { normaliseToken(area, it) !in documented }.map { "${area.id}: no row for $it" }
        }
        assertEquals(emptyList(), problems, "add the items to docs/reference/api-mapping.md")
    }

    @Test
    fun `rows name no item the reference does not have`() {
        val problems = areas.flatMap { area ->
            val known = (area.expected + area.extra).map { normaliseToken(area, it) }.toSet()
            documented(area).filter { normaliseToken(area, it) !in known }.map { "${area.id}: stale row $it" }
        }
        assertEquals(emptyList(), problems)
    }

    @Test
    fun `every row has a status and the extra settings exist in the reference`() {
        val statuses = setOf("same", "renamed", "differs", "missing")
        val problems = areas.flatMap { area ->
            val (header, rows) = table(area.id)
            val status = header.indexOf("Status")
            if (status < 0) return@flatMap listOf("${area.id}: no Status column")
            rows.mapNotNull { cells ->
                val word = cells.getOrNull(status)?.substringBefore(' ')?.trim()
                if (word in statuses) null else "${area.id}: '${cells[0]}' has status '$word'"
            }
        }
        assertEquals(emptyList(), problems)
        val sources = listOf(
            "runtime/lib",
            "editor-api/lib",
            "registry/lib",
            "util/lib",
            "nodes/core"
        ).joinToString("\n") { dir ->
            File("${RepoPaths.root}/tools/reference/node_modules/@node-red/$dir").walkTopDown()
                .filter { it.isFile && it.extension == "js" }.joinToString("\n") { it.readText() }
        }
        val absent = extraSettingsKeys.filter { !Regex("\\b$it\\b").containsMatchIn(sources) }
        assertEquals(emptyList(), absent, "extraSettingsKeys that no reference source mentions")
    }

    @Test
    fun `no area marker is unknown`() {
        val marked = docLines.mapNotNull {
            Regex("^<!-- api-area: ([\\w-]+) -->$").find(it.trim())?.groupValues?.get(1)
        }
        assertEquals(areas.map { it.id }.toSet(), marked.toSet())
        assertEquals(marked.size, marked.toSet().size, "an area marker appears twice")
    }

    @Test
    fun `README and the user guides link to the mapping`() {
        assertTrue(
            RepoPaths.readText("README.md").contains("docs/reference/api-mapping.md"),
            "README.md does not link it"
        )
        listOf("docs/user/embedding.md", "docs/user/migration.md").forEach {
            assertTrue(RepoPaths.readText(it).contains("api-mapping.md"), "$it does not link it")
        }
    }
}
