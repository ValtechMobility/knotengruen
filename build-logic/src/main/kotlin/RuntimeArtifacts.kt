import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

// D48: runtime artifacts (jars, AARs, klibs, the knotengruen-runtime npm tarball, a headless app APK)
// contain no editor content. Editor content lives in nodes-<family>-editor modules and the admin artifacts.

/** Name of the per-module check task (wired into `check`) and of the root aggregate. */
const val RUNTIME_ARTIFACTS_CHECK: String = "runtimeArtifactsCheck"

/**
 * Modules applying knotengruen.kmp-library whose artifacts may contain editor content (admin side, D15/D48) or that are
 * test-only. Every other library module is a runtime module and is checked (deny by default); `*-editor` modules are
 * exempt by name.
 */
val EDITOR_OR_TEST_MODULES: Set<String> = setOf("admin-api", "admin-embed", "testkit", "conformance-tests")

/** Whether [project] is exempt from the runtime artifact check (see [EDITOR_OR_TEST_MODULES]). */
fun isEditorOrTestModule(project: Project): Boolean =
    project.name in EDITOR_OR_TEST_MODULES || project.name.endsWith("-editor")

/**
 * Scans archives for editor content: entries that are editor files (by extension or below an `editor/` directory)
 * and entry contents with editor markers, plain or Base64-encoded (knotengruen.editor-assets embeds files as Base64).
 * Nested archives (an AAR's classes.jar) are scanned recursively; `.tgz` (npm tarballs) via a minimal ustar reader.
 */
object EditorContentScanner {
    /** Markers of node editor content (HTML templates, help, editor scripts). */
    val MARKERS: List<String> = listOf(
        "data-template-name",
        "data-help-name",
        "<script type=\"text/html\"",
        "RED.nodes.registerType(",
        "RED.editor",
        "editableList",
        // Node editor code and catalogs outside editor/ (none of these is in a runtime catalog or library)
        "oneditprepare",
        "paletteLabel",
        "RED.notify(",
        "RED._(",
        // Third-party browser libraries of editor UIs (Leaflet/geoman; d3 graphs, none bundled at present,
        // kept defensively); if a runtime dependency upgrade ever hits one of these without editor content, allowlist
        // that finding with a reason (RuntimeArtifactsCheck.allowlist) rather than dropping the marker
        "document.createElement(",
        "d3.select(",
    )

    /**
     * Markers that only appear in Base64 form or as names: the generated bundle object of knotengruen.editor-assets and
     * the Base64 signature of an embedded PNG file (`\u0089PNG\r\n\u001a\n` at a file start).
     */
    val RAW_MARKERS: List<String> = listOf("EditorFiles", "iVBORw0KGgo")

    /** File extensions of editor files (pages, styles, images, fonts). */
    val EDITOR_FILE: Regex = Regex("""\.(html?|css|png|svg|gif|jpe?g|ico|webp|woff2?|ttf)$""", RegexOption.IGNORE_CASE)

    private val ARCHIVE = Regex("""\.(jar|aar|klib|apk|zip)$""", RegexOption.IGNORE_CASE)

    private val needles: List<Pair<String, ByteArray>> =
        MARKERS.flatMap { m -> listOf(m to m.toByteArray()) + base64Variants(m).map { "$m (Base64)" to it } } +
            RAW_MARKERS.map { it to it.toByteArray() }

    /**
     * The Base64 encodings of [text] at the three possible byte offsets within an encoded stream, trimmed to the
     * characters that depend on [text] only (so they match wherever [text] occurs inside a Base64-encoded file).
     */
    fun base64Variants(text: String): List<ByteArray> {
        val bytes = text.toByteArray()
        return (0..2).map { offset ->
            val encoded = Base64.getEncoder().encode(ByteArray(offset) + bytes)
            val skip = intArrayOf(0, 2, 3)[offset]
            val end = 4 * ((offset + bytes.size) / 3)
            encoded.copyOfRange(skip, end)
        }
    }

    /** Findings (`entry path: reason`) in the archive or file [name] with [content]. */
    fun scan(name: String, content: ByteArray): List<String> {
        val findings = mutableListOf<String>()
        when {
            name.endsWith(".tgz", ignoreCase = true) || name.endsWith(".tar.gz", ignoreCase = true) ->
                tarEntries(GZIPInputStream(ByteArrayInputStream(content))) { entry, bytes ->
                    findings += scanEntry(entry, bytes)
                }
            ARCHIVE.containsMatchIn(name) -> zipEntries(ByteArrayInputStream(content)) { entry, bytes ->
                // an app's own Android resources (launcher/notification icons) are not node UI; their content is
                // still scanned
                val appResource = name.endsWith(".apk", ignoreCase = true) && entry.startsWith("res/")
                findings += scanEntry(entry, bytes, checkPath = !appResource)
            }
            else -> findings += scanEntry(name, content)
        }
        return findings
    }

    private fun scanEntry(path: String, bytes: ByteArray, checkPath: Boolean = true): List<String> {
        val findings = mutableListOf<String>()
        if (checkPath && EDITOR_FILE.containsMatchIn(path)) findings += "$path: editor file (by extension)"
        if (checkPath && path.split('/').dropLast(1).any { it == "editor" }) {
            findings += "$path: below an editor/ directory"
        }
        if (ARCHIVE.containsMatchIn(path)) {
            findings += scan(path, bytes).map { "$path!$it" }
        } else {
            needles.filter { (_, needle) -> indexOf(bytes, needle) >= 0 }.map { it.first }.distinct().forEach {
                findings += "$path: contains '$it'"
            }
        }
        return findings
    }

    private fun zipEntries(input: InputStream, onEntry: (String, ByteArray) -> Unit) {
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) onEntry(entry.name, zip.readBytes())
            }
        }
    }

    /**
     * Regular files of a tar stream (npm tarballs: ustar names with prefix; long names from a preceding GNU `L` entry
     * or a pax `x` header's `path` record apply to the next entry; global pax headers are ignored).
     */
    internal fun tarEntries(input: InputStream, onEntry: (String, ByteArray) -> Unit) {
        input.use { tar ->
            val header = ByteArray(BLOCK)
            var longName: String? = null
            while (tar.readNBytes(header, 0, BLOCK) == BLOCK && header.any { it != 0.toByte() }) {
                val name = field(header, 0, 100)
                val prefix = field(header, 345, 155)
                val size = field(header, 124, 12).trim().ifEmpty { "0" }.toLong(8)
                val type = header[156].toInt().toChar()
                val data = tar.readNBytes(size.toInt())
                tar.skipNBytes((BLOCK - size % BLOCK) % BLOCK)
                when (type) {
                    'L' -> longName = String(data, Charsets.UTF_8).substringBefore('\u0000')
                    'x' -> paxPath(data)?.let { longName = it }
                    '0', '\u0000' -> {
                        onEntry(longName ?: if (prefix.isEmpty()) name else "$prefix/$name", data)
                        longName = null
                    }
                    else -> longName = null
                }
            }
        }
    }

    /** The `path` record of a pax extended header (`<length> <key>=<value>\n` records), if any. */
    private fun paxPath(data: ByteArray): String? {
        var i = 0
        while (i < data.size) {
            val space = (i until data.size).firstOrNull { data[it] == ' '.code.toByte() } ?: return null
            val length = String(data, i, space - i, Charsets.US_ASCII).toIntOrNull() ?: return null
            if (length <= 0 || i + length > data.size) return null
            val record = String(data, space + 1, i + length - space - 2, Charsets.UTF_8) // without the trailing \n
            if (record.startsWith("path=")) return record.removePrefix("path=")
            i += length
        }
        return null
    }

    private fun field(header: ByteArray, offset: Int, length: Int): String =
        String(header, offset, length, Charsets.US_ASCII).substringBefore('\u0000')

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        val first = needle[0]
        val last = haystack.size - needle.size
        var i = 0
        while (i <= last) {
            if (haystack[i] == first && (1 until needle.size).all { haystack[i + it] == needle[it] }) return i
            i++
        }
        return -1
    }

    private const val BLOCK = 512
}

/**
 * Fails when one of [artifacts] contains editor content ([EditorContentScanner]). [allowlist] maps a regular
 * expression over `<artifact file name>!<finding>` to the reason the finding is accepted (D48: only if unavoidable,
 * recorded in the plan log).
 */
@CacheableTask
abstract class RuntimeArtifactsCheck : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifacts: ConfigurableFileCollection

    @get:Input
    abstract val allowlist: MapProperty<String, String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val files = artifacts.files.filter { it.isFile }
        if (files.isEmpty()) throw GradleException("$path: no artifacts to check")
        val allowed = allowlist.get().keys.map(::Regex)
        val findings = files.flatMap { file -> EditorContentScanner.scan(file.name, file.readBytes()).map { "${file.name}!$it" } }
        val violations = findings.filter { f -> allowed.none { it.containsMatchIn(f) } }
        val text = buildString {
            appendLine("Checked: ${files.joinToString { it.name }}")
            findings.forEach { appendLine((if (it in violations) "VIOLATION " else "allowed   ") + it) }
        }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(text)
        if (violations.isNotEmpty()) {
            throw GradleException(
                "Editor content in runtime artifacts (D48; move it to a nodes-<family>-editor module):\n" +
                    violations.take(MAX_LISTED).joinToString("\n") { "  $it" } +
                    (if (violations.size > MAX_LISTED) "\n  … ${violations.size - MAX_LISTED} more" else "") +
                    "\nReport: ${report.get().asFile}"
            )
        }
    }

    private companion object {
        const val MAX_LISTED = 40
    }
}

/** Registers [RUNTIME_ARTIFACTS_CHECK] over the outputs of [artifactTasks] and wires it into `check`. */
fun Project.registerRuntimeArtifactsCheck(vararg artifactTasks: Any): TaskProvider<RuntimeArtifactsCheck> {
    val task = tasks.register<RuntimeArtifactsCheck>(RUNTIME_ARTIFACTS_CHECK) {
        group = "verification"
        description = "Fails when the runtime artifacts of ${project.path} contain editor content (D48)."
        artifacts.from(artifactTasks)
        allowlist.convention(emptyMap())
        report.set(layout.buildDirectory.file("reports/$RUNTIME_ARTIFACTS_CHECK.txt"))
    }
    pluginManager.withPlugin("base") { tasks.named("check") { dependsOn(task) } }
    return task
}
