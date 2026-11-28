plugins {
    id("knotengruen.kmp-library")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
            implementation(libs.kotlinx.io.core)
        }
        // D48: the catalogs are not part of core-runtime; tests check the texts against Node-RED's
        commonTest.dependencies {
            implementation(project(":core-runtime-messages"))
        }
    }
}

// The module owning the opt-in runtime internals uses them freely (DECISIONS D37).
kotlin.compilerOptions.optIn.add("io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi")
