import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.newInstance
import org.gradle.kotlin.dsl.register
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

// R-BUILD-31: coverage of the production code per test level. The Kover agent writes one binary report
// (`build/kover/<test task>.ic`, Kover 0.6.1) per instrumented JVM test task; this task renders the reports of each
// level against the same class files with the IntelliJ coverage reporter of the engine Kover runs (catalog
// `intellij-coverage`, the same version as the agent).

/** Test levels: unit = the library modules' `jvmTest`, integration = conformance, acceptance = Cucumber. */
enum class CoverageLevel { UNIT, INTEGRATION, ACCEPTANCE, COMBINED }

/** One module whose production classes are measured. */
abstract class CoveredModule {
    @get:Input
    abstract val name: Property<String>

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classes: ConfigurableFileCollection

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection
}

@CacheableTask
abstract class CoverageByLevelReport : DefaultTask() {
    @get:Nested
    val modules: MutableList<CoveredModule> = mutableListOf()

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val unitReports: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val integrationReports: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val acceptanceReports: ConfigurableFileCollection

    @get:Input
    abstract val excludedClasses: ListProperty<String>

    /** Minimum integration-level line coverage (%) per module name, from the area specs. */
    @get:Input
    abstract val integrationLineMinimum: MapProperty<String, Int>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun report() {
        val out = outputDir.get().asFile.apply {
            deleteRecursively()
            mkdirs()
        }
        val classDirs = modules.flatMap { m -> m.classes.files.filter { it.isDirectory } }
        val sourceDirs = modules.flatMap { m -> m.sources.files.filter { it.isDirectory } }
        val excludes = excludedClasses.get().toSet()
        // class (JVM internal name) -> module, from the class files themselves
        val moduleOf = HashMap<String, String>()
        modules.forEach { m ->
            m.classes.files.filter { it.isDirectory }.forEach { dir ->
                dir.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }.forEach { f ->
                    moduleOf[f.relativeTo(dir).invariantSeparatorsPath.removeSuffix(".class")] = m.name.get()
                }
            }
        }
        val levelReports = mapOf(
            CoverageLevel.UNIT to unitReports.files,
            CoverageLevel.INTEGRATION to integrationReports.files,
            CoverageLevel.ACCEPTANCE to acceptanceReports.files,
            CoverageLevel.COMBINED to unitReports.files + integrationReports.files + acceptanceReports.files,
        )
        val results = levelReports.mapValues { (level, files) ->
            val existing = files.filter { it.isFile }.sortedBy { it.path }
            val missing = files.filterNot { it.isFile }
            check(missing.isEmpty()) { "coverageByLevel: missing binary reports for $level: $missing" }
            val dir = out.resolve(level.dirName).apply { mkdirs() }
            val xml = dir.resolve("report.xml")
            val title = "Knotengruen coverage: ${level.dirName}"
            renderCoverage(existing, classDirs, sourceDirs, excludes, xml, dir.resolve("html"), title)
            summarize(xml, moduleOf)
        }
        val names = modules.map { it.name.get() }
        out.resolve("summary.md").writeText(markdown(names, results))
        out.resolve("index.html").writeText(html(names, results))
        logger.lifecycle("coverageByLevel: ${out.resolve("summary.md")}")
        logger.lifecycle(out.resolve("summary.md").readText())
        val integration = results.getValue(CoverageLevel.INTEGRATION)
        val violations = integrationViolations(integration, integrationLineMinimum.get())
        if (violations.isNotEmpty()) {
            throw GradleException(
                "coverageByLevel: integration-level line coverage below the spec's minimum:\n" +
                    violations.joinToString("\n") { "  $it" }
            )
        }
    }
}

/** Modules of [minimums] whose integration-level line coverage is below their minimum (or not measured at all). */
private fun integrationViolations(integration: Map<String, LineBranch>, minimums: Map<String, Int>): List<String> =
    minimums.toSortedMap().mapNotNull { (module, minimum) ->
        val line = integration[module]?.line ?: Counter(0, 0)
        // compared in integers: covered / total >= minimum / 100
        when {
            line.total == 0L -> "$module: not measured (minimum $minimum %)"
            line.covered * 100 >= minimum * line.total -> null
            else -> "$module: ${line.percent()} % < $minimum %"
        }
    }

private val CoverageLevel.dirName get() = name.lowercase(Locale.ROOT)

private const val TOTAL = "(total)"

/** Covered / total counts of one unit. */
private data class Counter(val covered: Long, val total: Long) {
    operator fun plus(o: Counter) = Counter(covered + o.covered, total + o.total)
    fun percent(): String = if (total == 0L) "–" else String.format(Locale.ROOT, "%.1f", covered * 100.0 / total)
}

private data class LineBranch(val line: Counter, val branch: Counter) {
    operator fun plus(o: LineBranch) = LineBranch(line + o.line, branch + o.branch)
}

private val ZERO = LineBranch(Counter(0, 0), Counter(0, 0))

/** Per module (and [TOTAL]) line/branch counters from a Kover XML report, attributed by class. */
private fun summarize(xml: File, moduleOf: Map<String, String>): Map<String, LineBranch> {
    val doc = jdkDocumentBuilderFactory().apply {
        isNamespaceAware = false
        isValidating = false
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
        setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")
    }.newDocumentBuilder().parse(xml)
    val sums = HashMap<String, LineBranch>()
    val classes = doc.getElementsByTagName("class")
    for (i in 0 until classes.length) {
        val c = classes.item(i) as Element
        val module = moduleOf[c.getAttribute("name")] ?: continue
        val counters = directCounters(c)
        sums[module] = (sums[module] ?: ZERO) + counters
    }
    sums[TOTAL] = directCounters(doc.documentElement)
    return sums
}

private fun directCounters(e: Element): LineBranch {
    var line = Counter(0, 0)
    var branch = Counter(0, 0)
    val children = e.childNodes
    for (i in 0 until children.length) {
        val n = children.item(i) as? Element ?: continue
        if (n.tagName != "counter") continue
        val missed = n.getAttribute("missed").toLong()
        val covered = n.getAttribute("covered").toLong()
        when (n.getAttribute("type")) {
            "LINE" -> line = Counter(covered, covered + missed)
            "BRANCH" -> branch = Counter(covered, covered + missed)
        }
    }
    return LineBranch(line, branch)
}

private fun markdown(modules: List<String>, results: Map<CoverageLevel, Map<String, LineBranch>>): String =
    buildString {
        appendLine("# Coverage by test level (line % / branch %)")
        appendLine()
        appendLine("| Module | " + CoverageLevel.values().joinToString(" | ") { it.dirName } + " |")
        appendLine("|---|" + CoverageLevel.values().joinToString("|") { "---:" } + "|")
        (modules + TOTAL).forEach { m ->
            val cells = CoverageLevel.values().joinToString(" | ") { level ->
                val v = results.getValue(level)[m] ?: ZERO
                "${v.line.percent()} / ${v.branch.percent()}"
            }
            appendLine("| ${if (m == TOTAL) "**total**" else m} | $cells |")
        }
    }

private fun html(modules: List<String>, results: Map<CoverageLevel, Map<String, LineBranch>>): String = buildString {
    appendLine("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Coverage by test level</title>")
    append("<style>body{font-family:sans-serif}td,th{padding:4px 10px;text-align:right}")
    appendLine("td:first-child{text-align:left}table{border-collapse:collapse}</style></head><body>")
    appendLine("<h1>Coverage by test level</h1><p>Line % / branch % of the production classes (JVM).</p>")
    appendLine("<table><tr><th>Module</th>")
    CoverageLevel.values().forEach { appendLine("<th><a href=\"${it.dirName}/html/index.html\">${it.dirName}</a></th>") }
    appendLine("</tr>")
    (modules + TOTAL).forEach { m ->
        append("<tr><td>").append(if (m == TOTAL) "<b>total</b>" else m).append("</td>")
        CoverageLevel.values().forEach { level ->
            val v = results.getValue(level)[m] ?: ZERO
            append("<td>${v.line.percent()} / ${v.branch.percent()}</td>")
        }
        appendLine("</tr>")
    }
    append("</table><p>XML per level: <code>&lt;level&gt;/report.xml</code>; ")
    appendLine("Markdown: <a href=\"summary.md\">summary.md</a>.</p>")
    appendLine("</body></html>")
}

/** Modules whose production code is measured per level (testkit and conformance-tests hold test code only). */
val COVERAGE_BY_LEVEL_MODULES = listOf(
    ":admin-api", ":admin-embed", ":core-model", ":core-runtime", ":mustache", ":nodes-common", ":nodes-contrib",
    ":nodes-extra", ":nodes-function", ":nodes-host", ":nodes-network", ":nodes-sequence", ":runtime-embed",
    ":runtime-embed-testing",
)

/**
 * Integration-level (conformance) line coverage minimums in %: the modules whose area spec sets an
 * integration target (`docs/superpowers/specs/admin.md`, R-ADMIN-22). `coverageByLevel` fails below them.
 */
val INTEGRATION_LINE_MINIMUM = mapOf("admin-api" to 80, "admin-embed" to 80)

/** Registers the root `coverageByLevel` task. Not part of `check`. */
fun Project.registerCoverageByLevel() {
    val binReport = { path: String, task: String ->
        project(path).layout.buildDirectory.file("kover/$task.ic")
    }
    tasks.register<CoverageByLevelReport>("coverageByLevel") {
        group = "verification"
        description = "Coverage per test level (unit, integration, acceptance, combined) in build/reports/coverage"
        COVERAGE_BY_LEVEL_MODULES.forEach { path ->
            val p = project(path)
            modules += objects.newInstance<CoveredModule>().apply {
                name.set(path.removePrefix(":"))
                classes.from(p.layout.buildDirectory.dir("classes/kotlin/jvm/main"))
                classes.builtBy("$path:compileKotlinJvm")
                listOf("commonMain", "jvmMain", "jvmAndroidMain").forEach { sources.from(p.file("src/$it/kotlin")) }
            }
            unitReports.from(binReport(path, "jvmTest"))
            dependsOn("$path:jvmTest")
        }
        integrationReports.from(binReport(":conformance-tests", "jvmTest"))
        dependsOn(":conformance-tests:jvmTest")
        acceptanceReports.from(binReport(":acceptance-tests", "test"))
        dependsOn(":acceptance-tests:test")
        excludedClasses.set(KOVER_EXCLUDED_CLASSES.toList())
        val unknown = INTEGRATION_LINE_MINIMUM.keys - COVERAGE_BY_LEVEL_MODULES.map { it.removePrefix(":") }.toSet()
        check(unknown.isEmpty()) { "INTEGRATION_LINE_MINIMUM: modules not in COVERAGE_BY_LEVEL_MODULES: $unknown" }
        integrationLineMinimum.set(INTEGRATION_LINE_MINIMUM)
        outputDir.set(layout.buildDirectory.dir("reports/coverage"))
    }
}
