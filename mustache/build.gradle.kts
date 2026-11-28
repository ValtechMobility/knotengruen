// mustache.js 4.2.0 port, shared by the template node (nodes-function) and templated URLs in
// http request (nodes-network), so that node modules do not depend on each other.
plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
        }
    }
}
