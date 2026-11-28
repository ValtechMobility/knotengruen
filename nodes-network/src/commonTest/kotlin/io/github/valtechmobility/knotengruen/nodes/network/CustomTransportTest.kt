// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportRequest
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportResponse
import io.github.valtechmobility.knotengruen.nodes.network.http.RequestFailure
import io.github.valtechmobility.knotengruen.testkit.HelperNode
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import kotlin.test.Test

/** The public [HttpTransport] API (R-NETWORK-17..19): the node's requests are made by the host. */
class CustomTransportTest {
    private class Fake(private val handler: suspend (HttpTransportRequest) -> HttpTransportResponse) : HttpTransport {
        val requests = mutableListOf<HttpTransportRequest>()

        override suspend fun exchange(request: HttpTransportRequest): HttpTransportResponse {
            requests += request
            return handler(request)
        }
    }

    private fun json(body: String, vararg headers: Pair<String, String>) =
        HttpTransportResponse(200, listOf("Content-Type" to "application/json") + headers, body.encodeToByteArray())

    private fun flow(extra: String = "", url: String = URL, withComplete: Boolean = false) =
        """[{"id":"n1","type":"http request","method":"GET","ret":"obj","url":"$url"$extra,"wires":[["n2"]]},""" +
            """{"id":"n2","type":"helper"}""" +
            (if (withComplete) """,{"id":"c1","type":"complete","scope":["n1"],"wires":[]}""" else "") + "]"

    /** Registers the transport and a recording stand-in for the `complete` node, which observes `done()`. */
    private fun HttpSpec.use(transport: HttpTransport) {
        types = NetworkNodes(transport = transport).types + NodeType("complete", "test/complete") { HelperNode(it) }
    }

    private fun HttpSpec.completed() = helper.helperNode("c1").messages.size

    private fun KgObject.obj(key: String) = this[key] as KgObject

    @Test
    fun `custom transport answers without network`() = httpSpec {
        val fake = Fake { json("""{"a":1}""", "X-A" to "1") }
        use(fake)
        load(flow())
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg.obj("payload")["a"] shouldBe KgNumber(1.0)
        msg["statusCode"] shouldBe KgNumber(200.0)
        val headers = msg.obj("headers")
        headers["x-a"] shouldBe KgString("1")
        headers["content-type"] shouldBe KgString("application/json")
        headers.keys().all { it == it.lowercase() } shouldBe true
        headers.containsKey("x-node-red-request-node") shouldBe true
        msg["responseUrl"] shouldBe KgString(URL)
        (msg["redirectList"] as KgArray).size shouldBe 0
        msg["retry"] shouldBe KgNumber(0.0)
        fake.requests.size shouldBe 1
    }

    @Test
    fun `custom transport receives the node's final request`() = httpSpec {
        val fake = Fake { json("{}") }
        use(fake)
        load(flow(""","method":"POST"""", "http://u:p@never.invalid/x?a=%"))
        receive("""{"payload":{"k":1},"cookies":{"c":"v"},"requestTimeout":1234}""")
        next()
        val request = fake.requests.single()
        request.method shouldBe "POST"
        request.url shouldBe "http://never.invalid/x?a=%25"
        request.body!!.decodeToString() shouldBe """{"k":1}"""
        request.header("content-type") shouldBe "application/json"
        request.header("content-length") shouldBe "7"
        request.header("authorization") shouldBe "Basic dTpw"
        request.header("cookie") shouldBe "c=v"
        request.timeoutMillis shouldBe 1234L
    }

    @Test
    fun `a url rewritten by the transport is invisible to the node`() = httpSpec {
        val seen = mutableListOf<String>()
        use(
            Fake { r ->
                seen += r.copy(url = r.url.replace("never.invalid", "elsewhere.invalid")).url
                json("{}")
            }
        )
        load(flow())
        receive("""{"payload":"foo"}""")
        next()["responseUrl"] shouldBe KgString(URL)
        seen shouldBe listOf("http://elsewhere.invalid/x")
    }

    @Test
    fun `redirects are followed by the node through the transport`() = httpSpec {
        val fake = Fake { r ->
            if (r.url.endsWith("/b")) {
                json("{}")
            } else {
                HttpTransportResponse(302, listOf("Location" to "/b", "Set-Cookie" to "s=1"))
            }
        }
        use(fake)
        load(flow())
        receive("""{"payload":"foo"}""")
        val msg = next()
        fake.requests.size shouldBe 2
        fake.requests[1].header("cookie") shouldBe "s=1"
        fake.requests[1].url shouldBe "http://never.invalid/b"
        val redirect = (msg["redirectList"] as KgArray)[0] as KgObject
        redirect["location"] shouldBe KgString("/b")
        redirect.obj("cookies").containsKey("s") shouldBe true
        msg["responseUrl"] shouldBe KgString("http://never.invalid/b")

        receive("""{"payload":"foo","followRedirects":false}""")
        val second = next()
        fake.requests.size shouldBe 3
        second["statusCode"] shouldBe KgNumber(302.0)
    }

    @Test
    fun `digest auth retries through the transport`() = httpSpec {
        val fake = Fake { r ->
            if (r.header("authorization") == null) {
                HttpTransportResponse(
                    401,
                    listOf("WWW-Authenticate" to """Digest realm="r", nonce="abc", qop="auth"""")
                )
            } else {
                json("{}")
            }
        }
        use(fake)
        load(flow(""","authType":"digest""""), """{"n1":{"user":"u","password":"p"}}""")
        receive("""{"payload":"foo"}""")
        next()["statusCode"] shouldBe KgNumber(200.0)
        fake.requests.size shouldBe 2
        val auth = fake.requests[1].header("authorization")!!
        auth.startsWith("Digest ") shouldBe true
        auth.contains("""uri="/x"""") shouldBe true
    }

    @Test
    fun `transport error codes produce Node-RED error output`() = httpSpec {
        val expected = mapOf(
            HttpTransportException.ECONNREFUSED to "connect ECONNREFUSED never.invalid:80",
            HttpTransportException.EHOSTUNREACH to "connect EHOSTUNREACH never.invalid:80",
            HttpTransportException.ENOTFOUND to "getaddrinfo ENOTFOUND never.invalid",
            HttpTransportException.ECONNRESET to "read ECONNRESET",
            HttpTransportException.EPROTO to "TLS error",
            HttpTransportException.ERR_TLS_CERT_ALTNAME_INVALID to "certificate altname invalid",
            HttpTransportException.UNABLE_TO_VERIFY_LEAF_SIGNATURE to "unable to verify the first certificate",
            HttpTransportException.CERT_HAS_EXPIRED to "CERT_HAS_EXPIRED",
            "CUSTOM_CODE" to "CUSTOM_CODE"
        )
        var code: String? = null
        use(Fake { throw HttpTransportException(code) })
        load(flow(""","senderr":false"""))
        for ((c, message) in expected) {
            code = c
            receive("""{"payload":"foo"}""")
            val msg = next()
            msg["payload"] shouldBe KgString("RequestError: $message : $URL")
            msg["statusCode"] shouldBe KgString(c)
            val failure = calls().errors.last().error as RequestFailure
            failure.name shouldBe "RequestError"
            failure.code shouldBe c
            failure.message shouldBe message
            calls().statuses.last() shouldBe NodeStatus("red", "ring", c)
        }
        code = null
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("RequestError: Request failed : $URL")
        msg["statusCode"] shouldBe KgUndefined
        calls().statuses.last() shouldBe NodeStatus("red", "ring", "undefined")
    }

    @Test
    fun `transport errors go to catch only with senderr`() = httpSpec {
        use(Fake { throw HttpTransportException(HttpTransportException.ECONNRESET) })
        load(flow(""","senderr":true"""))
        receive("""{"payload":"foo"}""")
        settle(100)
        helper.helperNode("n2").messages.size shouldBe 0
        (calls().errors.single().error as RequestFailure).code shouldBe "ECONNRESET"
    }

    @Test
    fun `a transport ETIMEDOUT is reported like the node's own timeout`() = httpSpec {
        use(Fake { throw HttpTransportException(HttpTransportException.ETIMEDOUT) })
        load(flow())
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ETIMEDOUT")
        calls().errors.map { it.message } shouldBe listOf("common.notification.errors.no-response")
        calls().statuses.last() shouldBe NodeStatus("red", "ring", "common.notification.errors.no-response")
    }

    @Test
    fun `transport throwing UnsupportedFeatureException fails the message`() = httpSpec {
        use(Fake { throw UnsupportedFeatureException("x") })
        load(flow())
        receive("""{"payload":"foo"}""")
        settle(100)
        helper.helperNode("n2").messages.size shouldBe 0
        calls().errors.single().message shouldBe "Error: unsupported: x"
        calls().statuses.last() shouldBe NodeStatus("red", "ring", "unsupported: x")
    }

    @Test
    fun `transport throwing another exception is a RequestError`() = httpSpec {
        use(Fake { throw IllegalStateException("boom") })
        load(flow())
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("RequestError: boom : $URL")
        msg["statusCode"] shouldBe KgUndefined
    }

    @Test
    fun `request timeout cancels the exchange`() = httpSpec {
        val cancelled = CompletableDeferred<Unit>()
        use(
            Fake {
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        )
        load(flow())
        receive("""{"payload":"foo","requestTimeout":50}""")
        val msg = next()
        cancelled.isCompleted shouldBe true
        msg["payload"].toString().contains("TimeoutError: Timeout awaiting 'request' for 50ms") shouldBe true
        calls().statuses.last() shouldBe NodeStatus("red", "ring", "common.notification.errors.no-response")
    }

    @Test
    fun `the transport's own timeout is ETIMEDOUT`() = httpSpec {
        use(Fake { withTimeout(1) { awaitCancellation() } })
        load(flow(withComplete = true))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ETIMEDOUT")
        msg["payload"] shouldBe KgString("RequestError: connect ETIMEDOUT never.invalid:80 : $URL")
        calls().errors.map { it.message } shouldBe listOf("common.notification.errors.no-response")
        settle(100)
        completed() shouldBe 1 // done() was reached
    }

    @Test
    fun `a transport turning the node's timeout into an exception still times out`() = httpSpec {
        use(
            Fake {
                try {
                    awaitCancellation()
                } catch (e: CancellationException) {
                    throw HttpTransportException(HttpTransportException.ECONNRESET, cause = e)
                }
            }
        )
        load(flow())
        receive("""{"payload":"foo","requestTimeout":50}""")
        val msg = next()
        msg["payload"] shouldBe KgString("TimeoutError: Timeout awaiting 'request' for 50ms : $URL")
        calls().statuses.last() shouldBe NodeStatus("red", "ring", "common.notification.errors.no-response")
    }

    @Test
    fun `a transport cancelling itself is a failure not a node cancellation`() = httpSpec {
        use(Fake { throw CancellationException("own scope cancelled") })
        load(flow())
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("RequestError: own scope cancelled : $URL")
    }

    @Test
    fun `closing the node cancels the in-flight exchange`() = httpSpec {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        use(
            Fake {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.complete(Unit)
                }
            }
        )
        load(flow())
        receive("""{"payload":"foo"}""")
        withTimeoutReal { started.await() }
        val output = helper.helperNode("n2")
        helper.unload()
        settle(100)
        cancelled.isCompleted shouldBe true
        calls().errors.size shouldBe 0
        output.messages.size shouldBe 0
    }

    @Test
    fun `invalid header names never reach the transport`() = httpSpec {
        val fake = Fake { json("{}") }
        use(fake)
        load(flow())
        for (name in listOf("X-A\\r\\nInjected", "a:b", "a b", "")) {
            receive("""{"payload":"foo","headers":{"$name":"v"}}""")
            val msg = next()
            msg["statusCode"] shouldBe KgString("ERR_INVALID_HTTP_TOKEN")
            val shown = name.replace("\\r", "\r").replace("\\n", "\n")
            msg["payload"] shouldBe
                KgString("RequestError: Header name must be a valid HTTP token [\"$shown\"] : $URL")
        }
        fake.requests.size shouldBe 0
    }

    @Test
    fun `invalid header values never reach the transport`() = httpSpec {
        val fake = Fake { json("{}") }
        use(fake)
        load(flow())
        receive("""{"payload":"foo","headers":{"X-A":"a\r\nInjected: 1"}}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ERR_INVALID_CHAR")
        (msg["payload"] as KgString).value shouldBe
            "RequestError: Invalid character in header content [\"X-A\"] : $URL"
        fake.requests.size shouldBe 0
    }

    @Test
    fun `a cross-origin redirect strips credentials before the next exchange`() = httpSpec {
        val fake = Fake { r ->
            if (r.url.startsWith("http://other.invalid")) {
                json("{}")
            } else {
                HttpTransportResponse(302, listOf("Location" to "http://other.invalid/y"))
            }
        }
        use(fake)
        load(flow(url = "http://u:p@never.invalid/x"))
        receive("""{"payload":"foo","cookies":{"c":"v"}}""")
        next()
        fake.requests.size shouldBe 2
        fake.requests[0].header("authorization") shouldBe "Basic dTpw"
        fake.requests[0].header("cookie") shouldBe "c=v"
        fake.requests[1].url shouldBe "http://other.invalid/y"
        fake.requests[1].header("authorization") shouldBe null
        fake.requests[1].header("cookie") shouldBe null
    }

    @Test
    fun `custom transport header text is shown as Node js shows it`() = httpSpec {
        val fake = Fake { r ->
            if (r.url.endsWith("/caf%C3%A9")) {
                json("{}", "X-N" to "café")
            } else {
                HttpTransportResponse(302, listOf("Location" to "/café"))
            }
        }
        use(fake)
        load(flow())
        receive("""{"payload":"foo"}""")
        val msg = next()
        fake.requests.map { it.url } shouldBe listOf(URL, "http://never.invalid/caf%C3%A9")
        msg.obj("headers")["x-n"] shouldBe KgString("cafÃ©")
    }

    @Test
    fun `tls-config and proxy stay unsupported with a custom transport`() = httpSpec {
        val fake = Fake { json("{}") }
        types = NetworkNodes(transport = fake).types
        load(
            """[{"id":"tls1","type":"tls-config","name":"t"},
                {"id":"px1","type":"http proxy","url":"http://proxy.invalid:3128"},
                {"id":"n1","type":"http request","method":"GET","ret":"txt","url":"$URL","tls":"tls1","wires":[["n2"]]},
                {"id":"n3","type":"http request","method":"GET","ret":"txt","url":"$URL","proxy":"px1","wires":[["n2"]]},
                {"id":"n2","type":"helper"}]"""
        )
        receive("""{"payload":"foo"}""", "n1")
        receive("""{"payload":"foo"}""", "n3")
        settle(100)
        calls("n1").errors.single().message shouldBe "Error: unsupported: tls-config"
        calls("n3").errors.single().message shouldBe "Error: unsupported: proxy"
        fake.requests.size shouldBe 0
    }

    @Test
    fun `NetworkNodes with transport and urlExpander`() = httpSpec {
        val fake = Fake { json("{}") }
        val module =
            NetworkNodes(transport = fake, urlExpander = { url, _ -> url.replace("{base}", "http://never.invalid") })
        module.types.map { it.type }.toSet() shouldBe setOf("http request", "tls-config", "http proxy")
        types = module.types
        load(flow(url = "{base}/y"))
        receive("""{"payload":"foo"}""")
        next()
        fake.requests.single().url shouldBe "http://never.invalid/y"
    }

    private suspend fun withTimeoutReal(block: suspend () -> Unit) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { withTimeout(10_000) { block() } }

    private companion object {
        const val URL = "http://never.invalid/x"
    }
}
