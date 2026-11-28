package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString

/** A running local HTTPS server. */
interface HttpsTestServer {
    val port: Int
    suspend fun close()
}

/** PEM text of a test-only certificate file in `src/commonTest/testcerts` (comment lines stripped). */
fun testCert(name: String): String =
    SystemFileSystem.source(Path(RepoPaths.resolve("nodes-network/src/commonTest/testcerts/$name")))
        .buffered().use { it.readString() }
        .lines().filter { !it.startsWith("#") }.joinToString("\n")

/**
 * Platform HTTPS support for tests. The test CA (`test-ca.pem`) is trusted only here: on JVM/Android by an
 * OkHttp client (supplied like a host would) with a trust store containing just that CA; on Node.js via
 * `NODE_EXTRA_CA_CERTS` set for the test process in build.gradle.kts (fetch() cannot be given a CA per request).
 */
expect object HttpsTestSupport {
    /**
     * Starts a server with `<prefix>-server-cert.pem`/`<prefix>-server-key.pem` (`test` or `untrusted`) on 127.0.0.1
     * answering with [handler] (default: `hello`, `text/html; charset=utf-8`).
     */
    suspend fun start(prefix: String, handler: (TestRequest) -> TestResponse = ::hello): HttpsTestServer

    /** A transport trusting the test CA (and nothing else on JVM/Android). */
    fun trustingTransport(): HttpTransport
}

fun hello(@Suppress("UNUSED_PARAMETER") req: TestRequest) = text("hello", "text/html; charset=utf-8")
