// Lint (DECISIONS D31, D45): ktlint and detekt fail the build, using the committed .editorconfig (ktlint) and
// detekt.yml (on top of detekt's defaults); invisibleCharsCheck rejects literal invisible characters.
// Applied by every convention plugin.
// Reports: build/reports/{ktlint,detekt}/ per module; detekt reports are also collected under
// <root>/build/collected/detekt/<module>.{html,xml} by the root task `detektCollect`.

import io.gitlab.arturbosch.detekt.Detekt
import org.jlleitschuh.gradle.ktlint.reporter.ReporterType

plugins {
    id("org.jlleitschuh.gradle.ktlint")
    id("io.gitlab.arturbosch.detekt")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

ktlint {
    // The baseline ktlint engine version; the code style comes from .editorconfig
    version.set(libs.findVersion("ktlint").get().requiredVersion)
    ignoreFailures.set(false)
    reporters {
        reporter(ReporterType.PLAIN)
        reporter(ReporterType.CHECKSTYLE)
    }
    filter {
        exclude { it.file.path.contains("${File.separator}build${File.separator}") }
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(rootProject.file("detekt.yml"))
    ignoreFailures = false
    // production sources only: tests are excluded (baseline setup)
    source.setFrom(
        fileTree("src") {
            include("*/kotlin/**/*.kt", "*/java/**/*.kt")
            exclude("*Test/**", "test/**", "androidTest/**")
        },
    )
}

// detekt 1.23.5 analyses with its own Kotlin compiler (1.9.22); keep the Kotlin Gradle plugin from aligning it to the
// project's Kotlin version
configurations.matching { it.name == "detekt" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") useVersion("1.9.22")
    }
}

tasks.withType<Detekt>().configureEach {
    reports {
        html.required.set(true)
        xml.required.set(true)
        txt.required.set(false)
        sarif.required.set(false)
        md.required.set(false)
    }
}

// Literal invisible / space-like characters (BOM, NBSP, zero-width, line/paragraph separators, ...) in Kotlin
// sources are silently destroyed by editors and formatters (053: ktlintFormat dropped a BOM). Write them as escapes:
// `\uXXXX` in strings, chars and comments, `${'\uXXXX'}` in raw strings. Same set as tools/git-hooks/pre-commit
// (incl. bidi controls U+202A-202E, U+2066-2069, U+061C) — keep in sync.
val invisibleCharsCheck by tasks.registering {
    group = "verification"
    description = "Fails on literal invisible characters in Kotlin sources (use \\uXXXX escapes)."
    val sources = fileTree("src") { include("**/*.kt", "**/*.kts") }
    inputs.files(sources).withPropertyName("sources").withPathSensitivity(PathSensitivity.RELATIVE)
    val root = rootDir
    val marker = layout.buildDirectory.file("invisibleCharsCheck/ok")
    outputs.file(marker)
    doLast {
        val invisible = Regex("[\\u00A0\\u00AD\\u061C\\u1680\\u180E\\u2000-\\u200F\\u2028-\\u202F\\u205F-\\u2069\\u3000\\uFEFF]")
        val hits = sources.files.sorted().flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                invisible.find(line)?.let { m ->
                    "%s:%d:%d U+%04X".format(file.relativeTo(root), i + 1, m.range.first + 1, m.value[0].code)
                }
            }
        }
        if (hits.isNotEmpty()) {
            throw GradleException("Literal invisible characters (write them as \\uXXXX escapes):\n" + hits.joinToString("\n"))
        }
        marker.get().asFile.apply { parentFile.mkdirs() }.writeText("ok")
    }
}
tasks.matching { it.name == "check" }.configureEach { dependsOn(invisibleCharsCheck) }
