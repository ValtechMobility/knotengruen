// Acceptance tests (DECISIONS D39): Cucumber-JVM features mirroring the `@acceptance` scenarios of
// docs/superpowers/specs/*.md, run against the real runtime through the Kotlin embedding API. JVM only, not published,
// no production code (hence no Kover rule). See README.md.
plugins {
    id("knotengruen.jvm-test-module")
}

dependencies {
    testImplementation(project(":runtime-embed"))
    testImplementation(project(":nodes-common"))
    testImplementation(project(":nodes-contrib"))
    testImplementation(project(":nodes-extra"))
    testImplementation(project(":nodes-function"))
    testImplementation(project(":nodes-sequence"))
    testImplementation(project(":nodes-network"))
    testImplementation(project(":nodes-host"))
    testImplementation(project(":admin-embed"))
    testImplementation(project(":testkit"))
    testImplementation(libs.kotlinx.io.core)
    testImplementation(libs.coroutines.test)
    testImplementation(kotlin("test"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.cucumber.java)
    testImplementation(libs.cucumber.junit.platform.engine)
    testImplementation(libs.junit.platform.suite)
    testImplementation(libs.truth)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Files the scenarios read at run time (testkit RepoPaths): the editor/nodes packages served by the admin scenarios.
testsReadRepoFiles(
    "tools/reference/node_modules/@node-red/editor-client",
    "tools/reference/node_modules/@node-red/nodes"
)

// The Cucumber HTML report (junit-platform.properties) is an output of the test task, restored from the build cache.
tasks.named<Test>("test") { outputs.file(layout.buildDirectory.file("reports/cucumber.html")) }

// Every `@acceptance` scenario of the specs has a feature scenario with the same title and vice versa, except the
// entries of pending.txt.
val acceptanceCoverageCheck = tasks.register<AcceptanceCoverageCheck>("acceptanceCoverageCheck") {
    group = "verification"
    description = "Fails when the specs' @acceptance scenarios and the Cucumber features differ (see pending.txt)"
    specs.from(rootProject.fileTree("docs/superpowers/specs") { include("*.md") })
    features.from(fileTree("src/test/resources/features") { include("**/*.feature") })
    pending.set(layout.projectDirectory.file("pending.txt"))
    report.set(layout.buildDirectory.file("reports/acceptance-coverage.txt"))
}
tasks.named("check") { dependsOn(acceptanceCoverageCheck) }
