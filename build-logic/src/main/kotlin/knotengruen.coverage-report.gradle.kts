// Root project only: merged coverage report over all library modules (for Sonar) and the collected
// detekt reports. Kover 0.6.1: `./gradlew coverageReport` writes build/reports/kover/report.xml (line,
// branch and instruction counters) from the modules' Kover binary reports (jvmTest) over their jvm main classes and
// prints the line coverage (CoverageReports.kt: why not Kover's merged report).

val coveredModules = listOf(
    ":admin-api", ":admin-embed", ":core-model", ":core-runtime", ":mustache", ":nodes-common", ":nodes-contrib",
    ":nodes-extra", ":nodes-function", ":nodes-host", ":nodes-network", ":nodes-sequence", ":runtime-embed",
    ":runtime-embed-testing", ":testkit",
    ":conformance-tests",
)

tasks.register<CoverageVerify>("coverageReport") {
    group = "verification"
    description = "Merged line/branch coverage of the library modules' jvm tests (build/reports/kover/report.xml)"
    coveredModules.forEach { path ->
        val p = project(path)
        binaryReports.from(p.layout.buildDirectory.file("kover/jvmTest.ic"))
        dependsOn("$path:jvmTest")
        if (path != ":conformance-tests") {
            classes.from(p.layout.buildDirectory.dir("classes/kotlin/jvm/main"))
            dependsOn("$path:compileKotlinJvm")
            listOf("commonMain", "jvmMain", "jvmAndroidMain").forEach { sources.from(p.file("src/$it/kotlin")) }
        }
    }
    excludedClasses.set(KOVER_EXCLUDED_CLASSES.toList())
    minLinePercent.set(0)
    xmlReport.set(layout.buildDirectory.file("reports/kover/report.xml"))
}

val detektModules = coveredModules + listOf(":host-node-runtime", ":samples:android-demo", ":samples:android-service")

tasks.register<Copy>("detektCollect") {
    group = "verification"
    description = "Collects every module's detekt HTML/XML report under build/collected/detekt."
    detektModules.forEach { path ->
        val name = path.removePrefix(":").replace(':', '-')
        dependsOn("$path:detekt")
        from(project(path).layout.buildDirectory.dir("reports/detekt")) {
            include("detekt.html", "detekt.xml")
            rename("detekt\\.(.*)", "$name.$1")
        }
    }
    into(layout.buildDirectory.dir("collected/detekt"))
}
