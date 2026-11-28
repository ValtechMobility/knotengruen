// Sample: Node-RED runtime in a long-running Android service (DECISIONS D14). Not published.
plugins {
    id("knotengruen.android-app")
}

android {
    namespace = "io.github.valtechmobility.knotengruen.samples.service"
    defaultConfig {
        applicationId = "io.github.valtechmobility.knotengruen.samples.service"
    }
}

dependencies {
    implementation(project(":runtime-embed"))
    implementation(project(":nodes-host"))
    implementation(project(":nodes-common"))
    implementation(project(":nodes-contrib"))
    implementation(project(":nodes-extra"))
    implementation(project(":nodes-function"))
    implementation(project(":nodes-sequence"))
    implementation(project(":nodes-network"))
    implementation(libs.coroutines.core)
}

// D48: the headless service app contains no editor content. The debug APK is scanned (not shrunk by R8,
// so everything the runtime and node modules ship is in it).
registerRuntimeArtifactsCheck(
    files(layout.buildDirectory.file("outputs/apk/debug/android-service-debug.apk")).builtBy("assembleDebug")
)
