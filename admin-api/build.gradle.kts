plugins {
    id("knotengruen.kmp-library")
}

// Tests read the reference Node-RED packages (editor-client, nodes; `npm ci` in
// tools/reference) through testkit RepoPaths (KNOTENGRUEN_REPO_ROOT): no absolute paths compiled into tests.
testsReadRepoFiles(
    "tools/reference/node_modules/@node-red/editor-client",
    "tools/reference/node_modules/@node-red/nodes"
)

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.websockets)
            implementation(libs.kotlinx.io.core)
        }
        commonTest {
            dependencies {
                implementation(project(":testkit"))
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.websockets)
            }
        }
    }
}
