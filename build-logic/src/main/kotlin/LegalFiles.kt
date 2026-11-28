import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.kotlin.dsl.register
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// R-BUILD-32: every published artifact (jar, AAR, klib, sources/metadata jars, npm tarballs) carries
// LICENSE + NOTICE, and the editor artifacts also the licence texts of the third-party files they bundle.

/** Name of the per-module check task (wired into `check`) and of the root aggregate. */
const val LEGAL_FILES_CHECK: String = "legalFilesCheck"

/**
 * Finds the expected legal files in archives: an expected path matches an entry with the same path at the top level of
 * the archive or inside a nested archive (an AAR's `classes.jar`), with byte-identical content.
 */
object LegalFilesScanner {
    private val NESTED = Regex("""\.(jar|aar|klib|zip)$""", RegexOption.IGNORE_CASE)

    /**
     * Problems (`<path>: missing` / `<path>: differs`) of the archive [name] with [content] against [expected]
     * (entry path → content).
     */
    fun findings(name: String, content: ByteArray, expected: Map<String, ByteArray>): List<String> {
        val entries = mutableMapOf<String, MutableList<ByteArray>>()
        collect(name, content, expected.keys, entries)
        return expected.flatMap { (path, bytes) ->
            val found = entries[path].orEmpty()
            when {
                found.isEmpty() -> listOf("$path: missing")
                found.none { it.contentEquals(bytes) } -> listOf("$path: differs from the expected file")
                else -> emptyList()
            }
        }
    }

    /** Keeps only the [wanted] entries (also from nested archives), so large archives are not held in memory. */
    private fun collect(
        name: String,
        content: ByteArray,
        wanted: Set<String>,
        into: MutableMap<String, MutableList<ByteArray>>,
    ) {
        val add = { path: String, bytes: ByteArray ->
            if (path in wanted) into.getOrPut(path) { mutableListOf() } += bytes
            if (NESTED.containsMatchIn(path)) collect(path, bytes, wanted, into)
        }
        when {
            name.endsWith(".tgz", ignoreCase = true) || name.endsWith(".tar.gz", ignoreCase = true) ->
                EditorContentScanner.tarEntries(GZIPInputStream(ByteArrayInputStream(content)), add)
            else -> ZipInputStream(ByteArrayInputStream(content)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) add(entry.name, zip.readBytes())
                }
            }
        }
    }

    /** The files below [dir] by `/`-separated path relative to it, prefixed with [prefix]. */
    fun expectedFiles(dir: File, prefix: String): Map<String, ByteArray> =
        dir.walkTopDown().filter { it.isFile }.associate { file ->
            prefix + file.relativeTo(dir).invariantSeparatorsPath to file.readBytes()
        }
}

/**
 * Fails unless every file of [artifacts] contains each file below [expected] (path relative to it, prefixed with
 * [prefix], e.g. `package/` in npm tarballs) with identical content ([LegalFilesScanner]).
 */
@CacheableTask
abstract class LegalFilesCheck : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val artifacts: ConfigurableFileCollection

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val expected: DirectoryProperty

    @get:Input
    abstract val prefix: Property<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val files = artifacts.files.filter { it.isFile }
        if (files.isEmpty()) throw GradleException("$path: no artifacts to check")
        val wanted = LegalFilesScanner.expectedFiles(expected.get().asFile, prefix.get())
        if (wanted.isEmpty()) throw GradleException("$path: no expected legal files in ${expected.get().asFile}")
        val problems = files.flatMap { file ->
            LegalFilesScanner.findings(file.name, file.readBytes(), wanted).map { "${file.name}!$it" }
        }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(
            "Checked: ${files.joinToString { it.name }}\nExpected: ${wanted.keys.sorted().joinToString()}\n" +
                problems.joinToString("") { "PROBLEM $it\n" }
        )
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Legal files missing in published artifacts (R-BUILD-32, D22):\n" +
                    problems.joinToString("\n") { "  $it" } + "\nReport: ${report.get().asFile}"
            )
        }
    }
}

/**
 * Registers [name] (default [LEGAL_FILES_CHECK]) over the outputs of [artifacts] against the files below [expected]
 * (entry paths prefixed with [prefix]) and wires it into `check`.
 */
fun Project.registerLegalFilesCheck(
    artifacts: Any,
    expected: Any,
    prefix: String = "",
    name: String = LEGAL_FILES_CHECK,
): TaskProvider<LegalFilesCheck> {
    val task = tasks.register<LegalFilesCheck>(name) {
        group = "verification"
        description = "Fails when a published artifact of ${project.path} lacks LICENSE, NOTICE or third-party licences."
        this.artifacts.from(artifacts)
        dependsOn(expected) // a FileCollection built by a task (the directory below is resolved lazily)
        this.expected.set(project.layout.dir(project.provider { project.files(expected).singleFile }))
        this.prefix.set(prefix)
        report.set(layout.buildDirectory.file("reports/$name.txt"))
    }
    pluginManager.withPlugin("base") { tasks.named("check") { dependsOn(task) } }
    return task
}

/**
 * Plant test of [LegalFilesScanner]: archives without NOTICE, with a changed NOTICE or without a
 * third-party licence must be reported, complete ones (also nested in an AAR, also in a tarball) must not.
 */
abstract class LegalFilesCheckSelfTest : DefaultTask() {
    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun run() {
        val license = "LICENSE text".toByteArray()
        val notice = "NOTICE text".toByteArray()
        val third = "third-party licence".toByteArray()
        val dir = "META-INF/io.github.valtechmobility.knotengruen/m/"
        val expected = mapOf(
            "${dir}LICENSE" to license,
            "${dir}NOTICE" to notice,
            "${dir}third-party/x/LICENSE.txt" to third
        )
        val complete = expected
        val cases = listOf(
            Triple("complete.jar", zip(complete), emptyList()),
            Triple("complete.aar", zip(mapOf("classes.jar" to zip(complete))), emptyList()),
            Triple("no-notice.jar", zip(complete - "${dir}NOTICE"), listOf("${dir}NOTICE: missing")),
            Triple("no-notice.aar", zip(mapOf("classes.jar" to zip(complete - "${dir}NOTICE"))), listOf("${dir}NOTICE: missing")),
            Triple(
                "changed-notice.klib",
                zip(complete + ("${dir}NOTICE" to "other".toByteArray())),
                listOf("${dir}NOTICE: differs from the expected file")
            ),
            Triple(
                "no-third-party.jar",
                zip(complete - "${dir}third-party/x/LICENSE.txt"),
                listOf("${dir}third-party/x/LICENSE.txt: missing")
            ),
        )
        val npmExpected = mapOf("package/LICENSE" to license, "package/NOTICE" to notice)
        val npmCases = listOf(
            Triple("complete.tgz", tgz(npmExpected), emptyList()),
            Triple("no-notice.tgz", tgz(npmExpected - "package/NOTICE"), listOf("package/NOTICE: missing")),
        )
        val failures = cases.mapNotNull { (name, bytes, want) ->
            check(name, LegalFilesScanner.findings(name, bytes, expected), want)
        } + npmCases.mapNotNull { (name, bytes, want) ->
            check(name, LegalFilesScanner.findings(name, bytes, npmExpected), want)
        }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(
            "${cases.size + npmCases.size} cases, ${failures.size} failed\n" + failures.joinToString("\n")
        )
        if (failures.isNotEmpty()) throw GradleException("LegalFilesScanner self-test failed:\n" + failures.joinToString("\n"))
    }

    private fun check(name: String, actual: List<String>, wanted: List<String>): String? =
        if (actual == wanted) null else "$name: expected $wanted, got $actual"

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    /** A minimal ustar archive (names < 100 characters), gzipped. */
    private fun tgz(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { gz ->
            entries.forEach { (path, bytes) ->
                val header = ByteArray(BLOCK)
                path.toByteArray().copyInto(header, 0)
                "0000644\u0000".toByteArray().copyInto(header, 100)
                "%011o\u0000".format(bytes.size).toByteArray().copyInto(header, 124)
                header[156] = '0'.code.toByte()
                "ustar\u000000".toByteArray().copyInto(header, 257)
                "        ".toByteArray().copyInto(header, 148)
                val sum = header.sumOf { it.toInt() and 0xff }
                "%06o\u0000 ".format(sum).toByteArray().copyInto(header, 148)
                gz.write(header)
                gz.write(bytes)
                gz.write(ByteArray((BLOCK - bytes.size % BLOCK) % BLOCK))
            }
            gz.write(ByteArray(2 * BLOCK))
        }
    }.toByteArray()

    private companion object {
        const val BLOCK = 512
    }
}
