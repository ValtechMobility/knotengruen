plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        // jvm and android share the java.time zone adapter (KnotengruenTimeZone)
        jvmMain { kotlin.srcDir("src/jvmAndroidMain/kotlin") }
        androidMain { kotlin.srcDir("src/jvmAndroidMain/kotlin") }
        commonMain.dependencies {
            // api: JsonElement, Json and DeserializationStrategy appear in public signatures (KgJson.fromJsonElement,
            // KgValue.toJsonElement, NodeConfig.decode)
            api(libs.serialization.json)
        }
    }
}

// KnotengruenBuild.VERSION from gradle.properties `knotengruen.version` (generated under build/, not linted).
val generateBuildVersion = tasks.register<GenerateBuildVersion>("generateBuildVersion") {
    group = "build"
    description = "Generates KnotengruenBuild (the project version) from gradle.properties."
    libraryVersion.set(knotengruenVersion)
    packageName.set("io.github.valtechmobility.knotengruen.core.model")
    outputDir.set(layout.buildDirectory.dir("generated/buildVersion/commonMain/kotlin"))
}

kotlin.sourceSets.named("commonMain") { kotlin.srcDir(generateBuildVersion.flatMap { it.outputDir }) }
