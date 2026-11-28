import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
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

// Baseline consumers (D59) compile to Java 8 bytecode, so our jvm jars and AARs must too (jvmTarget 1.8 and
// -Xjdk-release=1.8 in knotengruen.kmp-library). samples/android-compat-consumer checks the published closure;
// this check keeps every module's own archives honest in `check`.

/** Name of the per-module check task (wired into `check`). */
const val CLASS_FILE_VERSION_CHECK: String = "classFileVersionCheck"

/** Class file major version of Java 8. */
const val JAVA_8_CLASS_FILE_MAJOR: Int = 52

/** Fails if a `.class` entry of the jars/AARs (incl. an AAR's classes.jar and libs/ jars) is newer than [maxMajor]. */
@CacheableTask
abstract class ClassFileVersionCheck : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val archives: ConfigurableFileCollection

    @get:Input
    abstract val maxMajor: Property<Int>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val findings = archives.files.flatMap { file ->
            file.inputStream().use { scan(it, file.name) }
        }
        report.get().asFile.apply { parentFile.mkdirs() }.writeText(findings.joinToString("") { "$it\n" })
        if (findings.isNotEmpty()) {
            throw GradleException(
                "Class files newer than major ${maxMajor.get()} (Java 8):\n" +
                    findings.take(MAX_LISTED).joinToString("\n") { "  $it" } +
                    if (findings.size > MAX_LISTED) "\n  … ${findings.size - MAX_LISTED} more" else ""
            )
        }
    }

    private fun scan(input: InputStream, path: String): List<String> {
        val findings = mutableListOf<String>()
        val zip = ZipInputStream(input)
        while (true) {
            val entry = zip.nextEntry ?: break
            val name = entry.name
            when {
                // multi-release jars may carry newer classes for newer JDKs; module-info is never loaded on Java 8
                name.startsWith("META-INF/versions/") || name.endsWith("module-info.class") -> Unit
                name.endsWith(".class") -> {
                    val header = zip.readNBytes(HEADER_SIZE)
                    if (header.size < HEADER_SIZE) {
                        findings += "$path!/$name: truncated class file"
                        continue
                    }
                    val major = (header[MAJOR_HIGH].toInt() and BYTE_MASK) shl BITS_PER_BYTE or
                        (header[MAJOR_LOW].toInt() and BYTE_MASK)
                    if (major > maxMajor.get()) findings += "$path!/$name: major $major"
                }
                name.endsWith(".jar") -> findings += scan(zip, "$path!/$name")
            }
        }
        return findings
    }

    private companion object {
        const val HEADER_SIZE = 8
        const val MAJOR_HIGH = 6
        const val MAJOR_LOW = 7
        const val BYTE_MASK = 0xff
        const val BITS_PER_BYTE = 8
        const val MAX_LISTED = 20
    }
}

/** Registers [CLASS_FILE_VERSION_CHECK] over [archives] (jvm jar, AAR) and adds it to `check`. */
fun Project.registerClassFileVersionCheck(vararg archives: TaskProvider<*>) {
    val task = tasks.register<ClassFileVersionCheck>(CLASS_FILE_VERSION_CHECK) {
        group = "verification"
        description = "Fails if a class file in this module's jvm jar or AAR is newer than Java 8."
        this.archives.from(archives)
        maxMajor.set(JAVA_8_CLASS_FILE_MAJOR)
        report.set(layout.buildDirectory.file("reports/$CLASS_FILE_VERSION_CHECK.txt"))
    }
    tasks.named("check") { dependsOn(task) }
}
