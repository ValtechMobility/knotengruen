// Kotlin/JS consumer with the baseline toolchain (Gradle 8.4, Kotlin 2.0.21, JS IR nodejs) and its
// pinned kotlinx versions, consuming the Knotengruen js klibs from <repo root>/build/repo (or -Pknotengruen.repo).
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        maven {
            name = "knotengruenLocal"
            url = uri(providers.gradleProperty("knotengruen.repo").getOrElse(file("../../build/repo").absolutePath))
            content { includeGroup("io.github.valtechmobility") }
        }
        mavenCentral()
    }
}

rootProject.name = "js-compat-consumer"
