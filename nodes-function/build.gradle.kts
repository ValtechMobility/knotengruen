plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
            implementation(project(":mustache"))
        }
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(project(":core-runtime"))
        }
    }
}

// Conformance cases are read at test time (testkit RepoPaths): re-run the tests when they change.
testsReadRepoFiles("conformance/cases")
