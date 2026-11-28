// npm package `knotengruen-runtime` (DECISIONS D15, D55): JS facade over runtime-embed with all node modules.
plugins {
    id("knotengruen.js-package")
}

kotlin {
    js {
        // moduleName: set by knotengruen.js-package before nodejs() (KGP 2.0 requires that order)
        useCommonJs()
    }
    sourceSets {
        jsMain.dependencies {
            api(project(":runtime-embed"))
            implementation(project(":nodes-common"))
            implementation(project(":nodes-function"))
            implementation(project(":nodes-sequence"))
            implementation(project(":nodes-network"))
            implementation(project(":nodes-host"))
            implementation(project(":nodes-contrib"))
            implementation(project(":nodes-extra"))
        }
    }
}

// ---- npm package (moved here from the removed :host-node-admin) -----------------------------------------
// build/npm/package: `lib/` = this module's whole-program production library (knotengruen-runtime.js), README, LICENSE,
// NOTICE, THIRD-PARTY-LICENSES (D22), the .d.ts (generated + src/jsMain/typescript/types.d.ts) and package.json;
// `npmPack` writes the tarball to build/npm. The Node.js admin package (knotengruen-admin, CLI `knotengruen`) is not
// part of the repository for now (Ktor 2.1.3 has no js server).

/** Assembles the knotengruen-runtime package from the production library (see above). */
abstract class AssembleNpmPackage : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val programDir: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val readme: RegularFileProperty

    /** LICENSE, NOTICE, THIRD-PARTY-LICENSES (copied to the package root). */
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val legal: DirectoryProperty

    @get:Input
    abstract val version: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun assemble() {
        val program = programDir.get().asFile
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val main = program.resolve("$RUNTIME.js")
        // no npm dependencies (kotlinx-datetime and its @js-joda/core removed); any listed in
        // NPM_DEPENDENCIES would get the version Kotlin declares
        val kotlinDependencies = program.resolve("package.json").readText()
        val dependencies = NPM_DEPENDENCIES.associateWith { name ->
            Regex(""""${Regex.escape(name)}"\s*:\s*"([^"]+)"""").find(kotlinDependencies)?.groupValues?.get(1)
                ?: error("$name is missing from the Kotlin/JS package.json")
        }
        val externalRequires = Regex("""require\('([^.][^']*)'\)""").findAll(main.readText()).map { it.groupValues[1] }
            .filter { !it.startsWith("node:") && it !in NODE_BUILTINS }.toSet()
        check(externalRequires == NPM_DEPENDENCIES) {
            "runtime package requires $externalRequires, declared $NPM_DEPENDENCIES"
        }
        val pkg = out.resolve("package")
        main.copyTo(pkg.resolve("lib/$RUNTIME.js"))
        pkg.resolve("$RUNTIME.d.ts").writeText(
            program.resolve("$RUNTIME.d.ts").readText() +
                sources.get().asFile.resolve("typescript/types.d.ts").readText()
        )
        readme.get().asFile.copyTo(pkg.resolve("README.md"))
        legal.get().asFile.copyRecursively(pkg)
        val files = listOf("lib", "$RUNTIME.d.ts", "README.md", "LICENSE", "NOTICE", "THIRD-PARTY-LICENSES")
        pkg.resolve("package.json").writeText(
            """
            |{
            |  "name": "$RUNTIME",
            |  "version": "${version.get()}",
            |  "description": "$DESCRIPTION",
            |  "keywords": ["knotengruen", "flow", "kotlin"],
            |  "license": "Apache-2.0",
            |  "author": "Valtech Mobility GmbH",
            |  "main": "lib/$RUNTIME.js",
            |  "types": "$RUNTIME.d.ts",
            |  "files": [${files.joinToString { "\"$it\"" }}],
            |  "engines": { "node": ">=18" },
            |  "dependencies": {
            |${dependencies.entries.joinToString(",\n") { (k, v) -> "    \"$k\": \"$v\"" }}
            |  }
            |}
            |
            """.trimMargin()
        )
    }

    private companion object {
        const val RUNTIME = "knotengruen-runtime"
        const val DESCRIPTION = "Knotengruen: flow runtime built with Kotlin Multiplatform for flows compatible with " +
            "Node-RED® 5.0.8, embeddable in Node.js applications"
        val NPM_DEPENDENCIES = emptySet<String>()
        val NODE_BUILTINS = setOf("fs", "path", "os", "http", "https", "net", "tls", "crypto", "url", "util") +
            setOf("events", "stream", "buffer", "zlib", "child_process", "dns", "process")
    }
}

// default: the project version (gradle.properties `knotengruen.version`)
val npmVersion = providers.gradleProperty("knotengruen.npmVersion").orElse(knotengruenVersion)

// LICENSE + NOTICE + THIRD-PARTY-LICENSES (D22); also what legalFilesCheck expects in the tarball.
val npmLegal = tasks.register<Sync>("npmLegal") {
    from(
        rootProject.layout.projectDirectory.file("LICENSE"),
        rootProject.layout.projectDirectory.file("NOTICE"),
        rootProject.layout.projectDirectory.file("THIRD-PARTY-LICENSES")
    )
    into(layout.buildDirectory.dir("npm/legal"))
}

val assembleNpmPackages = tasks.register<AssembleNpmPackage>("assembleNpmPackages") {
    group = "npm"
    description = "Assembles the knotengruen-runtime package in build/npm/packages."
    dependsOn("jsNodeProductionLibraryDistribution", npmLegal)
    programDir.set(layout.buildDirectory.dir("dist/js/productionLibrary"))
    sources.set(layout.projectDirectory.dir("src/jsMain"))
    readme.set(layout.projectDirectory.file("README.md"))
    legal.set(layout.buildDirectory.dir("npm/legal"))
    version.set(npmVersion)
    outputDir.set(layout.buildDirectory.dir("npm/packages"))
}

tasks.register<Exec>("npmPack") {
    group = "npm"
    description = "Packs the npm package into build/npm (needs `npm` on the PATH)."
    dependsOn(assembleNpmPackages)
    val packages = layout.buildDirectory.dir("npm/packages")
    val destination = layout.buildDirectory.dir("npm").get().asFile.absolutePath
    inputs.dir(packages)
    outputs.file(layout.buildDirectory.zip(npmVersion) { d, v -> d.file("npm/knotengruen-runtime-$v.tgz") })
    workingDir(packages)
    commandLine("npm", "pack", "--pack-destination", destination, "./package")
}

// Out-of-tree consumer test: installs the tarball into a temp project, runs samples/node-consumer/consumer.test.js and
// type-checks consumer-types.ts with the typescript the Kotlin plugin installs (root kotlinNpmInstall).
tasks.register<Exec>("consumerTest") {
    group = "verification"
    description = "Runs samples/node-consumer against the packed tarball."
    dependsOn("npmPack", ":kotlinNpmInstall")
    val sample = rootProject.layout.projectDirectory.dir("samples/node-consumer")
    val npmDir = layout.buildDirectory.dir("npm").get().asFile
    val version = npmVersion.get()
    val tsc = rootProject.layout.buildDirectory.file("js/node_modules/typescript/bin/tsc").get().asFile
    inputs.dir(sample)
    outputs.upToDateWhen { false }
    workingDir(sample)
    commandLine(
        "node",
        "run.js",
        npmDir.resolve("knotengruen-runtime-$version.tgz").absolutePath,
        tsc.absolutePath
    )
}

tasks.named("check") { dependsOn("consumerTest") }

// The consumer test's tests live outside the module (their skips need a reason too).
skippedTestsAlsoScan("samples/node-consumer", "*.test.js")

val npmTarball = files(layout.buildDirectory.zip(npmVersion) { d, v -> d.file("npm/knotengruen-runtime-$v.tgz") })
    .builtBy("npmPack")

// D48: the knotengruen-runtime tarball contains no editor content.
registerRuntimeArtifactsCheck(npmTarball)

// R-BUILD-32: the tarball carries LICENSE, NOTICE, THIRD-PARTY-LICENSES.
registerLegalFilesCheck(
    npmTarball,
    files(layout.buildDirectory.dir("npm/legal")).builtBy(npmLegal),
    prefix = "package/"
)
