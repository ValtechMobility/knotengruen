// Knotengruen's own node types (DECISIONS D46). Node behaviour only (D48): the editor side is nodes-extra-editor,
// the texts are nodes-extra-messages.
plugins {
    id("knotengruen.kmp-library")
}

// The version test compares ExtraNodes.VERSION with gradle.properties `knotengruen.version` (testkit RepoPaths).
testsReadRepoFiles("gradle.properties")

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
            implementation(project(":nodes-extra-messages"))
        }
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(project(":core-runtime"))
            implementation(libs.kotlinx.io.core) // temp userDir for the localfilesystem store
        }
    }
}
