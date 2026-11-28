// Message catalogs of the contrib node ports (namespaces <npm package>/<set>; texts as the packages hard-code them)
// (DECISIONS D48): data only; the node code refers to the texts by key.
plugins {
    id("knotengruen.kmp-library")
    id("knotengruen.messages")
}

messages {
    objectName.set("ContribMessages")
}

kotlin {
    sourceSets {
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(libs.kotlinx.io.core)
        }
    }
}

// The tests compare the texts with the packages' sources (testkit RepoPaths).
testsReadRepoFiles(
    "tools/reference/node_modules/node-red-contrib-throttle",
    "tools/reference/node_modules/node-red-contrib-counter"
)
