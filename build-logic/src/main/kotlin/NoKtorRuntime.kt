import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.register

// The Android/JVM runtime artifacts must not pull in Ktor — a host app may use another Ktor major version
// (Ktor 2 and 3 cannot share a classpath). Admin modules (admin-api, admin-embed; Ktor 2.1.3) are
// exempt. The js target has no Ktor either (Node's http/https).

/** Name of the per-module check task (wired into `check`) and of the root aggregate. */
const val NO_KTOR_RUNTIME_CHECK: String = "noKtorRuntimeCheck"

/** Fails if an `io.ktor` component is on the jvm or android runtime classpath; names the dependency path. */
abstract class NoKtorRuntimeCheck : DefaultTask() {
    /** Root component of each target's runtime classpath (`jvm`, `android`). */
    @get:Input
    abstract val graphs: MapProperty<String, ResolvedComponentResult>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val findings = graphs.get().flatMap { (target, root) -> ktorPaths(root).map { "$target: $it" } }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(findings.joinToString("") { "$it\n" })
        if (findings.isNotEmpty()) {
            throw GradleException(
                "Ktor on the Android/JVM runtime classpath (runtime modules must not depend on Ktor):\n" +
                    findings.joinToString("\n") { "  $it" }
            )
        }
    }

    /** The `io.ktor` components first reached from [root] (outside Ktor), each with its dependency path. */
    private fun ktorPaths(root: ResolvedComponentResult): List<String> {
        val parent = mutableMapOf<ResolvedComponentResult, ResolvedComponentResult?>(root to null)
        val queue = ArrayDeque(listOf(root))
        val found = mutableListOf<String>()
        while (queue.isNotEmpty()) {
            val c = queue.removeFirst()
            val id = c.id
            if (id is ModuleComponentIdentifier && id.group == "io.ktor") {
                found += generateSequence(c) { parent[it] }.toList().asReversed()
                    .joinToString(" -> ") { it.id.displayName }
                continue // Ktor's own dependencies add nothing to the report
            }
            c.dependencies.filterIsInstance<ResolvedDependencyResult>().map { it.selected }.forEach { next ->
                if (next !in parent) {
                    parent[next] = c
                    queue += next
                }
            }
        }
        return found.sorted()
    }
}

/**
 * Registers [NO_KTOR_RUNTIME_CHECK]; applied by knotengruen.kmp-library to every module that is not exempt from the
 * runtime artifact check (`isEditorOrTestModule`: admin-api, admin-embed, testkit, conformance-tests, `*-editor`) —
 * the same set of admin/test modules is allowed to use Ktor. Node.js packages (knotengruen.js-package) are not checked.
 * Covers the jvm and android runtime classpaths and adds the task to `check`.
 */
fun Project.registerNoKtorRuntimeCheck() {
    val task = tasks.register<NoKtorRuntimeCheck>(NO_KTOR_RUNTIME_CHECK) {
        group = "verification"
        description = "Fails if Ktor is on the jvm/android runtime classpath of this runtime module."
        val candidates = mapOf(
            "jvm" to listOf("jvmRuntimeClasspath"),
            "android" to listOf("releaseRuntimeClasspath"),
        )
        candidates.forEach { (target, names) ->
            val name = names.firstOrNull { it in project.configurations.names }
                ?: throw GradleException("${project.path}: none of $names exists ($NO_KTOR_RUNTIME_CHECK)")
            graphs.put(target, project.configurations.named(name).flatMap { it.incoming.resolutionResult.rootComponent })
        }
        report.set(layout.buildDirectory.file("reports/$NO_KTOR_RUNTIME_CHECK.txt"))
    }
    tasks.named("check") { dependsOn(task) }
}
