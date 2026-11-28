import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SkipWhenEmpty
import org.gradle.api.tasks.TaskAction
import java.util.Base64
import javax.inject.Inject

/** Settings of the `knotengruen.editor-assets` convention. */
abstract class EditorAssetsExtension @Inject constructor(private val project: Project) {
    /** Package of the generated objects; default `io.github.valtechmobility.knotengruen.<module name with . for ->`. */
    abstract val packageName: Property<String>

    /**
     * Whether the generated main object `EditorFiles` is `public` (an editor module exposes its files to admin hosts,
     * D15) instead of `internal` (default). The test object `TestEditorFiles` is always `internal`.
     */
    abstract val publicApi: Property<Boolean>

    /** Directories of files taken from npm packages ([fromNpm]), bundled with `src/commonMain/editor`. */
    val npmFiles: ConfigurableFileCollection = project.objects.fileCollection()

    /**
     * Bundles files of the npm package [dependency] (a version-catalog entry `npm-…`; registry as Ivy repository in
     * settings.gradle.kts) into `EditorFiles` below [into], as selected by [configure] (third-party editor
     * files are taken from the published tarballs, not copied into the repository). The tarball must match the npm
     * [integrity] (`sha512-…` from package-lock.json or `npm view <package>@<version> dist.integrity`).
     */
    fun fromNpm(
        dependency: Provider<MinimalExternalModuleDependency>,
        integrity: String,
        into: String,
        configure: NpmFilesSpec.() -> Unit,
    ) {
        val spec = NpmFilesSpec().apply(configure)
        val module = dependency.get()
        val task = project.tasks.register("extractNpm" + npmTaskSuffix(module), ExtractNpmEditorFiles::class.java) {
            group = "build"
            description = "Extracts editor files from ${module.group}:${module.name}:${module.version} (npm)."
            tarball.from(project.npmTarball(module))
            this.integrity.set(integrity)
            includes.set(spec.includes)
            stripPrefix.set(spec.stripPrefix)
            renames.set(spec.renames)
            this.into.set(into)
            outputDir.set(project.layout.buildDirectory.dir("generated/editorAssets/npm/${module.name}"))
        }
        npmFiles.from(task.flatMap { it.outputDir })
    }
}

/**
 * Turns the files below the [roots] (`src/<sourceSet>/editor` and the [EditorAssetsExtension.fromNpm] extractions)
 * into a Kotlin source declaring `object <objectName>` with
 * `ALL: Map<String, File>` (relative `/`-separated path to file, sorted by path). Each `File` has the `path`, the HTTP
 * `contentType` (by extension, [CONTENT_TYPES]), the `size` and `bytes()`, which decodes the content on every call:
 * it is stored as Base64 string chunks of at most [CHUNK] characters (below the JVM's 65535-byte limit for string
 * constants), so all targets (JVM, Android, JS) get the files without platform resources. Hidden files (`.*`) are
 * skipped.
 */
@CacheableTask
abstract class GenerateEditorAssets : DefaultTask() {
    /** Directories whose files are bundled (paths relative to each); a path may occur in only one of them. */
    @get:Internal
    abstract val roots: ConfigurableFileCollection

    @get:InputFiles
    @get:SkipWhenEmpty
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    /** The source directory relative to the checkout root, for the header of the generated file. */
    @get:Input
    abstract val sourceLabel: Property<String>

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val objectName: Property<String>

    @get:Input
    abstract val publicApi: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val files = roots.files.filter { it.isDirectory }.flatMap { root ->
            root.walkTopDown().filter { it.isFile }.map { it to it.relativeTo(root).invariantSeparatorsPath }
        }
            .filter { (_, path) -> path.split('/').none { it.startsWith(".") } }
            .sortedBy { it.second }
        files.groupBy { it.second }.filterValues { it.size > 1 }.keys.firstOrNull()?.let {
            throw GradleException("editor asset path $it comes from more than one source")
        }
        val pkg = packageName.get()
        val name = objectName.get()
        val vis = if (publicApi.get()) "public " else "internal "
        val out = StringBuilder()
        out.append("// Generated by the knotengruen.editor-assets convention (task ").append(this.name)
            .append(") from ").append(sourceLabel.get()).append(". Do not edit.\n")
        out.append("package ").append(pkg).append("\n\n")
        out.append("import kotlin.io.encoding.Base64\n\n")
        out.append("/** The editor files bundled into the code. */\n")
        out.append(vis).append("object ").append(name).append(" {\n")
        out.append("    /** A bundled file; [bytes] decodes the content on every call. */\n")
        out.append("    ").append(vis).append("class File internal constructor(\n")
        out.append("        /** Path relative to the bundled directory, `/`-separated. */\n")
        out.append("        ").append(vis).append("val path: String,\n")
        out.append("        /** HTTP content type by file extension. */\n")
        out.append("        ").append(vis).append("val contentType: String,\n")
        out.append("        /** Size in bytes. */\n")
        out.append("        ").append(vis).append("val size: Int,\n")
        out.append("        private val chunks: () -> Array<String>,\n")
        out.append("    ) {\n")
        out.append("        /** The content. */\n")
        out.append("        ").append(vis)
            .append("fun bytes(): ByteArray = Base64.decode(chunks().joinToString(\"\"))\n")
        out.append("    }\n\n")
        out.append("    /** All files by [File.path], sorted. */\n")
        out.append("    ").append(vis).append("val ALL: Map<String, File> = linkedMapOf(\n")
        files.forEachIndexed { i, (file, path) ->
            // also what admin-api's EditorNodeSet rejects in file paths (`?`, `#`, `%`)
            if (path.any { it in "\"\\$?#%" || it < ' ' }) {
                throw GradleException("unsupported character in editor asset path: $path")
            }
            out.append("        \"").append(path).append("\" to File(\"").append(path).append("\", \"")
                .append(contentType(path)).append("\", ").append(file.length()).append(", ::f").append(i).append("),\n")
        }
        out.append("    )\n")
        files.forEachIndexed { i, (file, _) ->
            out.append("\n    private fun f").append(i).append("(): Array<String> = arrayOf(\n")
            Base64.getEncoder().encodeToString(file.readBytes()).chunked(CHUNK).forEach {
                out.append("        \"").append(it).append("\",\n")
            }
            out.append("    )\n")
        }
        out.append("}\n")
        val dir = outputDir.get().asFile
        dir.deleteRecursively()
        val target = dir.resolve(pkg.replace('.', '/')).resolve("$name.kt")
        target.parentFile.mkdirs()
        target.writeText(out.toString())
    }

    companion object {
        /** Base64 characters per string constant (multiple of 4, below the JVM limit of 65535 bytes). */
        const val CHUNK: Int = 60_000

        /** Content types by lower-case extension (as Node-RED's `mime` 3.0); others are `application/octet-stream`. */
        val CONTENT_TYPES: Map<String, String> = mapOf(
            "css" to "text/css",
            "gif" to "image/gif",
            "htm" to "text/html",
            "html" to "text/html",
            "ico" to "image/vnd.microsoft.icon",
            "jpeg" to "image/jpeg",
            "jpg" to "image/jpeg",
            "js" to "application/javascript",
            "json" to "application/json",
            "map" to "application/json",
            "mjs" to "application/javascript",
            "png" to "image/png",
            "svg" to "image/svg+xml",
            "ttf" to "font/ttf",
            "txt" to "text/plain",
            "webp" to "image/webp",
            "woff" to "font/woff",
            "woff2" to "font/woff2",
        )

        fun contentType(path: String): String =
            CONTENT_TYPES[path.substringAfterLast('/').substringAfterLast('.', "").lowercase()]
                ?: "application/octet-stream"
    }
}
