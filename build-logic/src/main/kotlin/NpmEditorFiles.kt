import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.ExternalModuleDependency
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.file.RelativePath
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject

/**
 * The tarball of the npm package [module] (a version-catalog entry `npm-…`; registry as Ivy repository in
 * settings.gradle.kts) as a detached, non-transitive configuration.
 */
internal fun Project.npmTarball(module: MinimalExternalModuleDependency): Configuration {
    val tgz = dependencies.create(module) as ExternalModuleDependency
    tgz.isTransitive = false
    tgz.artifact {
        name = module.name
        type = "tgz"
        extension = "tgz"
    }
    return configurations.detachedConfiguration(tgz)
}

/** Task name part for the npm package [module], e.g. `GeomanIoLeafletFree` for `@geoman-io/leaflet-geoman-free`. */
internal fun npmTaskSuffix(module: MinimalExternalModuleDependency): String =
    "${module.group}/${module.name}".split('-', '.', '@', '/')
        .filter { it.isNotEmpty() }.distinct()
        .joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }

/**
 * Files to take from an npm package tarball (third-party editor files come from the npm registry, not from
 * copies in the repository). Paths are relative to the package root (the tarball's `package/` directory).
 */
class NpmFilesSpec {
    internal val includes = mutableListOf<String>()
    internal var stripPrefix: String = ""
    internal val renames = linkedMapOf<String, String>()

    /** Ant-style patterns of the files to take, relative to the package root, e.g. `dist/images/` + `*.png`. */
    fun include(vararg patterns: String) {
        includes += patterns
    }

    /** A directory prefix removed from the taken files' paths, e.g. `dist/`. */
    fun stripPrefix(prefix: String) {
        stripPrefix = prefix
    }

    /** Stores the file [path] as [newPath] (both relative to the package root, before [stripPrefix]). */
    fun rename(path: String, newPath: String) {
        renames[path] = newPath
    }
}

/**
 * Extracts files of one npm package tarball into [outputDir] below [into] after verifying the tarball against its
 * npm [integrity] (`sha512-<base64>`, as in package-lock.json / `npm view <pkg> dist.integrity`).
 * The tarball is a Gradle dependency (registry as an Ivy repository, settings.gradle.kts), so it is cached and
 * available offline once downloaded.
 */
@CacheableTask
abstract class ExtractNpmEditorFiles : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val tarball: ConfigurableFileCollection

    @get:Input
    abstract val integrity: Property<String>

    @get:Input
    abstract val includes: ListProperty<String>

    @get:Input
    abstract val stripPrefix: Property<String>

    @get:Input
    abstract val renames: MapProperty<String, String>

    /** Directory below the editor root the files are stored in, e.g. `resources/knotengruen-extra/leaflet`. */
    @get:Input
    abstract val into: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val archives: ArchiveOperations

    @get:Inject
    abstract val fs: FileSystemOperations

    @TaskAction
    fun extract() {
        val file = tarball.singleFile
        verifyIntegrity(file.readBytes(), integrity.get(), file.name)
        val strip = stripPrefix.get()
        val rename = renames.get()
        val target = into.get().trim('/')
        val patterns = includes.get()
        val taken = mutableSetOf<String>()
        fs.sync {
            from(archives.tarTree(file)) {
                patterns.forEach { include("package/$it") }
                includeEmptyDirs = false
                eachFile {
                    val inPackage = path.removePrefix("package/")
                    taken += inPackage
                    val renamed = rename[inPackage] ?: inPackage
                    val stored = (if (target.isEmpty()) "" else "$target/") + renamed.removePrefix(strip)
                    relativePath = RelativePath(true, *stored.split('/').toTypedArray())
                }
            }
            into(outputDir)
        }
        val unmatched = patterns.filter { pattern -> taken.none { matches(pattern, it) } }
        if (unmatched.isNotEmpty()) throw GradleException("${file.name}: no files match $unmatched")
        // R-BUILD-32: bundled third-party files travel with their licence (legalFilesCheck verifies it)
        if (taken.none { LICENCE_FILE.matches(it.substringAfterLast('/')) }) {
            throw GradleException("${file.name}: include the package's licence file (e.g. \"LICENSE\") in fromNpm")
        }
    }

    private fun matches(pattern: String, path: String): Boolean {
        val regex = pattern.split("**").joinToString(".*") { part ->
            part.split('*').joinToString("[^/]*") { Regex.escape(it) }
        }
        return Regex(regex).matches(path)
    }

    companion object {
        private val LICENCE_FILE = Regex("""(?i)licen[cs]e(\..*)?""")

        /** Fails unless [bytes] match the npm [integrity] string. */
        fun verifyIntegrity(bytes: ByteArray, integrity: String, name: String) {
            val algorithm = when (integrity.substringBefore('-')) {
                "sha512" -> "SHA-512"
                else -> throw GradleException("$name: unsupported integrity '$integrity' (pin the sha512-… value)")
            }
            val actual = integrity.substringBefore('-') + "-" +
                Base64.getEncoder().encodeToString(MessageDigest.getInstance(algorithm).digest(bytes))
            if (actual != integrity) {
                throw GradleException("$name: integrity mismatch, expected $integrity, got $actual")
            }
        }
    }
}
