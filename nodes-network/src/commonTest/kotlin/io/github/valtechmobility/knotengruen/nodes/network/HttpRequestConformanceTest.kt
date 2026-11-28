// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportRequest
import io.github.valtechmobility.knotengruen.testkit.CaseStatus
import io.github.valtechmobility.knotengruen.testkit.ConformanceCase
import io.github.valtechmobility.knotengruen.testkit.ConformanceFile
import io.github.valtechmobility.knotengruen.testkit.ConformanceRunner
import io.github.valtechmobility.knotengruen.testkit.MatchMode
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.github.valtechmobility.knotengruen.testkit.SkipPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Runs every conformance case that uses `http request` against the Kotlin port of the corpus http-test-server.
 * The cases were recorded against 127.0.0.1:18321 (http) and 127.0.0.1:18322 (https, test-only CA); the ports are
 * rewritten to the test servers' ephemeral ports (in case and golden) so parallel test tasks cannot collide.
 */
class HttpRequestConformanceTest {
    @Test
    fun conformance() = runTest(timeout = 120.seconds) {
        val server = CorpusHttpServer.start()
        val httpsServer = HttpsTestSupport.start("test") { CorpusHttpServer.handle(it) }
        try {
            val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases)
                .filter { f -> f.case.flow.items.any { (it as KgObject)["type"].toString().contains("http request") } }
                .map { it.withPorts(server.port, httpsServer.port) }
            assertTrue(files.isNotEmpty())
            val scope = this
            // the http request type with a client trusting the test-only CA (https cases)
            val transport = HttpsTestSupport.trustingTransport()
            val types = NetworkNodes.types.filter { it.type != "http request" } + HttpRequestNode.typeWith(transport)
            withContext(Dispatchers.Default) {
                // warm up the shared transport (engine start-up, first TLS handshake): keeps the slow first exchange
                // out of the cases' timeouts (their order no longer depends on timing: awaitCount steps)
                fun get(url: String) = HttpTransportRequest("GET", url, emptyList(), null, 120_000)
                transport.exchange(get(server.url("/text", "127.0.0.1")))
                transport.exchange(get("https://127.0.0.1:${httpsServer.port}/text"))
            }
            // steps/timeouts in wall-clock time: the network does not advance virtual time
            val reports = withContext(Dispatchers.Default) {
                ConformanceRunner.runAll(
                    scope,
                    types,
                    files,
                    available = setOf("http-test-server", "https-test-server"),
                    mode = MatchMode.LIBRARY_ERRORS
                )
            }
            println(ConformanceRunner.summary(reports))
            // OkHttp and Node's fetch() cannot send GET bodies (D27), the node reports `unsupported:` instead
            val (getBody, rest) = reports.partition { it.file.casePath.endsWith("http-request/get-body.case.json") }
            assertTrue(getBody.size == 1, "get-body case missing")
            assertTrue(
                getBody.single().status == CaseStatus.FAIL,
                "get-body: ${getBody.single().status} ${getBody.single().detail}"
            )
            // insecureHTTPParser: unsupported on Node.js, accepted (OkHttp is lenient) on JVM/Android
            val (insecure, others) = rest.partition {
                it.file.casePath.endsWith("http-request/insecure-parser.case.json")
            }
            assertTrue(insecure.size == 1, "insecure-parser case missing")
            val expected = if (Platform.strictResponseParser) CaseStatus.FAIL else CaseStatus.PASS
            assertTrue(
                insecure.single().status == expected,
                "insecure-parser: ${insecure.single().status} ${insecure.single().detail}"
            )
            // the other cases: no FAIL, SKIP only for node types of other modules (MODEL-9)
            ConformanceRunner.verify(others, SkipPolicy.perModule(setOf("http request"))).assertOk()
        } finally {
            server.close()
            httpsServer.close()
        }
    }

    /**
     * The cases used 100 ms wall-clock gaps between independent requests, so a
     * response slower than the gap was overtaken by the next one. Their steps now wait for the previous output
     * (`awaitCount`); a deliberately slow first response must not change the result.
     */
    @Test
    fun `a slow first response does not reorder the http cases`() = runTest(timeout = 120.seconds) {
        // plain http cases with only this module's node types (options needs catch/change: conformance-tests)
        val ownTypes = setOf("tab", "helper", "http request")
        val files = ConformanceRunner.loadCases(RepoPaths.conformanceCases).filter { f ->
            f.case.requires == listOf("http-test-server") &&
                f.case.flow.items.all { ((it as KgObject)["type"] as? KgString)?.value in ownTypes } &&
                listOf("get-body", "insecure-parser").none { f.casePath.endsWith("http-request/$it.case.json") }
        }
        assertTrue(files.size >= 4, "http cases: ${files.map { it.casePath }}")
        val scope = this
        files.forEach { file ->
            var first = true
            val server = TestHttpServer.start { req ->
                if (first) {
                    first = false
                    delay(SLOW_RESPONSE_MS)
                }
                CorpusHttpServer.handle(req)
            }
            try {
                val report = withContext(Dispatchers.Default) {
                    ConformanceRunner.runAll(
                        scope,
                        NetworkNodes.types,
                        listOf(file.withPorts(server.port, 0)),
                        available = setOf("http-test-server"),
                        mode = MatchMode.LIBRARY_ERRORS
                    ).single()
                }
                assertTrue(report.status == CaseStatus.PASS, "${file.casePath}: ${report.status} ${report.detail}")
            } finally {
                server.close()
            }
        }
    }

    private fun ConformanceFile.withPorts(http: Int, https: Int): ConformanceFile {
        fun rewrite(o: KgObject) = KgJson.parse(
            KgJson.stringify(
                o
            ).replace("127.0.0.1:18321", "127.0.0.1:$http").replace("127.0.0.1:18322", "127.0.0.1:$https")
        ) as KgObject
        return ConformanceFile(casePath, ConformanceCase(case.name, rewrite(case.json)), golden?.let(::rewrite))
    }
}

/** More than the old 100 ms step gap and well below the cases' timeouts. */
private const val SLOW_RESPONSE_MS = 300L
