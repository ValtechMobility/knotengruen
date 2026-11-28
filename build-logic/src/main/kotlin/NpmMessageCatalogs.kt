import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileVisitDetails
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

/** Which texts of an npm package's catalog a runtime needs, see [ExtractNpmMessageCatalog]. */
class NpmCatalogSpec {
    internal val includes = mutableListOf<String>()
    internal val excludes = mutableListOf<String>()
    internal val extraKeys = mutableListOf<String>()

    /** Ant-style patterns (relative to the package root) of the runtime code whose `x._("key")` calls are scanned. */
    fun keysFrom(vararg patterns: String) {
        includes += patterns
    }

    /** Patterns excluded from [keysFrom], e.g. editor scripts that live next to the runtime code. */
    fun exclude(vararg patterns: String) {
        excludes += patterns
    }

    /** Texts our code needs that the package's runtime code does not refer to (give the reason at the call). */
    fun extraKeys(vararg keys: String) {
        extraKeys += keys
    }
}

/**
 * Writes `<namespace>.json` with the texts of the i18next [catalog] (path in an npm package tarball) that the package's
 * runtime code can emit (D48: editor-only texts are not part of a runtime app). A text is taken if
 *  - a `<x>._("key")` call (`RED._`, `log._`, `i18n._`, …; key optionally prefixed with `<namespace>:`) in the
 *    scanned files names it, or its i18next plural variants (`key_plural`, `key_other`, …);
 *  - a `<x>._("prefix" + …)` call builds it from that prefix;
 *  - it is one of [extraKeys].
 * A translation call without a literal key fails the build (the rule cannot see it; list its keys in [extraKeys]).
 * A key of another namespace fails too. Texts keep upstream's order and values; the tarball must match the npm
 * [integrity].
 */
@CacheableTask
abstract class ExtractNpmMessageCatalog : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val tarball: ConfigurableFileCollection

    @get:Input
    abstract val integrity: Property<String>

    /** Catalog file relative to the package root, e.g. `locales/en-US/messages.json`. */
    @get:Input
    abstract val catalog: Property<String>

    @get:Input
    abstract val namespace: Property<String>

    @get:Input
    abstract val includes: ListProperty<String>

    @get:Input
    abstract val excludes: ListProperty<String>

    @get:Input
    abstract val extraKeys: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @TaskAction
    fun extract() {
        val file = tarball.singleFile
        ExtractNpmEditorFiles.verifyIntegrity(file.readBytes(), integrity.get(), file.name)
        val ns = namespace.get()
        val tree = archives.tarTree(file)
        var catalogText: String? = null
        val catalogPath = "package/" + catalog.get()
        tree.matching { include(catalogPath) }.visit {
            if (!isDirectory) catalogText = readText()
        }
        val json = catalogText ?: throw GradleException("${file.name}: no ${catalog.get()}")

        @Suppress("UNCHECKED_CAST")
        val content = JsonSlurper().parseText(json) as Map<String, Any?>
        val texts = leaves(content)
        val sources = mutableMapOf<String, String>()
        val scanned = includes.get()
        val skipped = excludes.get()
        tree.matching {
            scanned.forEach { include("package/$it") }
            skipped.forEach { exclude("package/$it") }
        }.visit { if (!isDirectory) sources[path] = readText() }
        if (sources.isEmpty()) throw GradleException("${file.name}: no files match $scanned")

        val missing = mutableListOf<String>()
        val selected = selectKeys(ns, texts, sources, missing)
        // upstream refers to a few keys its catalog lacks (Node-RED shows the key); listed for version bumps
        if (missing.isNotEmpty()) logger.info("$ns: referenced keys without a text: $missing")
        val unknown = extraKeys.get().filter { it !in texts }
        if (unknown.isNotEmpty()) throw GradleException("${file.name}: extraKeys not in ${catalog.get()}: $unknown")
        selected += extraKeys.get()
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val target = out.resolve("$ns.json")
        target.parentFile.mkdirs()
        target.writeText(toJson(trim(content, selected, "")))
        logger.info("$ns: ${selected.size} of ${texts.size} texts from ${sources.size} files of ${file.name}")
    }

    private fun FileVisitDetails.readText(): String = open().use { it.readBytes().toString(Charsets.UTF_8) }

    companion object {
        private val call = Regex("""[\w$]\._\(\s*(['"])([^'"]*)\1\s*(\+)?""")
        private val anyCall = Regex("""[\w$]\._\(""")

        /** The keys of [texts] that the [sources] (path to JavaScript) refer to, see [ExtractNpmMessageCatalog]. */
        fun selectKeys(
            namespace: String,
            texts: Set<String>,
            sources: Map<String, String>,
            missing: MutableList<String> = mutableListOf(),
        ): MutableSet<String> {
            val selected = linkedSetOf<String>()
            sources.forEach { (path, source) ->
                val calls = call.findAll(source).toList()
                anyCall.findAll(source).firstOrNull { c -> calls.none { it.range.first == c.range.first } }?.let {
                    val line = source.substring(0, it.range.first).count { c -> c == '\n' } + 1
                    throw GradleException(
                        "$path:$line: translation call without a literal key (list its keys in extraKeys)"
                    )
                }
                calls.forEach { m ->
                    val ref = m.groupValues[2]
                    val sep = ref.indexOf(':')
                    if (sep > 0 && ref.substring(0, sep) != namespace) {
                        throw GradleException("$path: key of another namespace '$ref' (not supported)")
                    }
                    val key = ref.removePrefix("$namespace:")
                    val matched = if (m.groupValues[3].isNotEmpty()) {
                        texts.filter { it.startsWith(key) }
                    } else {
                        texts.filter { it == key || it.startsWith(key + "_") }
                    }
                    if (matched.isEmpty()) missing += "$path: $key"
                    selected += matched
                }
            }
            return selected
        }

        /** `a.b.c` paths of the non-object values. */
        fun leaves(content: Map<String, Any?>, prefix: String = ""): Set<String> = content.flatMapTo(linkedSetOf()) {
            (key, value) ->
            @Suppress("UNCHECKED_CAST")
            if (value is Map<*, *>) leaves(value as Map<String, Any?>, "$prefix$key.") else setOf("$prefix$key")
        }

        private fun trim(content: Map<String, Any?>, keep: Set<String>, prefix: String): Map<String, Any?> {
            val out = linkedMapOf<String, Any?>()
            content.forEach { (key, value) ->
                if (value is Map<*, *>) {
                    @Suppress("UNCHECKED_CAST")
                    val nested = trim(value as Map<String, Any?>, keep, "$prefix$key.")
                    if (nested.isNotEmpty()) out[key] = nested
                } else if ("$prefix$key" in keep) {
                    out[key] = value
                }
            }
            return out
        }

        /** Compact JSON; strings escaped as JSON requires (non-ASCII stays, the catalog generator escapes it). */
        fun toJson(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

        private fun write(b: StringBuilder, value: Any?) {
            when (value) {
                null -> b.append("null")
                is String -> quote(b, value)
                is Number, is Boolean -> b.append(value.toString())
                is Map<*, *> -> {
                    b.append('{')
                    value.entries.forEachIndexed { i, (k, v) ->
                        if (i > 0) b.append(',')
                        quote(b, k.toString())
                        b.append(':')
                        write(b, v)
                    }
                    b.append('}')
                }
                is List<*> -> {
                    b.append('[')
                    value.forEachIndexed { i, v ->
                        if (i > 0) b.append(',')
                        write(b, v)
                    }
                    b.append(']')
                }
                else -> throw GradleException("unexpected JSON value ${value::class}")
            }
        }

        private fun quote(b: StringBuilder, s: String) {
            b.append('"')
            s.forEach { c ->
                when {
                    c == '"' -> b.append("\\\"")
                    c == '\\' -> b.append("\\\\")
                    c == '\n' -> b.append("\\n")
                    c == '\r' -> b.append("\\r")
                    c == '\t' -> b.append("\\t")
                    c < ' ' -> b.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    else -> b.append(c)
                }
            }
            b.append('"')
        }
    }
}
