// Kotlin embedding API (DECISIONS D14, D17, D18): runs flows without the HTTP admin API. Must not depend on Ktor,
// admin-api or any nodes-* module (node modules are opt-in for hosts); tests use the node modules.
plugins {
    id("knotengruen.kmp-library")
}

group = "io.github.valtechmobility"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-runtime"))
            // D48: Node-RED's en-US catalogs for the default entry point (KnotengruenMessages.Default); hosts using
            // KnotengruenMessages.None may exclude it
            implementation(project(":core-runtime-messages"))
            implementation(libs.kotlincrypto.hash.sha2)
            implementation(libs.kotlinx.io.core)
        }
        commonTest.dependencies {
            implementation(project(":nodes-common"))
            implementation(project(":nodes-function"))
            implementation(project(":nodes-host")) // multi-runtime test (D36); nodes-host depends on runtime-embed
        }
    }
}

// D48: a plain JVM host using KnotengruenMessages.None may exclude the *-messages artifacts; this runs the keys test
// with them removed from the test classpath (they are never loaded on that path).
val jvmTestCompilation = kotlin.jvm().compilations["test"]
val jvmTestWithoutMessages = tasks.register<Test>("jvmTestWithoutMessages") {
    group = "verification"
    description = "Runs KnotengruenMessages.None tests without the *-messages artifacts on the classpath (D48)."
    testClassesDirs = jvmTestCompilation.output.classesDirs
    val messageModules = rootProject.subprojects.map { it.name }.filter { it.endsWith("-messages") }
    classpath = files(jvmTestCompilation.output.allOutputs, jvmTestCompilation.runtimeDependencyFiles)
        .filter { file -> messageModules.none { file.name.startsWith("$it-") || file.name == "$it.jar" } }
    systemProperty("knotengruen.withoutMessages", "true")
    filter {
        includeTestsMatching("io.github.valtechmobility.knotengruen.runtime.embed.KnotengruenMessagesTest.without*")
        includeTestsMatching("io.github.valtechmobility.knotengruen.runtime.embed.WithoutMessagesClasspathTest")
    }
}
tasks.named("check") { dependsOn(jvmTestWithoutMessages) }
