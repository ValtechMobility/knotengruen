import com.intellij.rt.coverage.report.ReportLoadStrategy
import com.intellij.rt.coverage.report.Reporter
import com.intellij.rt.coverage.report.data.BinaryReport
import com.intellij.rt.coverage.report.data.Filters
import com.intellij.rt.coverage.report.data.Module
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.register
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

// Kover 0.6.1 (the consumer baseline) measures with its IntelliJ agent (`build/kover/<test task>.ic`), but its
// Kotlin Multiplatform lookup takes the class directories of every jvm/androidJvm compilation except one named `test`
// — with androidTarget() that includes the Android unit test compilations (test classes counted as production code)
// and the Android variants. The reports and the 80 % rule are therefore rendered here, with the IntelliJ reporter of
// the same engine version, from the jvm target's main classes only (as with Kover 0.9 before). Kover's own report and
// verify tasks are disabled in the library modules; `koverVerify` runs [CoverageVerify].

/** Renders an XML (and optionally HTML) report of [reports] over [classDirs]; [excludes] are Kover class filters. */
fun renderCoverage(
    reports: List<File>,
    classDirs: List<File>,
    sourceDirs: List<File>,
    excludes: Collection<String>,
    xml: File,
    html: File?,
    title: String,
) {
    val filters = Filters(emptyList(), excludes.map { it.toWildcardPattern() }, emptyList())
    val strategy = object : ReportLoadStrategy.RawReportLoadStrategy(
        reports.map { BinaryReport(it, null) },
        listOf(Module(classDirs, sourceDirs)),
        filters
    ) {}
    xml.parentFile.mkdirs()
    Reporter(strategy).createXMLReport(xml)
    if (html != null) Reporter(strategy).createHTMLReport(html.apply { mkdirs() }, title)
}

/** Kover class filter (`*` any characters, `?` one) as a regex, like Kover's own conversion. */
private fun String.toWildcardPattern(): java.util.regex.Pattern = java.util.regex.Pattern.compile(
    Regex.escape(this).replace("*", "\\E.*\\Q").replace("?", "\\E.\\Q")
)

/** Covered and total lines of the report's root `counter type="LINE"`. */
fun totalLines(xml: File): Pair<Long, Long> {
    val doc = jdkDocumentBuilderFactory().apply {
        isNamespaceAware = false
        isValidating = false
        setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    }.newDocumentBuilder().parse(xml)
    val children = doc.documentElement.childNodes
    for (i in 0 until children.length) {
        val c = children.item(i) as? Element ?: continue
        if (c.tagName == "counter" && c.getAttribute("type") == "LINE") {
            val missed = c.getAttribute("missed").toLong()
            val covered = c.getAttribute("covered").toLong()
            return covered to covered + missed
        }
    }
    return 0L to 0L
}

/** Line coverage report of one module's jvm tests over its jvm main classes, failing below [minLinePercent]. */
@CacheableTask
abstract class CoverageVerify : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val binaryReports: ConfigurableFileCollection

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classes: ConfigurableFileCollection

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Input
    abstract val excludedClasses: ListProperty<String>

    /** 0 = report only. */
    @get:Input
    abstract val minLinePercent: Property<Int>

    @get:OutputFile
    abstract val xmlReport: RegularFileProperty

    @TaskAction
    fun verify() {
        val reports = binaryReports.files.filter { it.isFile }
        check(reports.isNotEmpty()) { "${path}: no Kover binary reports among ${binaryReports.files}" }
        val xml = xmlReport.get().asFile
        renderCoverage(
            reports,
            classes.files.filter { it.isDirectory },
            sources.files.filter { it.isDirectory },
            excludedClasses.get(),
            xml,
            null,
            path
        )
        val (covered, total) = totalLines(xml)
        val min = minLinePercent.get()
        // an empty report (e.g. class directories moved by a plugin update) must not pass as 100 %
        if (min > 0 && total == 0L) throw GradleException("$path: no measured lines in $xml (class directories?)")
        val percent = if (total == 0L) 100.0 else covered * 100.0 / total
        logger.lifecycle("$path: line coverage %.2f%% ($covered/$total)".format(Locale.ROOT, percent))
        if (min > 0 && percent < min) {
            throw GradleException(
                "$path: line coverage %.2f%% is below %d%% (report: %s)".format(Locale.ROOT, percent, min, xml)
            )
        }
    }
}

/**
 * Registers `coverageVerify` (jvmTest's Kover binary report over the jvm main classes, [minLinePercent] line
 * coverage; 0 = report only) and lets Kover's `koverVerify` run it instead of Kover's own verification (disabled with
 * Kover's report tasks, see the top of this file).
 */
fun Project.registerCoverageVerify(minLinePercent: Int) {
    val task = tasks.register<CoverageVerify>("coverageVerify") {
        group = "verification"
        description = "Line coverage of jvmTest over the jvm main classes (Kover 0.6.1 agent)"
        binaryReports.from(layout.buildDirectory.file("kover/jvmTest.ic"))
        classes.from(layout.buildDirectory.dir("classes/kotlin/jvm/main"))
        listOf("commonMain", "jvmMain", "jvmAndroidMain").forEach { sources.from(file("src/$it/kotlin")) }
        excludedClasses.set(KOVER_EXCLUDED_CLASSES.toList())
        this.minLinePercent.set(minLinePercent)
        xmlReport.set(layout.buildDirectory.file("reports/kover/xml/report.xml"))
        dependsOn("jvmTest", "compileKotlinJvm")
    }
    tasks.matching { it.name in KOVER_OWN_REPORT_TASKS }.configureEach { enabled = false }
    tasks.matching { it.name == "koverVerify" }.configureEach { dependsOn(task) }
    tasks.matching { it.name == "check" }.configureEach { dependsOn(task) }
}

/** Kover 0.6.1's per-project report/verify tasks, replaced by [CoverageVerify] in the library modules. */
private val KOVER_OWN_REPORT_TASKS = setOf("koverVerify", "koverXmlReport", "koverHtmlReport", "koverReport")
