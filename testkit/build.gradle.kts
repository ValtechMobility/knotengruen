plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-runtime"))
            api(libs.coroutines.test)
            implementation(libs.kotlinx.io.core)
        }
    }
}

// Conformance cases are read at test time (testkit RepoPaths): re-run the tests when they change.
testsReadRepoFiles("conformance/cases")
