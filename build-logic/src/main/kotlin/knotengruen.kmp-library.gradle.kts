// Convention for every shared module: jvm (dev/test/coverage), android, js(nodejs).
// D59, extended to js: the whole build uses the baseline toolchain — Kotlin 2.0.21, AGP 7.4.0,
// Gradle 8.4 — so the published jvm/android artifacts and js klibs work in it without raising any of its dependencies
// (samples/android-compat-consumer, samples/js-compat-consumer): Java 8 bytecode, the catalog's baseline versions on
// every target.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.android.library")
    id("org.jetbrains.kotlinx.kover")
    `maven-publish`
    signing
    id("knotengruen.lint")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
val hasJsTarget = project.name !in JVM_ANDROID_ONLY_MODULES
fun lib(alias: String) = libs.findLibrary(alias).get()

// D55 coordinates; artifacts go to build/repo (publishAllPublicationsToLocalRepoRepository) and, in the release
// workflow, to Maven Central (root nexus publish plugin, publishToSonatype).
group = "io.github.valtechmobility"
version = knotengruenVersion.get() // gradle.properties `knotengruen.version`

android {
    namespace = "io.github.valtechmobility.knotengruen." + project.name.replace("-", ".")
    // The AARs declare minCompileSdk 33 (AGP writes compileSdk): baseline consumers compile with 33.
    compileSdk = 33
    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

// Android host tests run once, on the release variant (the published one), like the former single host test task.
androidComponents {
    beforeVariants(selector().withBuildType("debug")) { it.enableUnitTest = false }
}

kotlin {
    jvmToolchain(21)

    jvm {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_1_8
            // compile against the JDK 8 API (the toolchain is 21): no JDK 9+ members (e.g. List.removeFirst)
            freeCompilerArgs.add("-Xjdk-release=1.8")
        }
    }

    // AGP 7.4 (the baseline toolchain) has no KMP Android library plugin: classic com.android.library with
    // androidTarget(); host tests are the release/debug unit tests (androidUnitTest source set).
    androidTarget {
        publishLibraryVariants("release")
        compilerOptions {
            jvmTarget = JvmTarget.JVM_1_8
        }
    }

    // The admin modules (Ktor 2.1.3 has no js server) are jvm/android only
    if (hasJsTarget) {
        js {
            nodejs {
                // mocha's 2 s default per test is too short on slower machines (CI runners) for the aggregated
                // conformance tests; modules with real servers set their own longer timeout
                testTask { useMocha { timeout = "60s" } }
            }
            binaries.library()
            // Source paths in the klib relative to the repository root, not the build machine's absolute
            // paths (reproducible across checkouts; checked by klibPathsCheck). The root path becomes a task input,
            // so this compile task is not relocatable in the build cache.
            compilations.named("main") {
                compileTaskProvider.configure {
                    compilerOptions.freeCompilerArgs.addAll(klibRelativePathArgs(rootDir.absolutePath))
                }
            }
        }
    }

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
        // kotlin.io.encoding.Base64 is still experimental in Kotlin 2.0 (stable since 2.2, same API)
        optIn.add("kotlin.io.encoding.ExperimentalEncodingApi")
    }

    sourceSets {
        commonMain.dependencies {
            // api: Flow, Job etc. appear in public signatures (e.g. Knotengruen.uncaughtErrors); with implementation a
            // consumer gets "Cannot access class 'Flow'" (found by samples/android-compat-consumer)
            api(lib("coroutines-core"))
            implementation(lib("serialization-json"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(lib("coroutines-test"))
            implementation(lib("kotest-assertions"))
            implementation(lib("turbine"))
        }
        // D43: JVM-only test libraries; kotlin.test runs on the JUnit Platform (kotlin-test-junit5)
        listOf(jvmTest.get(), getByName("androidUnitTest")).forEach { sourceSet ->
            sourceSet.dependencies {
                implementation(kotlin("test-junit5"))
                implementation(project.dependencies.platform(lib("junit-bom")))
                implementation(lib("junit-jupiter"))
                runtimeOnly(lib("junit-platform-launcher"))
                implementation(lib("truth"))
                implementation(lib("mockk"))
            }
        }
    }
}

// Kotlin/JS 2.0 rejects test names with spaces (NAME_CONTAINS_ILLEGAL_CHARS); the ported test files
// suppress it per file, the compiler's warning about that suppression is silenced in test compilations only.
kotlin.targets.configureEach {
    compilations.configureEach {
        if (name.contains("test", ignoreCase = true)) {
            compileTaskProvider.configure {
                compilerOptions.freeCompilerArgs.add("-Xdont-warn-on-error-suppression")
            }
        }
    }
}

// D43: JVM and Android host tests on the JUnit Platform
tasks.withType<Test>().configureEach { useJUnitPlatform() }

// The Kover agent records jvmTest; `coverageVerify` (run by `koverVerify` and `check`) renders
// the report over the jvm main classes and enforces 80 % line coverage (CoverageReports.kt explains why Kover's own
// report tasks are not used). The Android unit tests run the same common tests and are not instrumented.
kover {
    configureKoverEngine(this)
    instrumentation {
        excludeTasks += setOf("testDebugUnitTest", "testReleaseUnitTest")
    }
}
registerCoverageVerify(minLinePercent = 80)

// ---- Publishing: local file repository <root>/build/repo, Maven Central (root), D22 licence + NOTICE ----
// Test-only modules are not published.
val published = project.name !in UNPUBLISHED_MODULES

// Maven Central requires a javadoc jar next to every artifact; Kotlin has no javadoc, so each publication gets an
// empty one (D64) carrying only the legal files. One jar per publication (own file name): a shared
// jar would give every publication the same signature file, which Gradle rejects as an undeclared task dependency.
val publicationNames = listOfNotNull("kotlinMultiplatform", "jvm", "js".takeIf { hasJsTarget }, "androidRelease")
val javadocJars = publicationNames.associateWith { "${it}JavadocJar" }
javadocJars.forEach { (publication, task) ->
    tasks.register<Jar>(task) {
        description = "Empty javadoc jar of the $publication publication (Maven Central requirement)."
        archiveAppendix.set(publication)
        archiveClassifier.set("javadoc")
    }
}

// LICENSE + NOTICE + THIRD-PARTY-LICENSES inside every published archive (jvm jar, the AAR's classes.jar, klib,
// metadata and sources jars), under a module-specific path so that apps packaging several Knotengruen
// artifacts get no duplicate-resource conflicts.
val legalDir = layout.buildDirectory.dir("generated/legal")
val legalPath = "META-INF/io.github.valtechmobility.knotengruen/${project.name}"
val copyLegal = tasks.register<Copy>("copyLegalFiles") {
    from(
        rootProject.layout.projectDirectory.file("LICENSE"),
        rootProject.layout.projectDirectory.file("NOTICE"),
        // Full licence texts of the ported MIT/ISC/BSD code credited in NOTICE
        rootProject.layout.projectDirectory.file("THIRD-PARTY-LICENSES")
    )
    into(legalDir.map { it.dir(legalPath) })
}
if (published) {
    kotlin.sourceSets.named("jvmMain") { resources.srcDir(files(legalDir).builtBy(copyLegal)) }
    // classic Android library plugin: Java resources of the AAR come from the Android `main` source set
    android.sourceSets.getByName("main").resources.srcDir(legalDir.get().asFile)
    tasks.matching { it.name.startsWith("process") && it.name.endsWith("JavaRes") }.configureEach { dependsOn(copyLegal) }
    // The archives that do not package jvmMain/androidMain resources
    val otherArchives =
        setOf("jsJar", "allMetadataJar", "sourcesJar", "jvmSourcesJar", "jsSourcesJar", "androidReleaseSourcesJar") +
            javadocJars.values
    tasks.withType<AbstractArchiveTask>().matching { it.name in otherArchives }.configureEach {
        from(files(legalDir).builtBy(copyLegal))
    }
}

publishing {
    repositories {
        maven {
            name = "localRepo"
            url = uri(rootProject.layout.buildDirectory.dir("repo"))
        }
    }
    publications.withType<MavenPublication>().configureEach {
        val javadocJar = javadocJars[name] ?: throw GradleException("${project.path}: no javadoc jar for $name")
        artifact(tasks.named(javadocJar))
        pom {
            name.set("Knotengruen ${project.name}")
            description.set("Knotengruen: Kotlin Multiplatform flow runtime for flows compatible with Node-RED® 5.0.8: ${project.name}")
            licenses {
                license {
                    name.set("Apache-2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    distribution.set("repo")
                }
            }
            // Copyright holder (D52; replaces the contributors holder of D40),
            // as in NOTICE
            organization {
                name.set("Valtech Mobility GmbH")
            }
            url.set(REPOSITORY_URL)
            scm {
                url.set(REPOSITORY_URL)
                connection.set("scm:git:$REPOSITORY_URL.git")
                developerConnection.set("scm:git:$REPOSITORY_URL.git")
            }
            developers {
                developer {
                    id.set("valtechmobility")
                    name.set("Valtech Mobility GmbH")
                    organization.set("Valtech Mobility GmbH")
                }
            }
        }
    }
}

// D55: artifact ids knotengruen-<module>; the Kotlin plugin names the publications after the project
// (root `<module>`, targets `<module>-jvm`, `-android`, `-js`) and sets their artifact ids while configuring the
// targets, so the prefix is added after evaluation. Project dependencies resolve to these coordinates.
afterEvaluate {
    publishing.publications.withType<MavenPublication>().configureEach {
        if (!artifactId.startsWith(ARTIFACT_PREFIX)) artifactId = ARTIFACT_PREFIX + artifactId
    }
}

if (!published) {
    tasks.withType<AbstractPublishToMaven>().configureEach { enabled = false }
}

// Signed publications (.asc next to every artifact, Maven Central requirement) only when a key is given: the release
// workflow passes -Psigning.keyId / signing.password / signing.secretKeyRingFile (Gradle's default signatory, keys
// from the CI secrets); local builds, compatConsumerCheck and the gate publish unsigned. The root
// releasePublicationCheck refuses a Maven Central publication without a key.
if (published && providers.gradleProperty(SIGNING_KEY_ID_PROPERTY).isPresent) {
    signing { sign(publishing.publications) }
}
// The modules' Maven Central publish tasks (root nexus publish plugin) also refuse snapshots and unsigned releases.
tasks.matching { it.name.endsWith("ToSonatypeRepository") }.configureEach { dependsOn(":$RELEASE_PUBLICATION_CHECK") }

// R-BUILD-32: every published artifact contains LICENSE + NOTICE (and an editor module's third-party
// licences) under META-INF/io.github.valtechmobility.knotengruen/<module>/ — checked in `check` against the legal
// directory.
if (published) {
    afterEvaluate {
        val archives = listOfNotNull(
            "jvmJar",
            "bundleReleaseAar",
            "jsJar".takeIf { hasJsTarget },
            "allMetadataJar",
            "sourcesJar",
            "jvmSourcesJar",
            "jsSourcesJar".takeIf { hasJsTarget },
            "androidReleaseSourcesJar",
        ) + javadocJars.values
        val missing = archives.filter { it !in tasks.names }
        check(missing.isEmpty()) { "${project.path}: published archive tasks not found: $missing" }
        registerLegalFilesCheck(archives.map { tasks.named(it) }, files(legalDir).builtBy(copyLegal))
    }
}

// External components of the published runtime classpaths, for the generated licence inventory
// (root `licenceInventory`, docs/LICENSES.md).
if (published) registerDependencyComponents()

// Published libraries declare their API explicitly (visibility and return types).
if (published) {
    kotlin.explicitApi()
}

// Tests find repository files via KNOTENGRUEN_REPO_ROOT (RepoTestFiles.kt); test skips need a
// reason in gradle/skipped-tests.txt; a test task that runs no tests fails (TestGate.kt).
provideRepoRootToTests()
registerSkippedTestsCheck()
failTestTasksWithoutTests()

// D48: runtime modules ship no editor content; their jvm jar, AAR and klib — and the published
// metadata and sources jars — are scanned in `check`.
if (!isEditorOrTestModule(project)) {
    afterEvaluate {
        val published = listOf("allMetadataJar", "sourcesJar", "jvmSourcesJar", "jsSourcesJar", "androidReleaseSourcesJar")
        registerRuntimeArtifactsCheck(
            tasks.named("jvmJar"),
            tasks.named("bundleReleaseAar"),
            *listOfNotNull(tasks.named("jsJar").takeIf { hasJsTarget }).toTypedArray(),
            *published.filter { it in tasks.names }.map { tasks.named(it) }.toTypedArray()
        )
    }
}

// The published js klib and the metadata jar (commonMain klibs) contain no absolute path of the build
// machine (relative source paths, see the js target above).
if (published && hasJsTarget) {
    afterEvaluate { registerKlibPathsCheck(tasks.named("jsJar"), tasks.named("allMetadataJar")) }
}

// Java 8 bytecode in the jvm jar and the AAR of every published module.
if (published) {
    afterEvaluate { registerClassFileVersionCheck(tasks.named("jvmJar"), tasks.named("bundleReleaseAar")) }
}

// Runtime modules have no Ktor on their jvm/android runtime classpath (host apps may use another Ktor
// major version); admin and test modules are exempt.
if (!isEditorOrTestModule(project)) registerNoKtorRuntimeCheck()
