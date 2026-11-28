// Kotlin/JS consumer check with the baseline toolchain and shape — Gradle 8.4 (wrapper), Kotlin 2.0.21,
// a KMP library with jvm() and js(IR) { nodejs(); binaries.executable(); generateTypeScriptDefinitions() }, its pinned
// kotlinx/KotlinCrypto versions and Ktor 2.1.3 (js client with the npm packages it needs on Node.js) — consuming the
// Knotengruen js klibs from <repo root>/build/repo. `verify.sh` runs `verifyConsumerDependencies` (no pinned version
// raised, no Ktor 3, no Kotlin stdlib other than 2.0.21, no test library on a main classpath), the jvm and js tests of
// the published test support and the Node.js program (inject -> debug flow, prints CONSUMER OK).
import java.util.Properties

plugins {
    kotlin("multiplatform") version "2.0.21"
}

// the main build's version (gradle.properties `knotengruen.version`)
val knotengruenVersion: String = Properties().apply {
    rootDir.resolve("../../gradle.properties").inputStream().use { load(it) }
}.getProperty("knotengruen.version") ?: error("knotengruen.version missing in the main build's gradle.properties")

/** The baseline stack (D59): adding Knotengruen must not raise any of these. */
val pinned: Map<String, String> = mapOf(
    "org.jetbrains.kotlinx:kotlinx-coroutines-core" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-coroutines-test" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-core" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-json" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-datetime" to "0.6.0-RC.2",
    "org.jetbrains.kotlinx:kotlinx-io-core" to "0.3.5",
    "org.kotlincrypto.hash:sha2" to "0.5.1",
    "io.ktor:ktor-client-js" to "2.1.3",
)

fun pin(module: String) = "$module:${pinned.getValue(module)}"

kotlin {
    jvm()
    js(IR) {
        nodejs()
        binaries.executable()
        generateTypeScriptDefinitions()
    }
    sourceSets {
        commonMain.dependencies {
            implementation(pin("org.jetbrains.kotlinx:kotlinx-coroutines-core"))
            implementation(pin("org.jetbrains.kotlinx:kotlinx-serialization-json"))
            implementation(pin("org.jetbrains.kotlinx:kotlinx-datetime"))
            implementation(pin("org.jetbrains.kotlinx:kotlinx-io-core"))
            implementation(pin("org.kotlincrypto.hash:sha2"))
            implementation("io.github.valtechmobility:knotengruen-runtime-embed:$knotengruenVersion")
            implementation("io.github.valtechmobility:knotengruen-nodes-common:$knotengruenVersion")
            implementation("io.github.valtechmobility:knotengruen-nodes-function:$knotengruenVersion")
            implementation("io.github.valtechmobility:knotengruen-nodes-network:$knotengruenVersion")
        }
        // The published test support in the consumer's tests (jvm + js)
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("io.github.valtechmobility:knotengruen-runtime-embed-testing:$knotengruenVersion")
        }
        jsMain.dependencies {
            implementation(pin("io.ktor:ktor-client-js"))
            // what Ktor 2.1.3's js client needs on Node.js (baseline)
            implementation(npm("node-fetch", "^1.0.0"))
            implementation(npm("ws", "^5.0.0"))
        }
    }
}

val verifyConsumerDependencies by tasks.registering {
    group = "verification"
    description = "Fails if Knotengruen raises a pinned version, brings Ktor 3 or a Kotlin stdlib other than 2.0.21."
    val classpaths = listOf(
        "jsCompileClasspath",
        "jsRuntimeClasspath",
        "jvmCompileClasspath",
        "jvmRuntimeClasspath",
        "jsTestRuntimeClasspath",
        "jvmTestRuntimeClasspath",
    ).map { configurations.named(it) }
    val mainClasspaths = setOf("jsCompileClasspath", "jsRuntimeClasspath", "jvmCompileClasspath", "jvmRuntimeClasspath")
    doLast {
        val problems = mutableListOf<String>()
        var knotengruen = 0
        classpaths.forEach { cfg ->
            val name = cfg.name
            cfg.get().incoming.resolutionResult.allComponents.forEach components@{ component ->
                val id = component.moduleVersion ?: return@components
                val module = "${id.group}:${id.name.removeSuffix("-js").removeSuffix("-jvm")}"
                val reason = component.selectionReason.descriptions.joinToString { it.description }
                if (id.group == "io.github.valtechmobility") knotengruen++
                // The test support and kotlinx-coroutines-test stay off the main classpaths
                val testOnly = id.name.startsWith("knotengruen-runtime-embed-testing") ||
                    id.name.startsWith("kotlinx-coroutines-test")
                if (name in mainClasspaths && testOnly) problems += "$name: test library ${id.group}:${id.name}"
                pinned[module]?.let { wanted ->
                    if (id.version != wanted) problems += "$name: $module raised $wanted -> ${id.version} ($reason)"
                }
                if (id.group == "io.ktor" && !id.version.startsWith("2.")) problems += "$name: Ktor ${id.version}"
                if (id.group == "org.jetbrains.kotlin" && id.name.startsWith("kotlin-stdlib") &&
                    id.version.startsWith("2.") && id.version != "2.0.21"
                ) {
                    problems += "$name: $module ${id.version} ($reason)"
                }
            }
        }
        check(knotengruen > 0) { "no Knotengruen artifacts resolved" }
        if (problems.isNotEmpty()) throw GradleException("Consumer dependency problems:\n" + problems.joinToString("\n"))
        println("Consumer dependencies OK: no pinned version raised, no Ktor 3, kotlin-stdlib 2.0.21")
    }
}
