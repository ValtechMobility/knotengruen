import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest

plugins {
    id("knotengruen.kmp-library")
}

// Test-only certificates (a throw-away CA and a localhost server certificate signed by it), see testcerts/; tests read
// them and the conformance cases at run time (testkit RepoPaths).
testsReadRepoFiles("conformance/cases", "nodes-network/src/commonTest/testcerts")

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":core-model"))
            implementation(libs.kotlincrypto.hash.md)
            implementation(libs.kotlincrypto.hash.sha2)
            implementation(project(":mustache")) // templated URLs
        }
        commonTest {
            dependencies {
                implementation(project(":testkit"))
                implementation(project(":core-runtime"))
                implementation(libs.kotlinx.io.core)
            }
        }
        // jvm and android share the OkHttp transport (no jvm+android intermediate source set exists). OkHttp is
        // `api`: hosts pass their own OkHttpClient (HttpTransports.okHttp). No Ktor on these classpaths (D53,
        // noKtorRuntimeCheck): host apps may use any Ktor version.
        jvmMain {
            kotlin.srcDir("src/jvmAndroidMain/kotlin")
            dependencies {
                api(libs.okhttp) // strictly [4.9.3,4.13), prefer 4.12.0 (catalog, D32)
            }
        }
        androidMain {
            kotlin.srcDir("src/jvmAndroidMain/kotlin")
            dependencies {
                api(libs.okhttp) // strictly [4.9.3,4.13), prefer 4.12.0 (catalog, D32)
            }
        }
        jvmTest { kotlin.srcDir("src/jvmAndroidTest/kotlin") }
        named("androidUnitTest") { kotlin.srcDir("src/jvmAndroidTest/kotlin") }
    }
}

// Node's fetch() only trusts the bundled/system CAs; the test CA is added for the test process only.
// Set when the task starts, so the absolute path is not a task input (DIST-3).
val testCa = layout.projectDirectory.file("src/commonTest/testcerts/test-ca.pem").asFile.absolutePath
tasks.withType<KotlinJsTest>().configureEach {
    val ca = testCa // a local copy: lambdas must not capture the build script (configuration cache)
    doFirst { (this as KotlinJsTest).environment("NODE_EXTRA_CA_CERTS", ca) }
}

// OkHttp is accepted from 4.9.3 (e.g. what a host's Ktor 2.1 OkHttp engine brings). The jvm
// tests also run with that lowest version: same test classes, runtime classpath with OkHttp (and its okio) at 4.9.3.
val okHttpMinimum = "4.9.3"
val jvmMainCompilation = kotlin.jvm().compilations["main"]
val jvmTestCompilation = kotlin.jvm().compilations["test"]
val okHttpMinimumClasspath: Configuration = configurations.create("jvmTestOkHttpMinimumRuntimeClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
    extendsFrom(configurations.getByName("jvmTestRuntimeClasspath"))
    resolutionStrategy.eachDependency {
        if (requested.group == "com.squareup.okhttp3" && requested.name == "okhttp") {
            useVersion(okHttpMinimum)
            because("the lowest OkHttp version nodes-network accepts (D60)")
        }
    }
}
afterEvaluate {
    val testRuntime = configurations.getByName("jvmTestRuntimeClasspath")
    testRuntime.attributes.keySet().forEach { key ->
        @Suppress("UNCHECKED_CAST")
        val k = key as Attribute<Any>
        okHttpMinimumClasspath.attributes.attribute(k, testRuntime.attributes.getAttribute(k)!!)
    }
}
val jvmTestOkHttpMinimum = tasks.register<Test>("jvmTestOkHttpMinimum") {
    group = "verification"
    description = "Runs the jvm tests with OkHttp $okHttpMinimum, the lowest version nodes-network accepts."
    testClassesDirs = jvmTestCompilation.output.classesDirs
    classpath = files(
        jvmTestCompilation.output.allOutputs,
        jvmMainCompilation.output.allOutputs,
        okHttpMinimumClasspath
    )
    systemProperty("knotengruen.expectedOkHttpVersion", okHttpMinimum)
}
kover { instrumentation { excludeTasks += "jvmTestOkHttpMinimum" } }
tasks.named("check") { dependsOn(jvmTestOkHttpMinimum) }
