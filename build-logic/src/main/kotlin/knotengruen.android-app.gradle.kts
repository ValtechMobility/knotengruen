// Convention for the Android sample apps under samples/ (plain app modules, AGP 7.4 + Kotlin Android plugin).
// Applied from build-logic so AGP is loaded once, in the same classloader as the KMP library plugin.

import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("knotengruen.lint")
}

android {
    // Same as the KMP libraries (knotengruen.kmp-library); their AARs declare minCompileSdk = 33.
    compileSdk = 33
    defaultConfig {
        minSdk = 26
        targetSdk = 33
        versionCode = 1
        versionName = knotengruenVersion.get() // gradle.properties `knotengruen.version`
    }
    // The sample apps compile with Java 17; the KMP libraries they use are Java 8 bytecode.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Samples only: release builds are signed with the debug key so they install for size/R8 checks.
            signingConfig = signingConfigs.getByName("debug")
        }
        // R8-processed like release but debuggable, so adb `run-as` checks (device-check.sh) work on shrunk code.
        create("minified") {
            initWith(getByName("release"))
            isDebuggable = true
        }
    }
}

// JDK 17: AGP 7.4's JdkImageTransform (jlink for Java 9+ sources) does not support JDK 21
kotlin {
    jvmToolchain(17)
    compilerOptions { jvmTarget = JvmTarget.JVM_17 }
}
