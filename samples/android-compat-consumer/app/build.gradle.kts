import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.valtechmobility.knotengruen.compat.consumer"
    compileSdk = 33

    defaultConfig {
        applicationId = "io.github.valtechmobility.knotengruen.compat.consumer"
        minSdk = 31
        targetSdk = 33
        versionCode = 1
        versionName = "0.1.0"
    }

    // the baseline: Java 8 bytecode
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // test app only: signed with the debug key so the R8 build can be installed on the AVD
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
    }
}

// the main build's version (gradle.properties `knotengruen.version`)
val knotengruen: String = Properties().apply {
    rootDir.resolve("../../gradle.properties").reader().use { load(it) }
}.getProperty("knotengruen.version") ?: error("knotengruen.version missing in the main build's gradle.properties")

/**
 * The baseline stack (D59): versions a consumer pins and cannot raise. Adding Knotengruen must not change any of
 * them (Gradle picks the highest requested version, so a higher one in our POMs would silently upgrade them).
 */
val pinned: Map<String, String> = mapOf(
    "org.jetbrains.kotlin:kotlin-stdlib" to "2.0.21",
    "org.jetbrains.kotlinx:kotlinx-coroutines-core" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-coroutines-android" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-coroutines-test" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-coroutines-test-jvm" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-core" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-core-jvm" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-json" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-json-jvm" to "1.7.3",
    "org.jetbrains.kotlinx:kotlinx-datetime" to "0.6.0-RC.2",
    "org.jetbrains.kotlinx:kotlinx-datetime-jvm" to "0.6.0-RC.2",
    "org.jetbrains.kotlinx:kotlinx-io-core" to "0.3.5",
    "org.jetbrains.kotlinx:kotlinx-io-core-jvm" to "0.3.5",
    "org.kotlincrypto.hash:sha2" to "0.5.1",
    "org.kotlincrypto.hash:sha2-jvm" to "0.5.1",
    "io.ktor:ktor-client-core" to "2.1.3",
    "io.ktor:ktor-client-core-jvm" to "2.1.3",
    "io.ktor:ktor-client-okhttp" to "2.1.3",
    "io.ktor:ktor-client-okhttp-jvm" to "2.1.3",
    "io.insert-koin:koin-core" to "3.5.6",
    "io.insert-koin:koin-core-jvm" to "3.5.6",
    "io.insert-koin:koin-android" to "3.5.6",
    "com.squareup.okhttp3:okhttp" to "4.12.0",
)

fun pin(module: String) = "$module:${pinned.getValue(module)}"

/** The library's stack without Knotengruen: the baseline every resolved version is compared with. */
val libraryStack: List<String> = listOf(
    "org.jetbrains.kotlinx:kotlinx-coroutines-android",
    "org.jetbrains.kotlinx:kotlinx-serialization-json",
    "org.jetbrains.kotlinx:kotlinx-datetime",
    "org.jetbrains.kotlinx:kotlinx-io-core",
    "org.kotlincrypto.hash:sha2",
    "io.insert-koin:koin-android",
    "io.ktor:ktor-client-core",
    "io.ktor:ktor-client-okhttp",
    "com.squareup.okhttp3:okhttp",
).map(::pin)

/** [libraryStack] alone, resolved like the release runtime classpath (same attributes). */
val libraryOnly: Configuration = configurations.create("libraryOnlyRuntimeClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
/**
 * a library whose Ktor 2.1 OkHttp engine brings OkHttp 4.9.3 — the library stack with a plain
 * `okhttp:4.9.3` requirement instead of 4.12.0, plus `knotengruen-nodes-network` — must keep OkHttp 4.9.3 (nodes-network
 * accepts strictly [4.9.3, 4.13) and only prefers 4.12.0).
 */
val okHttp49: Configuration = configurations.create("okHttp49RuntimeClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
}
afterEvaluate {
    val release = configurations.getByName("releaseRuntimeClasspath")
    release.attributes.keySet().forEach { key ->
        @Suppress("UNCHECKED_CAST")
        val k = key as Attribute<Any>
        libraryOnly.attributes.attribute(k, release.attributes.getAttribute(k)!!)
        okHttp49.attributes.attribute(k, release.attributes.getAttribute(k)!!)
    }
}

dependencies {
    // the baseline stack
    libraryStack.forEach {
        implementation(it)
        add(libraryOnly.name, it)
    }
    // the Kotlin plugin adds its stdlib to the app's classpaths, not to libraryOnly
    add(libraryOnly.name, pin("org.jetbrains.kotlin:kotlin-stdlib"))
    libraryStack.filter { !it.startsWith("com.squareup.okhttp3:") }.forEach { add(okHttp49.name, it) }
    add(okHttp49.name, "com.squareup.okhttp3:okhttp:4.9.3")
    add(okHttp49.name, pin("org.jetbrains.kotlin:kotlin-stdlib"))
    add(okHttp49.name, "io.github.valtechmobility:knotengruen-nodes-network:$knotengruen")

    // Knotengruen runtime and node modules (admin-embed, Ktor 2.1.3, is not part of this check)
    implementation("io.github.valtechmobility:knotengruen-runtime-embed:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-common:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-contrib:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-extra:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-function:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-sequence:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-network:$knotengruen")
    implementation("io.github.valtechmobility:knotengruen-nodes-host:$knotengruen")

    // The published test support in the app's unit tests (never on the app's classpath)
    testImplementation("io.github.valtechmobility:knotengruen-runtime-embed-testing:$knotengruen")
    testImplementation(kotlin("test-junit"))
}

/**
 * Adding Knotengruen raises none of the library's versions, brings no Ktor 3 / OkHttp 5 / newer Kotlin
 * stdlib, and every class Knotengruen brings into the app (its own and its dependencies') is Java 8 bytecode (class
 * file major <= 52).
 */
val verifyConsumerDependencies by tasks.registering {
    group = "verification"
    description = "Fails if Knotengruen raises a pinned version, brings Ktor 3 / OkHttp 5, or ships non-Java-8 classes."
    doLast {
        // resolve with the JDK's XML parser: with the build script's class loader as context class loader, JAXP finds
        // the old Xerces that AGP 7.4 brings, which rejects Gradle's secure-processing properties when reading the
        // SNAPSHOTs' maven-metadata.xml ("Property ... accessExternalSchema is not recognized")
        val thread = Thread.currentThread()
        val previousLoader = thread.contextClassLoader
        thread.contextClassLoader = ClassLoader.getSystemClassLoader()
        try {
            verifyDependencies()
        } finally {
            thread.contextClassLoader = previousLoader
        }
    }
}

fun verifyDependencies() {
    run {
        val problems = mutableListOf<String>()
        // every module of the library's own resolved stack keeps its version (also transitive ones: okio, atomicfu,
        // KotlinCrypto core, androidx, …)
        val baseline = libraryOnly.incoming.resolutionResult.allComponents
            .mapNotNull { it.moduleVersion }
            .associate { "${it.group}:${it.name}" to it.version }
        configurations.getByName("releaseRuntimeClasspath").incoming.resolutionResult.allComponents.forEach { c ->
            val id = c.moduleVersion ?: return@forEach
            val wanted = baseline["${id.group}:${id.name}"] ?: return@forEach
            if (id.version != wanted) {
                problems += "releaseRuntimeClasspath: ${id.group}:${id.name} raised $wanted -> ${id.version} " +
                    "(${c.selectionReason.descriptions.joinToString { it.description }})"
            }
        }
        val classpaths = listOf(
            "debugCompileClasspath",
            "debugRuntimeClasspath",
            "releaseCompileClasspath",
            "releaseRuntimeClasspath",
            "debugUnitTestRuntimeClasspath",
        )
        for (name in classpaths) {
            configurations.getByName(name).incoming.resolutionResult.allComponents.forEach { component ->
                val id = component.moduleVersion ?: return@forEach
                val module = "${id.group}:${id.name}"
                val reason = component.selectionReason.descriptions.joinToString { it.description }
                pinned[module]?.let { wanted ->
                    if (id.version != wanted) problems += "$name: $module raised $wanted -> ${id.version} ($reason)"
                }
                // The test support and kotlinx-coroutines-test stay on the unit test classpath
                val testOnly = id.name.startsWith("knotengruen-runtime-embed-testing") ||
                    id.name.startsWith("kotlinx-coroutines-test")
                if (testOnly && !name.contains("UnitTest")) problems += "$name: test library $module"
                if (id.group == "io.ktor" && !id.version.startsWith("2.")) {
                    problems += "$name: Ktor ${id.version} ($module)"
                }
                if (id.group == "com.squareup.okhttp3" && !id.version.startsWith("4.")) {
                    problems += "$name: OkHttp ${id.version} ($module)"
                }
                // kotlin-stdlib-jdk7/-jdk8 are empty since 1.8 (the library's own deps ask for 1.9.x): only 2.x counts
                val stdlib = id.group == "org.jetbrains.kotlin" && id.name.startsWith("kotlin-stdlib")
                if (stdlib && id.version.startsWith("2.") && id.version != "2.0.21") {
                    problems += "$name: $module ${id.version} ($reason)"
                }
            }
        }
        // class file versions of what Knotengruen brings into the app: our AARs' classes.jar and every library
        // reachable from them (the library's own dependencies, e.g. Koin's stately, are its own business)
        val runtime = configurations.getByName("releaseRuntimeClasspath")
        val ours = mutableSetOf<ComponentIdentifier>()
        val pending = runtime.incoming.resolutionResult.root.dependencies
            .filterIsInstance<ResolvedDependencyResult>()
            .map { it.selected }
            .filter { it.moduleVersion?.group == "io.github.valtechmobility" }
            .toMutableList()
        while (pending.isNotEmpty()) {
            val component = pending.removeAt(pending.size - 1)
            if (ours.add(component.id)) {
                pending += component.dependencies.filterIsInstance<ResolvedDependencyResult>().map { it.selected }
            }
        }
        // No Knotengruen artifact depends on kotlinx-datetime (the host may use any version, e.g. 0.7)
        val ourComponents = runtime.incoming.resolutionResult.allComponents.filter { it.id in ours }
        ourComponents.filter { it.moduleVersion?.group == "io.github.valtechmobility" }.forEach { component ->
            component.dependencies.filterIsInstance<ResolvedDependencyResult>()
                .mapNotNull { it.selected.moduleVersion }
                .filter { it.group == "org.jetbrains.kotlinx" && it.name.startsWith("kotlinx-datetime") }
                .forEach { problems += "${component.id} depends on ${it.group}:${it.name}:${it.version}" }
        }
        val classesJars = runtime.incoming.artifactView {
            attributes { attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar") }
        }.artifacts.artifacts.filter { it.id.componentIdentifier in ours }
        classesJars.forEach { artifact ->
            ZipFile(artifact.file).use { zip ->
                val newer = zip.entries().asSequence()
                    .filter { it.name.endsWith(".class") && !it.name.startsWith("META-INF/") }
                    .filter { entry ->
                        val header = zip.getInputStream(entry).use { it.readNBytes(8) }
                        ((header[6].toInt() and 0xff) shl 8 or (header[7].toInt() and 0xff)) > 52
                    }
                    .map { it.name }
                    .toList()
                if (newer.isNotEmpty()) {
                    problems += "${artifact.id.componentIdentifier}: ${newer.size} classes newer than Java 8, " +
                        "e.g. ${newer.first()}"
                }
            }
        }
        // OkHttp 4.9.3 next to Knotengruen resolves and stays 4.9.3
        val okHttp49Result = okHttp49.incoming.resolutionResult
        okHttp49Result.allDependencies.filterIsInstance<UnresolvedDependencyResult>().forEach {
            problems += "okHttp49RuntimeClasspath: ${it.attempted} unresolved: ${it.failure.message}"
        }
        val okHttpVersions = okHttp49Result.allComponents.mapNotNull { it.moduleVersion }
            .filter { it.group == "com.squareup.okhttp3" && it.name == "okhttp" }
            .map { it.version }
        if (okHttpVersions != listOf("4.9.3")) {
            problems += "okHttp49RuntimeClasspath: okhttp $okHttpVersions instead of 4.9.3"
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Consumer check failed:\n  " + problems.joinToString("\n  "))
        }
        logger.lifecycle(
            "Consumer dependencies OK: no pinned version raised, no Ktor 3 / OkHttp 5, OkHttp 4.9.3 kept, " +
                "${classesJars.size} class archives of Knotengruen and its dependencies with Java 8 bytecode"
        )
    }
}
