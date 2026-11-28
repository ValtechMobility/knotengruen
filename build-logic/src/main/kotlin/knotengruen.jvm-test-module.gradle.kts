// Convention for JVM-only test modules that are never published (D39: acceptance-tests): Kotlin/JVM on the JUnit
// Platform with the plan-049 gate checks (KNOTENGRUEN_REPO_ROOT, skippedTestsCheck, no test task without tests) and
// lint.

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("knotengruen.lint")
    // The Kover agent records the acceptance level for the root coverageByLevel task (no rule here)
    id("org.jetbrains.kotlinx.kover")
}

kotlin {
    jvmToolchain(21)
}

kover {
    configureKoverEngine(this)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }

provideRepoRootToTests()
registerSkippedTestsCheck()
failTestTasksWithoutTests()
