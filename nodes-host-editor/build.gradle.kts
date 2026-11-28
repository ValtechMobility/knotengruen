// Editor side of the host bridge nodes (DECISIONS D48): node definitions, help and editor catalog of the
// `knotengruen-host/host` set. Pulled in only by the admin artifacts (admin-embed, knotengruen-admin); a headless
// runtime depends on nodes-host alone.
plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":nodes-host"))
        }
    }
}
