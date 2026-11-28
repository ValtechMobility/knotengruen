import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

// D39: the Cucumber features of acceptance-tests mirror the `@acceptance` scenarios of the area specs.

/** A scenario title in the spec of [area] (`docs/superpowers/specs/<area>.md`). */
data class AcceptanceScenario(val area: String, val title: String) {
    override fun toString(): String = "$area | $title"
}

/**
 * Parses Gherkin text (a `.feature` file, or the ```` ```gherkin ```` blocks of a spec) and returns every scenario
 * that is tagged `@acceptance` itself or belongs to a feature tagged `@acceptance`, with the tags that apply to it.
 * Doc strings are skipped; tags on `Rule:` and `Examples:` are not supported (ignored).
 */
internal fun acceptanceScenarios(lines: List<String>, gherkinBlocksOnly: Boolean): List<Pair<String, Set<String>>> {
    val result = mutableListOf<Pair<String, Set<String>>>()
    var inBlock = !gherkinBlocksOnly
    var pendingTags = mutableSetOf<String>()
    var featureTags = emptySet<String>()
    var inDocString = false
    val keyword = Regex("""^(Feature|Rule|Background|Examples|Scenarios|Scenario Outline|Scenario Template|Scenario|Example):\s*(.*)$""")
    for (raw in lines) {
        val line = raw.trim()
        if (gherkinBlocksOnly && line.startsWith("```")) {
            inBlock = !inBlock && line.removePrefix("```").trim() == "gherkin"
            pendingTags = mutableSetOf()
            featureTags = emptySet()
            continue
        }
        if (inBlock && (line.startsWith("\"\"\"") || line.startsWith("```"))) {
            inDocString = !inDocString
            continue
        }
        if (!inBlock || inDocString || line.isEmpty() || line.startsWith("#")) continue
        if (line.startsWith("@")) {
            pendingTags += line.split(Regex("\\s+")).filter { it.startsWith("@") }
            continue
        }
        val match = keyword.find(line) ?: continue
        val (kind, title) = match.destructured
        when (kind) {
            "Feature" -> featureTags = pendingTags.toSet()
            "Scenario", "Example", "Scenario Outline", "Scenario Template" -> {
                val tags = featureTags + pendingTags
                if ("@acceptance" in tags) result += title.trim() to tags
            }
        }
        pendingTags = mutableSetOf()
    }
    return result
}

/**
 * Fails when an `@acceptance` scenario of a spec has no feature scenario with the same title tagged
 * `@spec:<area>`, when a feature scenario matches no spec scenario, or when `pending.txt` (`<area> | <title> |
 * <reason>`) has a stale entry (implemented already, or not in the spec). Wired into `check` of acceptance-tests.
 */
@CacheableTask
abstract class AcceptanceCoverageCheck : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val specs: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val features: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pending: RegularFileProperty

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val problems = mutableListOf<String>()
        val inSpecs = specs.files.sortedBy { it.name }.flatMap { file ->
            val area = file.nameWithoutExtension
            acceptanceScenarios(file.readLines(), gherkinBlocksOnly = true).map { AcceptanceScenario(area, it.first) }
        }
        inSpecs.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach {
            problems += "spec: duplicate @acceptance scenario title '$it'"
        }
        val inFeatures = features.files.sortedBy { it.path }.flatMap { file -> featureScenarios(file, problems) }
        inFeatures.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach {
            problems += "features: scenario '$it' is implemented more than once"
        }
        val pendingEntries = pendingEntries(pending.get().asFile, problems)
        val specSet = inSpecs.toSet()
        val featureSet = inFeatures.toSet()
        (specSet - featureSet - pendingEntries.keys).forEach {
            problems += "missing feature scenario for spec @acceptance scenario '$it' (implement it or list it in " +
                "acceptance-tests/pending.txt with a reason)"
        }
        (featureSet - specSet).forEach {
            problems += "feature scenario '$it' matches no @acceptance scenario of docs/superpowers/specs/" +
                "${it.area}.md (titles must be verbatim)"
        }
        pendingEntries.keys.filter { it in featureSet }.forEach { problems += "pending.txt: '$it' is implemented" }
        pendingEntries.keys.filter { it !in specSet }.forEach {
            problems += "pending.txt: stale entry '$it' (no such @acceptance scenario)"
        }
        val summary = "acceptance coverage: ${specSet.size} @acceptance scenarios in the specs, " +
            "${(specSet intersect featureSet).size} implemented, ${pendingEntries.size} pending"
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(
            (listOf(summary) + pendingEntries.map { (k, v) -> "pending: $k | $v" } + problems).joinToString("\n") + "\n"
        )
        if (problems.isNotEmpty()) throw GradleException(problems.joinToString("\n"))
        logger.lifecycle(summary)
    }

    private fun featureScenarios(file: File, problems: MutableList<String>): List<AcceptanceScenario> {
        val all = Regex("""^\s*(?:Scenario|Example|Scenario Outline|Scenario Template):\s*(.*)$""")
        val titles = file.readLines().mapNotNull { all.find(it)?.groupValues?.get(1)?.trim() }
        val tagged = acceptanceScenarios(file.readLines(), gherkinBlocksOnly = false)
        (titles - tagged.map { it.first }.toSet()).forEach {
            problems += "${file.name}: scenario '$it' must be tagged @acceptance"
        }
        return tagged.mapNotNull { (title, tags) ->
            val areas = tags.filter { it.startsWith("@spec:") }.map { it.removePrefix("@spec:") }
            if (areas.size != 1) {
                problems += "${file.name}: scenario '$title' needs exactly one @spec:<area> tag (found $areas)"
                null
            } else {
                AcceptanceScenario(areas.single(), title)
            }
        }
    }

    private fun pendingEntries(file: File, problems: MutableList<String>): Map<AcceptanceScenario, String> {
        val entries = file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.mapNotNull { line ->
            val parts = line.split(" | ", limit = 3).map { it.trim() }
            if (parts.size != 3 || parts.any { it.isEmpty() }) {
                problems += "pending.txt: malformed entry (want '<area> | <scenario title> | <reason>'): $line"
                null
            } else {
                AcceptanceScenario(parts[0], parts[1]) to parts[2]
            }
        }
        entries.groupingBy { it.first }.eachCount().filterValues { it > 1 }.keys.forEach {
            problems += "pending.txt: duplicate entry '$it'"
        }
        return entries.toMap()
    }
}
