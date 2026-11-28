package io.github.valtechmobility.knotengruen.core.runtime.messages

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Independent re-implementation (for the tests) of what the build ships in the core catalogs: the texts Node-RED's
 * runtime code refers to plus the texts our Kotlin runtime and node code refers to.
 */
internal object KeyScan {
    const val NODES = "tools/reference/node_modules/@node-red/nodes"
    const val RUNTIME = "tools/reference/node_modules/@node-red/runtime"

    /** Upstream catalog files per namespace. */
    val upstreamFiles: Map<String, String> = mapOf(
        "node-red" to "$NODES/locales/en-US/messages.json",
        "runtime" to "$RUNTIME/locales/en-US/runtime.json"
    )

    /**
     * Modules whose main code runs in a runtime (or admin) app with the default catalogs; their Kotlin code is
     * scanned for core keys. Editor modules carry no runtime texts (D48).
     */
    val kotlinModules: List<String> = listOf(
        "core-model", "core-runtime", "runtime-embed", "runtime-embed-testing", "admin-api", "admin-embed",
        "nodes-common", "nodes-function", "nodes-sequence", "nodes-network", "nodes-host", "nodes-extra",
        "nodes-contrib"
    )

    /**
     * Key prefixes our Kotlin translation helpers put in front of the literal they get (namespace to prefixes):
     * `red.t("…")` (node-red), `runtimeMessage("…")` (runtime), `ContextManager.t("…")` (`runtime:context.`),
     * `LocalFileSystemContextStore.t("…")` (`runtime:context.localfilesystem.`).
     */
    private val helperPrefixes: Map<String, List<String>> = mapOf(
        "node-red" to listOf(""),
        "runtime" to listOf("", "context.", "context.localfilesystem.")
    )

    /**
     * Keys in Kotlin literals that the runtime never translates: node status texts, which Node-RED (and we) send to
     * the editor untranslated (`node.status({text: "httpin.status.requesting"})`); the editor translates them.
     */
    private val editorTranslated: Set<String> = setOf("node-red:httpin.status.requesting")

    /** The leaves (`a.b.c` to value) of a catalog. */
    fun leaves(catalog: KgValue, prefix: String = ""): Map<String, KgValue> {
        val out = LinkedHashMap<String, KgValue>()
        (catalog as KgObject).entries().forEach { (key, value) ->
            if (value is KgObject) out += leaves(value, "$prefix$key.") else out["$prefix$key"] = value
        }
        return out
    }

    /** Same JSON value (texts are strings; `inject.days` is an array). */
    fun same(a: KgValue?, b: KgValue?): Boolean = a != null && b != null && KgJson.stringify(a) == KgJson.stringify(b)

    fun upstream(namespace: String): Map<String, KgValue> =
        leaves(KgJson.parse(RepoPaths.readText(upstreamFiles.getValue(namespace))))

    /** Files below the repository directory [relative] whose name matches [accept] (recursive). */
    fun files(relative: String, accept: (String) -> Boolean): List<String> {
        val out = mutableListOf<String>()
        fun walk(path: Path, rel: String) {
            val meta = SystemFileSystem.metadataOrNull(path) ?: return
            if (meta.isDirectory) {
                SystemFileSystem.list(path).sortedBy { it.name }.forEach { walk(it, "$rel/${it.name}") }
            } else if (accept(rel)) {
                out += rel
            }
        }
        walk(Path(RepoPaths.resolve(relative)), relative)
        return out
    }

    /** `<module>/src/<main source set>/**/*.kt` of [kotlinModules]. */
    fun kotlinMainSources(): List<String> = kotlinModules.flatMap { module ->
        SystemFileSystem.list(Path(RepoPaths.resolve("$module/src"))).map { it.name }
            .filter { it.endsWith("Main") }
            .flatMap { files("$module/src/$it") { path -> path.endsWith(".kt") } }
    }

    /**
     * Modules with main Kotlin code except editor (`-editor`), catalog (`-messages`), test and sample modules: each
     * must be in [kotlinModules] (or in [notRuntime] with a reason).
     */
    fun runtimeModuleCandidates(): List<String> = SystemFileSystem.list(Path(RepoPaths.root)).map { it.name }.sorted()
        .filter {
            SystemFileSystem.metadataOrNull(Path(RepoPaths.resolve("$it/src/commonMain")))?.isDirectory
                ?: false
        }
        .filter { !it.endsWith("-editor") && !it.endsWith("-messages") && it !in notRuntime }

    /** Modules not scanned: test infrastructure and the Mustache engine (no translation). */
    private val notRuntime = setOf("testkit", "mustache", "conformance-tests", "acceptance-tests")

    private val translationCall =
        Regex("""(?<!fun )(?:\b\w+\.t|\bruntimeMessage|\b\w+\.translate|(?<![\w.])t)\(""")
    private val nodeSetNamespace = Regex("""const val NS = \w+Nodes\.\w+_ID\b""")
    private val ownNamespaceArgument = Regex("""\s*"\${'$'}NS:[^"$\\\n]*"\s*[,)]""")
    private val plainLiteralArgument = Regex("""\s*"[^"$\\\n]*"\s*[,)]""")

    /**
     * Translation calls whose key is not a plain string literal (a variable, constant, template or concatenation):
     * `file: call` with whitespace collapsed, up to the end of the line the argument starts on (plus one line).
     */
    fun dynamicTranslationCalls(sources: List<String>): List<String> = sources.flatMap { file ->
        val text = RepoPaths.readText(file)
        // `"$NS:…"` with `NS` = the node set id (`<Family>Nodes.<…>_ID`): the module's own catalog, not a core one
        val ownNamespace = nodeSetNamespace.containsMatchIn(text)
        translationCall.findAll(text).mapNotNull { m ->
            val rest = text.substring(m.range.last + 1)
            if (plainLiteralArgument.matchesAt(rest, 0)) return@mapNotNull null
            if (ownNamespace && ownNamespaceArgument.matchesAt(rest, 0)) return@mapNotNull null
            val lines = rest.lines()
            val argument = if (lines.first().isBlank()) lines.take(4) else lines.take(1)
            "$file: " + (m.value + argument.joinToString(" ")).replace(Regex("\\s+"), " ").trim()
        }.toList()
    }

    private val stringLiteral = Regex("\"((?:[^\"\\\\\\n]|\\\\.)*)\"")
    private val templateStart = Regex("\\$[{A-Za-z_]")
    private val concatenation = Regex("""\s*\+""")

    /**
     * Keys of the upstream catalogs (namespace to keys) that a Kotlin string literal names: the literal (after an
     * optional `node-red:` / `runtime:` namespace) behind one of the helper prefixes is a catalog text; for a string
     * template or a literal followed by `+`, its constant part (if it contains a `.`) is the prefix of the texts it
     * can name, which are all required.
     */
    fun kotlinKeys(sources: List<String>, upstream: Map<String, Map<String, KgValue>>): Map<String, Set<String>> {
        val out = upstream.keys.associateWith { mutableSetOf<String>() }
        sources.forEach { file ->
            val text = RepoPaths.readText(file)
            stringLiteral.findAll(text).forEach { m ->
                val literal = m.groupValues[1]
                // `"prefix" + …` names texts by prefix like a template
                val prefixEnd = templateStart.find(literal)?.range?.first
                    ?: literal.length.takeIf { concatenation.matchesAt(text, m.range.last + 1) }
                val template = prefixEnd != null
                val fixed = prefixEnd?.let { literal.substring(0, it) } ?: literal
                val sep = fixed.indexOf(':')
                val explicitNs = if (sep > 0) fixed.substring(0, sep).takeIf { it in upstream } else null
                val path = if (explicitNs != null) fixed.substring(sep + 1) else fixed
                val namespaces = explicitNs?.let { listOf(it) } ?: upstream.keys.toList()
                namespaces.forEach { ns ->
                    val keys = upstream.getValue(ns).keys
                    helperPrefixes.getValue(ns).forEach { prefix ->
                        val candidate = prefix + path
                        if (!template) {
                            if (candidate in keys &&
                                "$ns:$candidate" !in editorTranslated
                            ) {
                                out.getValue(ns) += candidate
                            }
                        } else if ('.' in path) {
                            out.getValue(ns) += keys.filter { it.startsWith(candidate) }
                        }
                    }
                }
            }
        }
        return out
    }

    private val jsCall = Regex("[\\w$]\\._\\(\\s*(['\"])([^'\"]*)\\1\\s*(\\+)?")
    private val jsAnyCall = Regex("[\\w$]\\._\\(")

    /** Node-RED's runtime JavaScript (not editor code): the node implementations and `@node-red/runtime`. */
    fun jsSources(namespace: String): List<String> = when (namespace) {
        // core/common/lib/debug/** is the debug sidebar, loaded by the editor (served under debug/view/)
        "node-red" -> files("$NODES/core") { it.endsWith(".js") && "/core/common/lib/debug/" !in it }

        else -> files("$RUNTIME/lib") { it.endsWith(".js") }
    }

    /** Keys referenced by `<x>._("key")` calls; `"prefix" + …` takes every key with that prefix. */
    fun jsKeys(namespace: String, keys: Set<String>): Set<String> {
        val out = mutableSetOf<String>()
        jsSources(namespace).forEach { file ->
            val text = RepoPaths.readText(file)
            // every `x._(` is a literal call (cross-check of the call regex)
            check(jsAnyCall.findAll(text).count() == jsCall.findAll(text).count()) {
                "$file: translation call without a literal key"
            }
            jsCall.findAll(text).forEach { m ->
                val key = m.groupValues[2].removePrefix("$namespace:")
                if (m.groupValues[3].isNotEmpty()) {
                    out += keys.filter { it.startsWith(key) }
                } else {
                    // i18next plural variants (`key_plural`, v4 `key_other`, …) belong to the key
                    out += keys.filter { it == key || it.startsWith(key + "_") }
                }
            }
        }
        return out
    }
}
