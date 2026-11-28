package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportResponse
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.github.valtechmobility.knotengruen.nodes.network.http.RequestFailure
import io.kotest.matchers.shouldBe
import java.net.ConnectException
import java.net.ServerSocket
import java.util.Collections
import kotlin.test.Test

/**
 * Host transports on Android/JVM next to the built-in OkHttp default (R-NETWORK-17/18): a host wraps
 * [HttpTransports.default], and failures of the default arrive as [HttpTransportException].
 */
class HostTransportTest {
    private fun flow(url: String, extra: String = "") =
        """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"$url"$extra},""" +
            """{"id":"n2","type":"helper"}]"""

    private fun HttpSpec.use(transport: HttpTransport) {
        types = NetworkNodes(transport = transport).types
    }

    /** A local port nothing listens on. */
    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun `wrapping the default transport`() = httpSpec {
        val delegated = Collections.synchronizedList(mutableListOf<String>())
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
        delegated shouldBe emptyList() // answered by the host: the server was not asked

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
        wrapped["responseUrl"] shouldBe plain["responseUrl"]
        (wrapped["headers"] as KgObject)["content-type"] shouldBe (plain["headers"] as KgObject)["content-type"]
    }

    @Test
    fun `the default transport throws HttpTransportException`() = httpSpec {
        val caught = Collections.synchronizedList(mutableListOf<String?>())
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
    fun `a ConnectException from a host transport maps to ECONNREFUSED`() = httpSpec {
        use(HttpTransport { throw ConnectException("Connection refused") })
        load(flow("http://never.invalid:81/x"))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ECONNREFUSED")
        (msg["payload"] as KgString).value shouldBe
            "RequestError: connect ECONNREFUSED never.invalid:81 : http://never.invalid:81/x"
    }

    @Test
    fun `a host transport throwing ECONNREFUSED matches the built-in`() = httpSpec {
        val url = "http://127.0.0.1:${closedPort()}/x"
        load(flow(url, ""","senderr":true"""))
        receive("""{"payload":"foo"}""")
        val builtIn = awaitFailure()

        use(HttpTransport { throw HttpTransportException(HttpTransportException.ECONNREFUSED) })
        load(flow(url, ""","senderr":true"""))
        receive("""{"payload":"foo"}""")
        val custom = awaitFailure()
        builtIn.code shouldBe "ECONNREFUSED"
        custom.code shouldBe builtIn.code
        custom.name shouldBe builtIn.name
        custom.message shouldBe builtIn.message
        json(custom.jsCause) shouldBe json(builtIn.jsCause)
        custom.toString() shouldBe builtIn.toString()
    }

    @Test
    fun `rethrowing the default's HttpTransportException equals the plain default`() = httpSpec {
        val url = "http://127.0.0.1:${closedPort()}/x"
        load(flow(url))
        receive("""{"payload":"foo"}""")
        val plain = next()

        use(HttpTransport { request -> HttpTransports.default.exchange(request) })
        load(flow(url))
        receive("""{"payload":"foo"}""")
        val wrapped = next()
        plain["statusCode"] shouldBe KgString("ECONNREFUSED")
        wrapped["statusCode"] shouldBe plain["statusCode"]
        wrapped["payload"] shouldBe plain["payload"]
    }

    /** The failure the node reported (`node.error`) since the last load, waiting in real time. */
    private suspend fun HttpSpec.awaitFailure(): RequestFailure {
        repeat(AWAIT_ATTEMPTS) {
            calls().errors.lastOrNull()?.let { return it.error as RequestFailure }
            settle(50)
        }
        error("no failure reported")
    }

    private companion object {
        const val AWAIT_ATTEMPTS = 200
    }
}
