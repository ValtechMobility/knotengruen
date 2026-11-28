package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import java.io.File
import java.net.URLDecoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every relative link of every Markdown file in the repository resolves, and every `#anchor` names a
 * heading of the target document (GitHub's heading slugs, duplicates numbered `-1`, `-2`, …). External links
 * (`http:`, `https:`, `mailto:`) are not fetched. The stock Node-RED sources under `tools/reference` are not ours and
 * are skipped. The Markdown files are declared as inputs of the test tasks in `build.gradle.kts`.
 */
class MarkdownLinksTest {
    private val root = File(RepoPaths.root)

    private val skippedDirectories = setOf("build", "node_modules", ".gradle", ".git", ".kotlin", ".idea")

    private val markdownFiles: List<File> by lazy {
        val files = mutableListOf<File>()
        fun walk(directory: File) {
            directory.listFiles().orEmpty().sortedBy { it.name }.forEach { entry ->
                val relative = entry.relativeTo(root).invariantSeparatorsPath
                when {
                    entry.isDirectory ->
                        if (entry.name !in skippedDirectories && relative != "tools/reference") walk(entry)

                    entry.isFile && entry.extension == "md" -> files += entry
                }
            }
        }
        walk(root)
        files
    }

    private class Link(val file: File, val line: Int, val target: String)

    /** The lines of [file] outside fenced code blocks, as (line number, text). */
    private fun linesOutsideFences(file: File): List<Pair<Int, String>> {
        var fence: String? = null
        return file.readLines().mapIndexedNotNull { index, line ->
            val marker = Regex("^\\s*(`{3,}|~{3,})").find(line)?.groupValues?.get(1)
            val open = fence
            when {
                open != null -> {
                    if (marker != null && marker.startsWith(open)) fence = null
                    null
                }

                marker != null -> {
                    fence = marker
                    null
                }

                else -> index + 1 to line
            }
        }
    }

    private fun slug(heading: String): String = heading.trimStart('#').trim().trimEnd('#').trim()
        .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        .lowercase()
        .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
        .replace(' ', '-')

    private val anchorCache = mutableMapOf<File, Set<String>>()

    private fun anchorsOf(file: File): Set<String> = anchorCache.getOrPut(file) {
        val seen = mutableMapOf<String, Int>()
        linesOutsideFences(file).map { it.second }.filter { it.startsWith("#") }.map { heading ->
            val base = slug(heading)
            val count = seen.merge(base, 1, Int::plus)!! - 1
            if (count == 0) base else "$base-$count"
        }.toSet()
    }

    private val linkPattern = Regex("\\]\\(<?([^)\\s>]+)>?(?:\\s+\"[^\"]*\")?\\)")

    private val links: List<Link> by lazy {
        markdownFiles.flatMap { file ->
            linesOutsideFences(file).flatMap { (number, line) ->
                // inline code spans are not links
                val text = line.replace(Regex("`[^`]*`"), "")
                linkPattern.findAll(text).map { Link(file, number, it.groupValues[1]) }.toList()
            }
        }
    }

    private fun problem(link: Link): String? {
        val target = link.target
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(target)) return null
        val path = URLDecoder.decode(target.substringBefore('#'), "UTF-8")
        val anchor = target.substringAfter('#', "")
        val resolved = if (path.isEmpty()) link.file else File(link.file.parentFile, path).normalize()
        return when {
            !resolved.exists() -> "missing file"
            anchor.isEmpty() || !resolved.isFile || resolved.extension != "md" -> null
            anchor.lowercase() !in anchorsOf(resolved) -> "unknown anchor"
            else -> null
        }
    }

    @Test
    fun `the Markdown files and their links are found`() {
        // guards the walk and the link pattern: an empty set would let the check below pass vacuously
        assertTrue(markdownFiles.size >= 40, "only ${markdownFiles.size} Markdown files")
        assertTrue(links.size >= 300, "only ${links.size} links")
        val names = markdownFiles.map { it.relativeTo(root).invariantSeparatorsPath }
        listOf("README.md", "docs/user/migration.md", "docs/reference/api-mapping.md").forEach {
            assertTrue(it in names, "$it is not among the Markdown files")
        }
    }

    @Test
    fun `every relative link and anchor in the Markdown files resolves`() {
        val problems = links.mapNotNull { link ->
            problem(link)?.let {
                "${link.file.relativeTo(root).invariantSeparatorsPath}:${link.line}: $it: ${link.target}"
            }
        }
        assertEquals(emptyList(), problems)
    }

    @Test
    fun `heading slugs follow GitHub's rules`() {
        assertEquals(
            "1b-time-runtime-clock-tests-in-virtual-time",
            slug("## 1b. Time (runtime clock, tests in virtual time)")
        )
        assertEquals(
            "nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red",
            slug("### Node.js package `knotengruen-runtime` (vs. embedding `require(\"node-red\")`)")
        )
    }
}
