// Admin wiring: serves the stock Node-RED editor and Admin API (admin-api) on top of an embedded Knotengruen
// (runtime-embed). Used by the Android demo app (jvm/android only); production runtimes do not need it
// (D15).
plugins {
    id("knotengruen.kmp-library")
    // src/commonTest/editor fixtures -> TestEditorFiles (proves the convention on jvm and android)
    id("knotengruen.editor-assets")
}

group = "io.github.valtechmobility"

// Tests read the reference Node-RED packages (editor-client, nodes; `npm ci` in tools/reference) through testkit
// RepoPaths (KNOTENGRUEN_REPO_ROOT): no absolute paths compiled into tests.
testsReadRepoFiles(
    "tools/reference/node_modules/@node-red/editor-client",
    "tools/reference/node_modules/@node-red/nodes",
    "admin-embed/src/commonTest/editor",
    // Context endpoints recorded from the reference runtime (admin-embed/contract/record-context.js)
    "admin-embed/src/commonTest/fixtures"
)

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":admin-api"))
            api(project(":runtime-embed"))
            implementation(project(":nodes-common"))
            // D48: the editor side of the non-core node sets (each depends on its runtime module)
            implementation(project(":nodes-host-editor"))
            implementation(project(":nodes-contrib-editor"))
            api(project(":nodes-extra-editor")) // MapTiles in KnotengruenAdminConfig (R-EXTRA-18)
            implementation(libs.kotlinx.io.core)
        }
        commonTest {
            dependencies {
                implementation(project(":testkit"))
                implementation(project(":nodes-function"))
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.websockets)
            }
        }
    }
}

// Manual editor smoke tests: ./gradlew :admin-embed:runDevServer [-Pport=18803] [-PuserDir=/tmp/x] (see DevServer.kt).
tasks.register<JavaExec>("runDevServer") {
    val compilation = kotlin.jvm().compilations["test"]
    dependsOn(compilation.compileTaskProvider)
    classpath = files(compilation.output.allOutputs, compilation.runtimeDependencyFiles)
    mainClass.set("io.github.valtechmobility.knotengruen.admin.embed.DevServerKt")
    environment(REPO_ROOT_ENV, rootDir.absolutePath)
    args = listOfNotNull(
        providers.gradleProperty("port").orNull ?: "18803",
        providers.gradleProperty("userDir").orNull
    )
}
