package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.nodes.network.http.HttpRequestLimits
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportRequest
import io.github.valtechmobility.knotengruen.nodes.network.http.OkHttpTransport
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertFailsWith

/**
 * The OkHttp transport sends requests exactly as Ktor's OkHttp engine did before (verified by a
 * side-by-side wire capture against the Ktor-based build), except the query string, which is now sent as given
 * (Ktor regrouped repeated parameter names), as Node.js does.
 */
class OkHttpTransportTest {
    private val transport = OkHttpTransport(OkHttpClient(), HttpRequestLimits.DEFAULT)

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
            return received!! to response.headers.map { (name, value) -> name.lowercase() to value }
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
        // no User-Agent of our own: OkHttp adds its default after the request's headers
        req.rawHeaders.filter { it.first != "Host" && it.first != "Connection" } shouldBe listOf(
            "X-A" to "1,2",
            "Cookie" to "a=1; b=2",
            "Date" to "d1",
            "Date" to "d2",
            "Content-Type" to "application/json",
            "Content-Length" to "2",
            "User-Agent" to "okhttp/$okHttpRuntimeVersion"
        )
    }

    @Test
    fun `a user agent is sent as given and DELETE without payload has no body`() = runTest {
        val (req, _) = capture { get("$it/d", listOf("user-agent" to "me"), "DELETE") }
        req.rawHeaders.filter { it.first != "Host" && it.first != "Connection" } shouldBe listOf("user-agent" to "me")
        req.body.size shouldBe 0
    }

    @Test
    fun `response headers come in OkHttp's name order (the node lower-cases the names)`() = runTest {
        val (_, headers) = capture { get("$it/r") }
        headers shouldBe listOf(
            "a" to "z",
            "connection" to "close",
            "content-length" to "2",
            "content-type" to "text/plain",
            "set-cookie" to "a=1",
            "x-b" to "1",
            "x-b" to "2"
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
            transport.exchange(get("http://127.0.0.1:1/", listOf("X(a)" to "1")))
        }
            .message shouldBe "Header name 'X(a)' contains illegal character '(' (code 40)"
        assertFailsWith<HttpTransportException> {
            transport.exchange(get("http://127.0.0.1:1/", listOf("Transfer-Encoding" to "chunked")))
        }.message shouldBe "Header(s) [Transfer-Encoding] are controlled by the engine and cannot be set explicitly"
    }

    @Test
    fun `DELETE with an explicit empty payload sends Content-Length 0 without a body`() = runTest {
        val (req, _) = capture { HttpTransportRequest("DELETE", "$it/d", emptyList(), ByteArray(0), TIMEOUT_MS) }
        req.header("Content-Length") shouldBe "0"
        req.body.size shouldBe 0
    }

    /** The node's request timeout cancels the call, which frees its slot in the capped queue. */
    @Test
    fun `cancellation cancels the call and frees its slot`() = runTest {
        val server = TestHttpServer.start { req ->
            if (req.path ==
                "/stall"
            ) {
                TestResponse(200, delayMs = 30_000)
            } else {
                TestResponse(200, body = "ok".encodeToByteArray())
            }
        }
        try {
            val single = OkHttpTransport(OkHttpClient(), HttpRequestLimits(maxRequests = 1, maxRequestsPerHost = 1))
            val base = "http://127.0.0.1:${server.port}"
            withContext(Dispatchers.Default) {
                assertFailsWith<TimeoutCancellationException> {
                    withTimeout(300) { single.exchange(get("$base/stall")) }
                }
                withTimeout(5_000) { single.exchange(get("$base/ok")) }.body.decodeToString() shouldBe "ok"
            }
        } finally {
            server.close()
        }
    }

    /** A non-IO failure while reading the body (here from a host interceptor's body) still becomes a HttpTransportException. */
    @Test
    fun `a failing body read becomes a HttpTransportException`() = runTest {
        val failing = object : ResponseBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = -1
            override fun source(): BufferedSource = object : ForwardingSource(Buffer()) {
                override fun read(sink: Buffer, byteCount: Long): Long = throw IllegalStateException("boom")
            }.buffer()
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(failing).build()
        }.build()
        val t = OkHttpTransport(client, HttpRequestLimits.DEFAULT)
        val failure = withContext(Dispatchers.Default) {
            assertFailsWith<HttpTransportException> { t.exchange(get("http://127.0.0.1:1/")) }
        }
        failure.message shouldBe "boom"
    }

    /** HttpRequestLimits cover the whole exchange: a call keeps its slot while its body is still streaming (047). */
    @Test
    fun `the request cap holds while a body is still being read`() = runTest {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            var n = 0
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (e: java.io.IOException) {
                    break
                }
                val id = ++n
                thread(isDaemon = true) {
                    socket.use { s ->
                        val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        while (input.readLine()?.isNotEmpty() == true) Unit
                        events += "start $id"
                        val out = s.getOutputStream()
                        out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\no".toByteArray())
                        out.flush()
                        Thread.sleep(SLOW_BODY_MS)
                        events += "body $id"
                        out.write("k".toByteArray())
                        out.flush()
                    }
                }
            }
        }
        try {
            val single = OkHttpTransport(OkHttpClient(), HttpRequestLimits(maxRequests = 1, maxRequestsPerHost = 1))
            val url = "http://127.0.0.1:${server.localPort}/"
            val bodies = withContext(Dispatchers.Default) {
                List(2) { async { single.exchange(get(url)).body.decodeToString() } }.awaitAll()
            }
            bodies shouldBe listOf("ok", "ok")
            events.toList() shouldBe listOf("start 1", "body 1", "start 2", "body 2")
        } finally {
            server.close()
        }
    }

    private companion object {
        const val SLOW_BODY_MS = 400L
        const val TIMEOUT_MS = 120_000L
    }
}
