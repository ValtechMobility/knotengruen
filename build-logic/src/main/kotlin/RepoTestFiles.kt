import org.gradle.api.Project
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

/** Environment variable with the checkout root for tests (read by testkit `RepoPaths`). */
const val REPO_ROOT_ENV: String = "KNOTENGRUEN_REPO_ROOT"

/**
 * Every test task gets the checkout root in [REPO_ROOT_ENV]. It is set when the task starts
 * (`doFirst`, after the up-to-date check), so the absolute path is neither compiled into test code nor part of the
 * task's inputs: results stay relocatable between worktrees and cacheable.
 */
fun Project.provideRepoRootToTests() {
    val root = rootDir.absolutePath.replace('\\', '/')
    tasks.withType<AbstractTestTask>().configureEach {
        doFirst {
            when (this) {
                is Test -> environment(REPO_ROOT_ENV, root)
                is KotlinJsTest -> environment(REPO_ROOT_ENV, root)
            }
        }
    }
}

/**
 * Declares repository files or directories (paths relative to the checkout root) that this project's tests read at
 * run time as inputs of every test task, with RELATIVE path sensitivity: a change re-runs the tests, a different
 * checkout location does not.
 */
fun Project.testsReadRepoFiles(vararg relativePaths: String) {
    val files = relativePaths.map { rootProject.layout.projectDirectory.file(it).asFile }
    tasks.withType<AbstractTestTask>().configureEach {
        files.forEach { f ->
            val name = "repoFile." + rootDir.toPath().relativize(f.toPath()).toString().replace('\\', '/')
            if (f.isDirectory) {
                inputs.dir(f).withPropertyName(name).withPathSensitivity(PathSensitivity.RELATIVE)
            } else {
                inputs.file(f).withPropertyName(name).withPathSensitivity(PathSensitivity.RELATIVE)
            }
        }
    }
}
