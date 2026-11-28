// Test support for hosts embedding Knotengruen (virtual time, the `test` node type). Published for the hosts'
// test classpaths (jvm, android, js); the conformance testkit (`:testkit`) stays unpublished and internal.
plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":runtime-embed"))
            // api: TestCoroutineScheduler appears in public signatures; the hosts use it in their tests anyway
            api(libs.coroutines.test)
        }
        commonTest.dependencies {
            implementation(project(":nodes-common"))
            implementation(project(":nodes-function"))
        }
    }
}
