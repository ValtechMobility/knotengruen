import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import java.io.InputStream
import java.util.zip.ZipInputStream

// a klib records the path of every source file (`default/ir/files.knf`). knotengruen.kmp-library compiles
// the js klibs with `-Xklib-relative-path-base=<root>`, so the paths are relative to the repository root; this check
// keeps the published klibs (js klib, and the commonMain metadata klibs in the metadata jar) free of the build
// machine's absolute paths (repository root, and the user home unless the root lies below it).

/** Name of the per-module check task (wired into `check` and the root `runtimeArtifactsCheck`). */
const val KLIB_PATHS_CHECK: String = "klibPathsCheck"

/** Compiler arguments that make the source paths in a klib relative to [rootPath] (Kotlin 2.0.21). */
fun klibRelativePathArgs(rootPath: String): List<String> =
    listOf("-Xklib-relative-path-base=$rootPath", "-Xklib-normalize-absolute-path")

/**
 * Fails if an entry of the klibs contains one of [forbidden] (absolute paths of the build machine) followed by a `/`,
 * so a short path such as a `/app` home does not match relative paths like `x/app/...` only by its prefix.
 */
@CacheableTask
abstract class KlibPathsCheck : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val klibs: ConfigurableFileCollection

    @get:Input
    abstract val forbidden: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val files = klibs.files.filter { it.isFile }
        if (files.isEmpty()) throw GradleException("$path: no klibs to check")
        val needles = forbidden.get().map { it.trimEnd('/') }.filter { it.isNotEmpty() }.distinct()
            .map { it to "$it/".toByteArray() }
        val findings = files.flatMap { file ->
            file.inputStream().use { input -> scan(input, needles).map { "${file.name}!$it" } }
        }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(
            "Checked: ${files.joinToString { it.name }}\n" + findings.joinToString("") { "$it\n" }
        )
        if (findings.isNotEmpty()) {
            throw GradleException(
                "Absolute build paths in klibs (compile with klibRelativePathArgs):\n" +
                    findings.joinToString("\n") { "  $it" }
            )
        }
    }

    private fun scan(input: InputStream, needles: List<Pair<String, ByteArray>>): List<String> {
        val findings = mutableListOf<String>()
        val zip = ZipInputStream(input)
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            val bytes = zip.readBytes()
            // a metadata jar nests klibs
            if (entry.name.endsWith(".klib") || entry.name.endsWith(".jar")) {
                findings += scan(bytes.inputStream(), needles).map { "${entry.name}!$it" }
                continue
            }
            needles.filter { (_, needle) -> contains(bytes, needle) }.forEach { (text, _) ->
                findings += "${entry.name}: contains '$text'"
            }
        }
        return findings
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        val last = haystack.size - needle.size
        var i = 0
        while (i <= last) {
            if (haystack[i] == needle[0] && (1 until needle.size).all { haystack[i + it] == needle[it] }) return true
            i++
        }
        return false
    }
}

/**
 * Registers [KLIB_PATHS_CHECK] over the klibs (or jars of klibs) built by [klibTasks] and adds it to `check`. The
 * forbidden paths are the repository root and, if the root is not below it, the user home (with `/` separators, as the
 * compiler writes them).
 */
fun Project.registerKlibPathsCheck(vararg klibTasks: TaskProvider<*>) {
    val task = tasks.register<KlibPathsCheck>(KLIB_PATHS_CHECK) {
        group = "verification"
        description = "Fails if this module's js klib contains absolute paths of the build machine."
        klibs.from(klibTasks)
        val root = rootDir.absolutePath.replace('\\', '/')
        forbidden.set(
            providers.systemProperty("user.home").map { it.replace('\\', '/') }
                .map { home -> if (root.startsWith(home.trimEnd('/') + "/")) listOf(root) else listOf(root, home) }
                .orElse(listOf(root))
        )
        report.set(layout.buildDirectory.file("reports/$KLIB_PATHS_CHECK.txt"))
    }
    tasks.named("check") { dependsOn(task) }
}
