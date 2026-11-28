// Host bridge nodes `host in` / `host out` (DECISIONS D17a). Node behaviour only (D48): the editor side is
// nodes-host-editor, the texts are nodes-host-messages.
plugins {
    id("knotengruen.kmp-library")
}

group = "io.github.valtechmobility"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":runtime-embed"))
            implementation(project(":nodes-host-messages"))
        }
        commonTest.dependencies {
            implementation(project(":nodes-common"))
            implementation(project(":nodes-function"))
        }
    }
}
