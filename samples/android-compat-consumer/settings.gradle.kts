// Standalone consumer build: the baseline toolchain — Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21,
// Java 8 bytecode, compileSdk 33, minSdk 31, with the library's own pinned dependencies — consuming the Knotengruen
// artifacts published to <repo root>/build/repo (`./gradlew publishAllPublicationsToLocalRepoRepository` in the main
// build; see verify.sh). Not part of the main build on purpose: it must resolve the published artifacts exactly like
// an external library or app.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven {
            name = "knotengruenLocal"
            url = uri(providers.gradleProperty("knotengruen.repo").getOrElse(file("../../build/repo").absolutePath))
            content { includeGroup("io.github.valtechmobility") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "android-compat-consumer"
include(":app")
