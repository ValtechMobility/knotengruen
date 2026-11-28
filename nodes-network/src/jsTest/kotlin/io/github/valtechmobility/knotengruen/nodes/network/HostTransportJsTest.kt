// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportRequest
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportResponse
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test

/**
 * Host transports on Node.js next to the built-in Node http/https default: a host wraps
 * [HttpTransports.default], failures of the default arrive as [HttpTransportException], the default's raw Latin-1
 * header values pass through a wrapper unchanged, and cancelling an exchange destroys the Node request.
 */
class HostTransportJsTest {
    private fun flow(url: String, extra: String = "") =
        """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"$url"$extra},""" +
            """{"id":"n2","type":"helper"}]"""

    private fun HttpSpec.use(transport: HttpTransport) {
        types = NetworkNodes(transport = transport).types
    }

    /** A local port nothing listens on (bound, then closed). */
    private suspend fun closedPort(): Int {
        val server = startRawTcpServer(0) { it.close() }
        return server.port.also { server.close() }
    }

    @Test
    fun `wrapping the default transport`() = httpSpec {
        val delegated = mutableListOf<String>()
        use(
            HttpTransport { request ->
                if (request.url.endsWith("/cached")) {
                    HttpTransportResponse(200, listOf("Content-Type" to "text/plain"), "from host".encodeToByteArray())
                } else {
                    delegated += request.url
                    HttpTransports.default.exchange(request)
                }
            }
        )
        load(flow(url("/cached")))
        receive("""{"payload":"foo"}""")
        val cached = next()
        cached["payload"] shouldBe KgString("from host")
        cached["statusCode"] shouldBe KgNumber(200.0)
        delegated shouldBe emptyList()

        load(flow(url("/text")))
        receive("""{"payload":"foo"}""")
        val wrapped = next()
        delegated shouldBe listOf(url("/text"))

        types = listOf(HttpRequestNode.type)
        load(flow(url("/text")))
        receive("""{"payload":"foo"}""")
        val plain = next()
        wrapped["payload"] shouldBe plain["payload"]
        wrapped["statusCode"] shouldBe plain["statusCode"]
        (wrapped["headers"] as KgObject)["content-type"] shouldBe (plain["headers"] as KgObject)["content-type"]
    }

    @Test
    fun `the default transport throws HttpTransportException`() = httpSpec {
        val caught = mutableListOf<String?>()
        use(
            HttpTransport { request ->
                try {
                    HttpTransports.default.exchange(request)
                } catch (e: HttpTransportException) {
                    caught += e.code
                    HttpTransportResponse(503, emptyList(), "host fallback".encodeToByteArray())
                }
            }
        )
        load(flow("http://127.0.0.1:${closedPort()}/x"))
        receive("""{"payload":"foo"}""")
        val msg = next()
        caught shouldBe listOf(HttpTransportException.ECONNREFUSED)
        msg["statusCode"] shouldBe KgNumber(503.0)
        msg["payload"] shouldBe KgString("host fallback")
    }

    @Test
    fun `raw Latin-1 header values pass through a wrapper unchanged`() = httpSpec {
        // /umlaut sends `X-Utf: café` as UTF-8 bytes; Node presents each byte as one char (Latin-1)
        load(flow(url("/umlaut")))
        receive("""{"payload":"foo","followRedirects":false}""")
        val plain = (next()["headers"] as KgObject)["x-utf"]

        use(HttpTransport { request -> HttpTransports.default.exchange(request) })
        load(flow(url("/umlaut")))
        receive("""{"payload":"foo","followRedirects":false}""")
        val wrapped = (next()["headers"] as KgObject)["x-utf"]
        plain shouldBe KgString("cafÃ©")
        wrapped shouldBe plain
    }

    @Test
    fun `cancellation destroys the Node request`() = kotlinx.coroutines.test.runTest {
        withContext(Dispatchers.Default) {
            val connected = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            val server = startRawTcpServer(0) { connection ->
                connected.complete(Unit)
                // read until the client closes the socket: the request is never answered
                while (connection.readLine() != null) Unit
                closed.complete(Unit)
            }
            try {
                val exchange = async {
                    HttpTransports.default.exchange(
                        HttpTransportRequest("GET", "http://127.0.0.1:${server.port}/stall", emptyList(), null, 60_000)
                    )
                }
                withTimeout(10_000) { connected.await() }
                delay(100)
                exchange.cancel()
                withTimeout(10_000) { closed.await() } // the socket was destroyed, not left open
                exchange.isCancelled shouldBe true
            } finally {
                server.close()
            }
        }
    }
}
