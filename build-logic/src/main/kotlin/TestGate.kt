import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.AbstractTestTask
import org.gradle.api.tasks.testing.TestDescriptor
import org.gradle.api.tasks.testing.TestListener
import org.gradle.api.tasks.testing.TestResult
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

// a green gate must mean the tests really ran.

/** Inventory of reasoned test skips, relative to the checkout root (R-BUILD-19). */
const val SKIPPED_TESTS_INVENTORY: String = "gradle/skipped-tests.txt"

/**
 * Code-level test skips found line by line: JUnit/kotlin.test ignores, assumptions and mocha skips. Conditional early
 * returns from a test lambda (`if (…) return@label`, the usual platform skip in common tests) are found by
 * [earlyOutLines], also when the condition spans lines or the return is braced.
 */
private val SKIP_MARKERS = listOf(
    Regex("""@(?:[\w.]+\.)?(Ignore|Disabled|DisabledOn\w*|EnabledOn\w*|DisabledIf\w*|EnabledIf\w*)\b"""),
    Regex("""\bassume(True|False|That)\s*\("""),
    Regex("""\bAssumptions\."""),
    Regex("""\b(xit|xdescribe|xtest)\s*\("""),
    Regex("""\b(it|describe|test|context)\.skip\b"""),
    Regex("""\bthis\.skip\s*\("""),
)

private val IF_START = Regex("""\bif\s*\(""")

/** `return@label` without a value, optionally braced, ending the statement (after the `if` condition). */
private val EARLY_RETURN =
    Regex("""\s*(?:\{(?:\s|//[^\n]*\n|/\*.*?\*/)*)?return@\w+[ \t]*(?://[^\n]*)?(?:\r?\n|;|}|$)""")

/**
 * 0-based indexes of the lines starting an `if (…) return@label` / `if (…) { return@label }` early-out (the condition
 * may span lines and contain comments; comments may precede a braced return). Not found: a braced block with other
 * statements before the return.
 */
internal fun earlyOutLines(text: String): Set<Int> {
    val lines = mutableSetOf<Int>()
    IF_START.findAll(text).forEach { m ->
        var depth = 1
        var i = m.range.last + 1
        var quote: Char? = null
        while (i < text.length && depth > 0) {
            val c = text[i]
            when {
                quote != null -> if (c == '\\') i++ else if (c == quote) quote = null
                text.startsWith("//", i) -> i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                text.startsWith("/*", i) -> i = text.indexOf("*/", i).let { if (it < 0) text.length else it + 1 }
                c == '"' || c == '\'' -> quote = c
                c == '(' -> depth++
                c == ')' -> depth--
            }
            i++
        }
        if (depth == 0 && EARLY_RETURN.matchAt(text, i) != null) {
            lines += text.substring(0, m.range.first).count { it == '\n' }
        }
    }
    return lines
}

private const val SEPARATOR = " | "

private val TEST_SOURCE_EXTENSIONS = setOf("kt", "kts", "js", "mjs", "cjs", "ts")

/**
 * Fails when a test source of this project contains a skip marker that is not listed in [inventory]
 * (`<path from the checkout root> | <trimmed source line> | <reason>`), or when a listed entry for this project
 * matches no source line (stale). Wired into `check` by the conventions.
 */
@CacheableTask
abstract class SkippedTestsCheck : DefaultTask() {
    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val testSources: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val inventory: RegularFileProperty

    /** Directories (relative to the checkout root) whose inventory entries belong to this check, e.g. `nodes-network`. */
    @get:Input
    abstract val prefixes: ListProperty<String>

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val root = rootDirectory.get().asFile.toPath()
        val owned = prefixes.get().map { it.trimEnd('/') + "/" }
        val found = testSources.files.filter { it.extension in TEST_SOURCE_EXTENSIONS }.sorted().flatMap { f ->
            val rel = root.relativize(f.toPath()).toString().replace('\\', '/')
            val text = f.readText()
            val earlyOuts = earlyOutLines(text)
            text.lines().mapIndexedNotNull { i, line ->
                if (i in earlyOuts || SKIP_MARKERS.any { it.containsMatchIn(line) }) {
                    Triple(rel, i + 1, line.trim())
                } else {
                    null
                }
            }
        }
        val problems = mutableListOf<String>()
        val entries = inventory.get().asFile.readLines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                // path | source line | reason: the source line may itself contain " | ", the reason may not
                val first = line.indexOf(SEPARATOR)
                val last = line.lastIndexOf(SEPARATOR)
                val parts = if (first >= 0 && last > first) {
                    listOf(
                        line.substring(0, first),
                        line.substring(first + SEPARATOR.length, last),
                        line.substring(last + SEPARATOR.length)
                    ).map { it.trim() }
                } else {
                    listOf(line)
                }
                if (parts.size != 3 || parts.any { it.isEmpty() }) {
                    problems += "$SKIPPED_TESTS_INVENTORY: malformed entry (want 'path | line | reason'): $line"
                }
                parts
            }
            .filter { e -> e.size == 3 && owned.any { e[0].startsWith(it) } }
        val unmatched = entries.map { it[0] to it[1] }.toMutableList()
        found.forEach { (file, lineNo, text) ->
            if (!unmatched.remove(file to text)) {
                problems += "$file:$lineNo: unlisted test skip `$text` — add '$file | $text | <reason>' to " +
                    "$SKIPPED_TESTS_INVENTORY or remove the skip"
            }
        }
        unmatched.forEach { (file, text) -> problems += "$SKIPPED_TESTS_INVENTORY: stale entry $file | $text" }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(
            found.joinToString("\n", postfix = "\n") { (f, n, t) -> "$f:$n: $t" } + problems.joinToString("\n")
        )
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
        logger.info("skippedTestsCheck: ${found.size} reasoned skip(s) in ${prefixes.get()}")
    }
}

/** Root task name of [SkippedTestsInventoryCheck]. */
const val SKIPPED_TESTS_INVENTORY_CHECK: String = "skippedTestsInventoryCheck"

/**
 * Fails when an entry of [inventory] names a file that does not exist (e.g. a moved test or a removed module): the
 * per-project [SkippedTestsCheck] only sees entries under its own directories, so such entries would never be stale.
 * Registered on the root project; every `skippedTestsCheck` depends on it.
 */
abstract class SkippedTestsInventoryCheck : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val inventory: RegularFileProperty

    @get:Internal
    abstract val rootDirectory: DirectoryProperty

    @TaskAction
    fun check() {
        val root = rootDirectory.get().asFile
        val missing = inventory.get().asFile.readLines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { it.substringBefore(SEPARATOR).trim() }
            .filter { !root.resolve(it).isFile }
        if (missing.isNotEmpty()) {
            throw GradleException(
                missing.joinToString("\n") { "$SKIPPED_TESTS_INVENTORY: entry for a missing file: $it" }
            )
        }
    }
}

/** Registers the root [SkippedTestsInventoryCheck] (`skippedTestsInventoryCheck`). */
fun Project.registerSkippedTestsInventoryCheck() {
    tasks.register<SkippedTestsInventoryCheck>(SKIPPED_TESTS_INVENTORY_CHECK) {
        group = "verification"
        description = "Fails on $SKIPPED_TESTS_INVENTORY entries for files that do not exist"
        inventory.set(layout.projectDirectory.file(SKIPPED_TESTS_INVENTORY))
        rootDirectory.set(layout.projectDirectory)
        // existence of the listed files is not a declared input: always run (cheap)
        outputs.upToDateWhen { false }
    }
}

/** Registers `skippedTestsCheck` over this project's test source directories as part of `check`. */
fun Project.registerSkippedTestsCheck() {
    val task = tasks.register<SkippedTestsCheck>("skippedTestsCheck") {
        group = "verification"
        description = "Fails on test skips that are not listed with a reason in $SKIPPED_TESTS_INVENTORY"
        testSources.from(fileTree("src") { include("*Test*/**", "*test*/**") })
        inventory.set(rootProject.layout.projectDirectory.file(SKIPPED_TESTS_INVENTORY))
        prefixes.add(rootDir.toPath().relativize(projectDir.toPath()).toString().replace('\\', '/'))
        rootDirectory.set(rootProject.layout.projectDirectory)
        report.set(layout.buildDirectory.file("reports/skipped-tests.txt"))
        dependsOn(":$SKIPPED_TESTS_INVENTORY_CHECK")
    }
    tasks.matching { it.name == "check" }.configureEach { dependsOn(task) }
}

/** Adds test sources outside this project (directory relative to the checkout root) to its `skippedTestsCheck`. */
fun Project.skippedTestsAlsoScan(directory: String, vararg includes: String) {
    tasks.withType<SkippedTestsCheck>().configureEach {
        testSources.from(rootProject.fileTree(directory) { include(*includes) })
        prefixes.add(directory)
    }
}

/**
 * Every test task must execute at least one test (R-BUILD-20): a listener for all test tasks (JVM, Kotlin/JS mocha,
 * Android host), so a broken test discovery cannot pass as green (Gradle 8.4 has no `failOnNoDiscoveredTests`).
 */
fun Project.failTestTasksWithoutTests() {
    tasks.withType<AbstractTestTask>().configureEach {
        // shared through a static map: with the configuration cache, doFirst and doLast get separate copies of
        // captured objects, but both see the same build-logic class
        val key = path
        doFirst {
            val executed = AtomicLong()
            ExecutedTests.counts[key] = executed
            (this as AbstractTestTask).addTestListener(object : TestListener {
                override fun beforeSuite(suite: TestDescriptor) = Unit
                override fun afterSuite(suite: TestDescriptor, result: TestResult) = Unit
                override fun beforeTest(testDescriptor: TestDescriptor) = Unit
                override fun afterTest(testDescriptor: TestDescriptor, result: TestResult) {
                    if (result.resultType != TestResult.ResultType.SKIPPED) executed.incrementAndGet()
                }
            })
        }
        doLast {
            val executed = ExecutedTests.counts.remove(key)?.get()
            if (executed == 0L) {
                throw GradleException("$key executed no tests: test discovery is broken or every test was filtered")
            }
        }
    }
}

/** Executed-test counters of the running test tasks, by task path (see [failTestTasksWithoutTests]). */
internal object ExecutedTests {
    val counts: MutableMap<String, AtomicLong> = ConcurrentHashMap()
}
