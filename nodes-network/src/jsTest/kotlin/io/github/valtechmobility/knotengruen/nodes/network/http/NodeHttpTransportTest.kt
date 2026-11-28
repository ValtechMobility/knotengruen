// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.nodes.network.TestHttpServer
import io.github.valtechmobility.knotengruen.nodes.network.TestRequest
import io.github.valtechmobility.knotengruen.nodes.network.TestResponse
import io.github.valtechmobility.knotengruen.nodes.network.startRawTcpServer
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertFailsWith

/**
 * The Node.js transport without Ktor sends and reads exactly what the Ktor Js engine did before (same
 * header merge as the OkHttp transport, [ktorMergedHeaders]; response headers through a WHATWG `Headers` object),
 * except the query string, which is now sent as given, as Node.js does.
 */
class NodeHttpTransportTest {
    private val transport = createPlatformTransport()

    private suspend fun capture(
        request: (String) -> HttpTransportRequest,
    ): Pair<TestRequest, List<Pair<String, String>>> {
        var received: TestRequest? = null
        val server = TestHttpServer.start { req ->
            received = req
            TestResponse(
                200,
                listOf("X-B" to "1", "x-b" to "2", "Set-Cookie" to "a=1", "Content-Type" to "text/plain", "A" to "z"),
                "ok".encodeToByteArray()
            )
        }
        try {
            val response = withContext(Dispatchers.Default) {
                transport.exchange(request("http://127.0.0.1:${server.port}"))
            }
            return received!! to response.headers
        } finally {
            server.close()
        }
    }

    private fun get(url: String, headers: List<Pair<String, String>> = emptyList(), method: String = "GET") =
        HttpTransportRequest(method, url, headers, null, TIMEOUT_MS)

    @Test
    fun `headers are merged as Ktor merged them`() = runTest {
        val headers = listOf(
            "content-type" to "application/json",
            "X-A" to "1",
            "x-a" to "2",
            "Cookie" to "a=1",
            "cookie" to "b=2",
            "Date" to "d1",
            "Date" to "d2",
            "Content-Length" to "99"
        )
        val (req, _) = capture { HttpTransportRequest("POST", "$it/b", headers, "{}".encodeToByteArray(), TIMEOUT_MS) }
        // no User-Agent: Node's http module sends none; a repeated date header keeps its last value
        req.rawHeaders.filter { it.first != "Host" && it.first != "Connection" } shouldBe listOf(
            "X-A" to "1,2",
            "Cookie" to "a=1; b=2",
            "Date" to "d2",
            "Content-Type" to "application/json",
            "Content-Length" to "2"
        )
        req.bodyText shouldBe "{}"
    }

    @Test
    fun `response headers come lower-case in name order with repeated values combined`() = runTest {
        val (_, headers) = capture { get("$it/r") }
        headers shouldBe listOf(
            "a" to "z",
            "connection" to "close",
            "content-length" to "2",
            "content-type" to "text/plain",
            "set-cookie" to "a=1",
            "x-b" to "1, 2"
        )
    }

    @Test
    fun `the query string is sent as given`() = runTest {
        val (req, _) = capture { get("$it/q?a=1&b=2&a=3&c&&d=%20x") }
        req.target shouldBe "/q?a=1&b=2&a=3&c&&d=%20x"
    }

    @Test
    fun `Ktor's header name check and engine headers still fail the request`() = runTest {
        assertFailsWith<HttpTransportException> {
            transport.exchange(
                get("http://127.0.0.1:1/", listOf("X(a)" to "1"))
            )
        }
            .message shouldBe "Header name 'X(a)' contains illegal character '(' (code 40)"
        assertFailsWith<HttpTransportException> {
            transport.exchange(get("http://127.0.0.1:1/", listOf("Transfer-Encoding" to "chunked")))
        }.message shouldBe "Header(s) [Transfer-Encoding] are controlled by the engine and cannot be set explicitly"
    }

    @Test
    fun `a connection closed mid-body fails once with an HttpTransportException`() = runTest {
        val server = startRawTcpServer(0) { connection ->
            while (connection.readLine()?.isNotEmpty() == true) Unit
            connection.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nabc".encodeToByteArray())
            connection.close()
        }
        try {
            val e = assertFailsWith<HttpTransportException> {
                withContext(Dispatchers.Default) { transport.exchange(get("http://127.0.0.1:${server.port}/r")) }
            }
            e.code shouldBe "ECONNRESET"
            delay(200) // a second error event of the same exchange must not reach the coroutine (no crash)
        } finally {
            server.close()
        }
    }

    @Test
    fun `null-body statuses have an empty body`() = runTest {
        val server = TestHttpServer.start { TestResponse(raw = "HTTP/1.1 204 No Content\r\n\r\n".encodeToByteArray()) }
        try {
            val response = withContext(Dispatchers.Default) { transport.exchange(get(server.url("/n"))) }
            response.status shouldBe 204
            response.body.size shouldBe 0
        } finally {
            server.close()
        }
    }

    @Test
    fun `content-encoding and content-length are dropped like Ktor did, except for HEAD`() = runTest {
        val server = TestHttpServer.start {
            TestResponse(200, listOf("Content-Encoding" to "identity", "X-A" to "1"), "ok".encodeToByteArray())
        }
        try {
            val get = withContext(Dispatchers.Default) { transport.exchange(get(server.url("/e"))) }
            get.headers.map { it.first } shouldBe listOf("connection", "x-a")
            val head = withContext(Dispatchers.Default) { transport.exchange(get(server.url("/e"), method = "HEAD")) }
            head.headers.map { it.first } shouldBe listOf("connection", "content-encoding", "content-length", "x-a")
        } finally {
            server.close()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 30_000L
    }
}
