// Convention for npm packages built from Kotlin/JS (DECISIONS D15, D55): a js(nodejs)-only module whose library
// binary is the package; the JS facade lives in jsMain (it adapts Kotlin APIs to Promises, callbacks and plain
// JS objects, so there is nothing to share with other targets).

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("knotengruen.lint")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
fun lib(alias: String) = libs.findLibrary(alias).get()

kotlin {
    js {
        // npm package name `knotengruen-<x>` of module `host-node-<x>`; KGP 2.0 needs it before nodejs()
        moduleName = "knotengruen-" + project.name.removePrefix("host-node-")
        nodejs()
        binaries.library()
        generateTypeScriptDefinitions()
    }

    sourceSets {
        jsMain.dependencies {
            implementation(lib("coroutines-core"))
        }
        jsTest.dependencies {
            implementation(kotlin("test"))
            implementation(lib("coroutines-test"))
            implementation(lib("kotest-assertions"))
            implementation(lib("turbine"))
        }
    }
}


// Tests find repository files via KNOTENGRUEN_REPO_ROOT (RepoTestFiles.kt); test skips need a
// reason in gradle/skipped-tests.txt; a test task that runs no tests fails (TestGate.kt).
provideRepoRootToTests()
registerSkippedTestsCheck()
failTestTasksWithoutTests()
