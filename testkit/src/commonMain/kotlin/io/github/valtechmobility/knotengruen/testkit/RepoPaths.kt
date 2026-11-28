package io.github.valtechmobility.knotengruen.testkit

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString

/**
 * Repository files that tests read at run time. Gradle passes the checkout root in the environment variable
 * `KNOTENGRUEN_REPO_ROOT` when the test task starts (build-logic `RepoTestFiles.kt`), so no absolute path is compiled
 * into the tests or becomes part of a task's cache key (DIST-3).
 */
object RepoPaths {
    /** The checkout root; fails outside a Gradle test task. */
    val root: String
        get() = environmentVariable(ENV)?.takeIf { it.isNotEmpty() }?.trimEnd('/')
            ?: error("$ENV is not set: run the tests through Gradle (see build-logic RepoTestFiles.kt)")

    /** `conformance/cases`. */
    val conformanceCases: String get() = "$root/conformance/cases"

    /** [relative] (with `/` separators) below the checkout root. */
    fun resolve(relative: String): String = "$root/${relative.trimStart('/')}"

    /** The UTF-8 text of the file [relative] below the checkout root (declare it with `testsReadRepoFiles`). */
    fun readText(relative: String): String =
        SystemFileSystem.source(Path(resolve(relative))).buffered().use { it.readString() }

    /** The environment variable [name] set by the test task; fails if it is missing or empty. */
    fun requiredEnvironment(name: String): String =
        environmentVariable(name)?.takeIf { it.isNotEmpty() } ?: error("$name is not set: run the tests through Gradle")

    const val ENV: String = "KNOTENGRUEN_REPO_ROOT"
}

/** The process environment variable [name] (thin platform adapter: JVM/Android `System.getenv`, Node `process.env`). */
internal expect fun environmentVariable(name: String): String?
