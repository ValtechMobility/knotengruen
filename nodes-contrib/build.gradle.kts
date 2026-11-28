// Ports of community node packages (DECISIONS D47): node-red-contrib-throttle and -counter. Node behaviour only
// (D48): the packages' editor files are served by nodes-contrib-editor, the texts are nodes-contrib-messages.
plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
            implementation(project(":nodes-contrib-messages"))
        }
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(project(":core-runtime"))
            implementation(project(":nodes-common")) // catch / complete nodes in tests and conformance cases
        }
    }
}

// Conformance cases are read at test time (testkit RepoPaths).
testsReadRepoFiles("conformance/cases")
