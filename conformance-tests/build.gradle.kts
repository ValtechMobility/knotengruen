// Test-only module: runs every conformance case (conformance/cases/**) with ALL node modules registered in the real
// runtime, on jvm, android host and node. See AggregateConformanceTest; the Admin API cases (conformance/admin/**) run
// in AdminConformanceTest. No production code, hence no Kover rule.

import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.testing.AbstractTestTask
import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsRootExtension
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest
import org.jetbrains.kotlin.gradle.targets.js.testing.mocha.KotlinMocha
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit

plugins {
    id("knotengruen.kmp-library")
}

val testCertsDir = rootProject.layout.projectDirectory.dir("nodes-network/src/commonTest/testcerts")
val serverDir = layout.buildDirectory.dir("http-test-server")
val summaryDir = layout.buildDirectory.dir("conformance-summary")

kotlin {
    js {
        nodejs {
            // one test runs all cases (some with wall-clock gaps); mocha's 2 s default is far too short
            // the convention configures mocha (60 s); raise its timeout on the configured framework
            testTask { (testFramework as KotlinMocha).timeout = "600s" }
        }
    }
    sourceSets {
        commonTest.dependencies {
            implementation(project(":testkit"))
            implementation(project(":core-runtime"))
            implementation(project(":nodes-common"))
            implementation(project(":nodes-contrib"))
            implementation(project(":nodes-function"))
            implementation(project(":nodes-network"))
            implementation(project(":nodes-sequence"))
            implementation(libs.kotlinx.io.core)
        }
        // Admin API conformance: the real admin on a real runtime, driven over HTTP and /comms — jvm and
        // Android host only (the admin modules have no js target: Ktor 2.1.3 has no js server)
        jvmTest {
            kotlin.srcDir("src/jvmAndroidTest/kotlin")
            dependencies {
                implementation(project(":admin-embed"))
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.websockets)
            }
        }
        named("androidUnitTest") {
            kotlin.srcDir("src/jvmAndroidTest/kotlin")
            dependencies {
                implementation(project(":admin-embed"))
                implementation(libs.ktor.client.cio)
                implementation(libs.ktor.client.websockets)
            }
        }
    }
}

// Repository files the tests read at run time (testkit RepoPaths, DIST-3): the cases, the allowlist, the
// http test server and its certificates (also used by the server and the trust stores).
testsReadRepoFiles(
    "conformance/cases",
    // Admin API cases + goldens, and the editor packages the admin serves
    "conformance/admin",
    "tools/reference/node_modules/@node-red/editor-client",
    "tools/reference/node_modules/@node-red/nodes",
    "conformance/expected-failures.json",
    "tools/corpus/http-test-server.js",
    "nodes-network/src/commonTest/testcerts",
    // ApiMappingTest compares docs/reference/api-mapping.md with the reference sources' public API
    "docs/reference/api-mapping.md",
    "docs/reference/compatibility.md",
    "docs/user/embedding.md",
    "docs/user/migration.md",
    "README.md",
    "tools/reference/node_modules/node-red/lib/red.js",
    "tools/reference/node_modules/node-red/settings.js",
    "tools/reference/node_modules/@node-red/util/lib",
    "tools/reference/node_modules/@node-red/runtime/lib",
    "tools/reference/node_modules/@node-red/registry/lib",
    "tools/reference/node_modules/@node-red/editor-api/lib",
    "tools/reference/node_modules/@node-red/nodes/core"
)

// MarkdownLinksTest checks the relative links and anchors of every Markdown file in the repository
val markdownFiles = fileTree(rootProject.layout.projectDirectory) {
    include("**/*.md")
    exclude("**/build/**", "**/node_modules/**", "**/.gradle/**", "**/.git/**", "**/.kotlin/**", "tools/reference/**")
}
tasks.withType<AbstractTestTask>().configureEach {
    inputs.files(markdownFiles).withPropertyName("markdownFiles").withPathSensitivity(PathSensitivity.RELATIVE)
}

/**
 * Runs `tools/corpus/http-test-server.js` (http + https with the test-only certificates) on free ports for the
 * duration of the build; [close] stops it when the build ends, also on failure. The server exits by itself when
 * our end of its stdin closes (EXIT_ON_STDIN_END), so it cannot outlive a killed Gradle daemon either.
 * The ports (or why the server is unavailable) are written to `server.json` for the tests.
 */
abstract class HttpTestServer :
    BuildService<HttpTestServer.Params>,
    AutoCloseable {
    interface Params : BuildServiceParameters {
        val node: Property<String>
        val script: RegularFileProperty
        val certsDir: DirectoryProperty
        val outputDir: DirectoryProperty
    }

    private var process: Process? = null
    private var started = false

    @Synchronized
    fun ensureStarted() {
        if (started) return
        started = true
        val out = parameters.outputDir.get().asFile.apply { mkdirs() }
        val info = out.resolve("server.json")
        val (http, https) = freePort() to freePort()
        val certs = parameters.certsDir.get().asFile
        val result = try {
            val p = ProcessBuilder(parameters.node.get(), parameters.script.get().asFile.absolutePath)
                .redirectErrorStream(true)
                .redirectOutput(out.resolve("server.log"))
                .apply {
                    environment() += mapOf(
                        "PORT" to "$http",
                        "HTTPS_PORT" to "$https",
                        "EXIT_ON_STDIN_END" to "1",
                        "TLS_CERT" to certs.resolve("test-server-cert.pem").absolutePath,
                        "TLS_KEY" to certs.resolve("test-server-key.pem").absolutePath
                    )
                }
                .start()
            process = p
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            while ((!listening(http) || !listening(https)) && p.isAlive &&
                System.nanoTime() < deadline
            ) {
                Thread.sleep(50)
            }
            if (listening(http) && listening(https)) {
                """{"available":true,"http":$http,"https":$https}"""
            } else {
                stop()
                unavailable("http-test-server did not start (see conformance-tests/build/http-test-server/server.log)")
            }
        } catch (e: Exception) {
            stop()
            unavailable("cannot start http-test-server: $e")
        }
        info.writeText(result)
    }

    private fun unavailable(reason: String) =
        """{"available":false,"reason":"${reason.replace("\\", "/").replace("\"", "'")}"}"""

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun listening(port: Int) = try {
        Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) }
        true
    } catch (e: Exception) {
        false
    }

    private fun stop() {
        val p = process ?: return
        process = null
        runCatching { p.outputStream.close() } // EXIT_ON_STDIN_END
        if (!p.waitFor(5, TimeUnit.SECONDS)) {
            p.destroy()
            if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroyForcibly()
        }
    }

    override fun close() {
        stop()
        parameters.outputDir.get().asFile.resolve("server.json").delete()
    }
}

val nodeExecutable = providers.gradleProperty("conformance.node")
    // KGP 2.0.21: the Node.js environment lives on the root project's extension
    .orElse(
        provider {
            rootProject.extensions.getByType(NodeJsRootExtension::class.java).requireConfigured().nodeExecutable
        }
    )
val httpTestServer = gradle.sharedServices.registerIfAbsent("conformanceHttpTestServer", HttpTestServer::class) {
    parameters {
        node = nodeExecutable
        script = rootProject.layout.projectDirectory.file("tools/corpus/http-test-server.js")
        certsDir = testCertsDir
        outputDir = serverDir
    }
}

// JVM/Android host: OkHttp uses the platform default trust manager, so point the test JVMs at one holding the test CA.
val trustStore = layout.buildDirectory.file("http-test-server/test-ca.p12")
val generateTrustStore = tasks.register("generateTrustStore") {
    val ca = testCertsDir.file("test-ca.pem")
    val output = trustStore
    inputs.file(ca)
    outputs.file(output)
    doLast {
        val cert = ca.asFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val ks = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setCertificateEntry("test-ca", cert)
        }
        output.get().asFile.apply { parentFile.mkdirs() }.outputStream().use { ks.store(it, "changeit".toCharArray()) }
    }
}

tasks.withType<AbstractTestTask>().configureEach {
    usesService(httpTestServer)
    // KGP 2.0.21 registers the Node.js download on the root project (`kotlinNodeJsSetup`), not here: without this
    // a build that runs no js task (e.g. coverageByLevel on a fresh machine) has no node for the http test server
    dependsOn(":kotlinNodeJsSetup")
    inputs.property("node", nodeExecutable) // e.g. a broken node makes the http cases FAIL
    outputs.dir(summaryDir)
    val server = httpTestServer
    // build-directory locations, set at execution so no absolute path becomes a task input (DIST-3)
    val serverFile = serverDir.map { it.file("server.json").asFile.absolutePath }
    val summary = summaryDir.map { it.asFile.absolutePath }
    doFirst {
        server.get().ensureStarted()
        val env = mapOf(
            "KNOTENGRUEN_CONFORMANCE_SERVER_FILE" to serverFile.get(),
            "KNOTENGRUEN_CONFORMANCE_SUMMARY_DIR" to summary.get()
        )
        when (this) {
            is Test -> environment(env)
            is KotlinJsTest -> env.forEach { (k, v) -> environment(k, v) }
        }
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(generateTrustStore)
    val store = trustStore
    systemProperty("javax.net.ssl.trustStoreType", "PKCS12")
    systemProperty("javax.net.ssl.trustStorePassword", "changeit")
    jvmArgumentProviders +=
        CommandLineArgumentProvider { listOf("-Djavax.net.ssl.trustStore=${store.get().asFile.absolutePath}") }
}

// Node's TLS only trusts the bundled CAs; add the test CA for the test process only.
val testCa = testCertsDir.file("test-ca.pem").asFile.absolutePath
tasks.withType<KotlinJsTest>().configureEach {
    val ca = testCa // a local copy: lambdas must not capture the build script (configuration cache)
    doFirst { (this as KotlinJsTest).environment("NODE_EXTRA_CA_CERTS", ca) }
}

// Merges the per-target summaries written by the tests into build/conformance-summary.json.
val conformanceSummary = tasks.register("conformanceSummary") {
    val dir = summaryDir
    val output = layout.buildDirectory.file("conformance-summary.json")
    outputs.file(output)
    outputs.upToDateWhen { false }
    doLast {
        val parts = dir.get().asFile.listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
        output.get().asFile.writeText(
            parts.joinToString(",\n", "{\n", "\n}\n") {
                "\"${it.name.removeSuffix(".json")}\": ${it.readText().trim()}"
            }
        )
    }
}
tasks.withType<AbstractTestTask>().configureEach { finalizedBy(conformanceSummary) }
conformanceSummary.configure { mustRunAfter(tasks.withType<AbstractTestTask>()) }

// Test-only module: nothing to measure.
tasks.named("coverageVerify") { enabled = false }
