// root
plugins {
    id("knotengruen.coverage-report")
    alias(libs.plugins.nexus.publish)
}

// ---- Maven Central (D64) ----------------------------------------------------------------------------------
// The release workflow (.github/workflows/publish.yml) runs `publishToSonatype closeAndReleaseSonatypeStagingRepository`
// with -Pknotengruen.version=<release tag without the leading v> and the signing key; the modules' publications
// (knotengruen.kmp-library) go to one staging repository on the Central Portal's OSSRH staging API, which is then
// closed and released. Credentials come from the environment only (MAVEN_USERNAME / MAVEN_PASSWORD). The plugin reads the root project's group and version (release vs snapshot).
group = "io.github.valtechmobility"
version = knotengruenVersion.get()

nexusPublishing {
    // Names the staging repository; the publish workflow's dry run finds it by this text to drop it again
    // (tools/publishing/drop-staged-deployment.sh).
    repositoryDescription.set(knotengruenVersion.map { "io.github.valtechmobility:knotengruen:$it" })
    repositories {
        sonatype {
            nexusUrl.set(uri("https://ossrh-staging-api.central.sonatype.com/service/local/"))
            snapshotRepositoryUrl.set(uri("https://central.sonatype.com/repository/maven-snapshots/"))
            username.set(providers.environmentVariable("MAVEN_USERNAME"))
            password.set(providers.environmentVariable("MAVEN_PASSWORD"))
        }
    }
}

// Every Maven Central task depends on it (here and in knotengruen.kmp-library): a release is a plain x.y.z[-qualifier]
// version, never -SNAPSHOT, and signed.
val releasePublicationCheck = tasks.register(RELEASE_PUBLICATION_CHECK) {
    group = "publishing"
    description = "Refuses a Maven Central publication of a -SNAPSHOT or malformed version or without a signing key."
    val releaseVersion = knotengruenVersion
    val signingKeyId = providers.gradleProperty(SIGNING_KEY_ID_PROPERTY)
    doLast { checkReleasePublication(releaseVersion.get(), signingKeyId.isPresent) }
}
tasks.matching { it.name.endsWith("SonatypeStagingRepository") }.configureEach { dependsOn(releasePublicationCheck) }

// R-BUILD-22: publishes all library modules to build/repo and builds the standalone consumers with the
// baseline toolchain (Gradle 8.4, Kotlin 2.0.21; AGP 7.4.0, Java 8, compileSdk 33, minSdk 31 for Android) and
// pinned dependencies, failing if we raise any of them: samples/android-compat-consumer (debug + R8 release APK) and
// samples/js-compat-consumer (Kotlin/JS IR executable on Node.js running a flow from our js klibs). Not part of `check`
// (it resolves that toolchain from the network); run it before merging changes to gradle/libs.versions.toml,
// build-logic, or a published module's dependencies or public API.
val publishForConsumers = provider {
    subprojects.filter { it.plugins.hasPlugin("maven-publish") }
        .map { "${it.path}:publishAllPublicationsToLocalRepoRepository" }
}
val jsCompatConsumerCheck = tasks.register<Exec>("jsCompatConsumerCheck") {
    group = "verification"
    description = "Kotlin/JS consumer compatibility check: samples/js-compat-consumer/verify.sh"
    val script = layout.projectDirectory.file("samples/js-compat-consumer/verify.sh").asFile
    workingDir(layout.projectDirectory)
    commandLine("bash", script.absolutePath)
    environment("KNOTENGRUEN_SKIP_PUBLISH", "1")
    // publish inside this build: a nested ./gradlew on the same checkout would compete for its locks
    dependsOn(publishForConsumers)
    outputs.upToDateWhen { false }
}
tasks.register<Exec>("compatConsumerCheck") {
    group = "verification"
    description = "Android and Kotlin/JS consumer compatibility checks"
    val script = layout.projectDirectory.file("samples/android-compat-consumer/verify.sh").asFile
    workingDir(layout.projectDirectory)
    commandLine("bash", script.absolutePath)
    environment("KNOTENGRUEN_SKIP_PUBLISH", "1")
    // task paths, resolved lazily: no other project's tasks are realised while configuring this one
    dependsOn(publishForConsumers, jsCompatConsumerCheck)
    outputs.upToDateWhen { false }
}

// Inventory entries must name existing files; every module's skippedTestsCheck runs it.
registerSkippedTestsInventoryCheck()

// Versioned git hooks (tools/git-hooks/pre-commit: invisible characters + ktlintFormat). Run once per clone;
// core.hooksPath is shared by all worktrees of the clone.
tasks.register<Exec>("installGitHooks") {
    group = "build setup"
    description = "Points git core.hooksPath to tools/git-hooks"
    workingDir(layout.projectDirectory)
    commandLine("git", "config", "core.hooksPath", "tools/git-hooks")
}

// Public readiness (gate step): no internal references (personal paths, e-mail addresses, internal hosts, AVD names,
// optional private deny list) in tracked files; tools/public-release/README.md. A private deny list lives outside the
// repository: -Pknotengruen.privateDenyList=<file> or KNOTENGRUEN_PRIVATE_DENY_LIST (without it only the generic rules
// run). The self-test plants findings for every rule.
val publicReadinessCheckSelfTest = tasks.register<Exec>("publicReadinessCheckSelfTest") {
    group = "verification"
    description = "Self-test of the public readiness check."
    workingDir(layout.projectDirectory)
    commandLine("bash", "tools/public-release/check-test.sh")
    outputs.upToDateWhen { false }
}
tasks.register<Exec>("publicReadinessCheck") {
    group = "verification"
    description = "Fails on internal references in tracked files: generic rules + optional private deny list."
    dependsOn(publicReadinessCheckSelfTest)
    workingDir(layout.projectDirectory)
    val privateList = providers.gradleProperty("knotengruen.privateDenyList")
    commandLine(
        listOf("bash", "tools/public-release/check.sh") +
            (privateList.orNull?.let { listOf("--private-list", it) } ?: emptyList()),
    )
    outputs.upToDateWhen { false }
}

// D48: every runtime artifact check (library modules, the knotengruen-runtime npm tarball, the headless
// sample APK) in one task.
tasks.register(RUNTIME_ARTIFACTS_CHECK) {
    group = "verification"
    description = "Runs every runtimeArtifactsCheck (no editor content, D48) and klibPathsCheck."
    dependsOn(subprojects.map { p -> p.tasks.matching { it.name == RUNTIME_ARTIFACTS_CHECK } })
    // And no published klib contains the build machine's absolute paths
    dependsOn(subprojects.map { p -> p.tasks.matching { it.name == KLIB_PATHS_CHECK } })
}

// No Ktor on the jvm/android runtime classpath of any runtime module (admin modules exempt).
tasks.register(NO_KTOR_RUNTIME_CHECK) {
    group = "verification"
    description = "Runs every noKtorRuntimeCheck: Android/JVM runtime modules do not depend on Ktor."
    dependsOn(subprojects.map { p -> p.tasks.matching { it.name == NO_KTOR_RUNTIME_CHECK } })
}

// R-BUILD-32: LICENSE + NOTICE (and third-party licences) in every published artifact; the self-test plants
// archives without NOTICE and checks that the scanner reports them.
val legalFilesCheckSelfTest = tasks.register<LegalFilesCheckSelfTest>("legalFilesCheckSelfTest") {
    group = "verification"
    description = "Plant test of the legal files check (archives without NOTICE must fail)."
    report.set(layout.buildDirectory.file("reports/legalFilesCheckSelfTest.txt"))
}
// The licence inventory parses downloaded POMs without DTDs / external entities.
val pomParserSelfTest = tasks.register<PomParserSelfTest>("pomParserSelfTest") {
    group = "verification"
    description = "Checks that the licence inventory's POM parser rejects external entities (XXE)."
    report.set(layout.buildDirectory.file("reports/pomParserSelfTest.txt"))
}
tasks.register(LEGAL_FILES_CHECK) {
    group = "verification"
    description = "Runs every legalFilesCheck: published jars, AARs, klibs and npm tarballs carry LICENSE and NOTICE."
    dependsOn(legalFilesCheckSelfTest)
    dependsOn(pomParserSelfTest)
    dependsOn(subprojects.map { p -> p.tasks.matching { it.name == LEGAL_FILES_CHECK } })
}

// Generated dependency licences in docs/LICENSES.md (`licenceInventory` rewrites, `licenceInventoryCheck`
// verifies; both resolve POMs and need the npm packages assembled).
registerLicenceInventory()

// R-BUILD-31: coverage per test level under build/reports/coverage (not part of `check`).
registerCoverageByLevel()
