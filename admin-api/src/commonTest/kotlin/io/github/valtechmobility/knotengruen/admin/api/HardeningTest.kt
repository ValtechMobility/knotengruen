package io.github.valtechmobility.knotengruen.admin.api

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeStringUtf8
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** Size limits (ADMIN-1), default bind (ADMIN-3), deploy lock (ADMIN-4), Host/Origin checks (D41b). */
class HardeningTest {
    private val small = testConfig.copy(apiMaxLength = 1000)

    private fun flowsBody(padding: Int) = """{"flows":[{"id":"t1","type":"tab","label":"${"x".repeat(padding)}"}]}"""

    @Test
    fun oversizedBodyIsRejectedWith413() = withAdminServer(small) {
        val response = client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            contentType(ContentType.Application.Json)
            setBody(flowsBody(2000))
        }
        response.status shouldBe HttpStatusCode.PayloadTooLarge
        response.bodyAsText() shouldContain "request entity too large"
        runtime.deployments.size shouldBe 0
        client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            contentType(ContentType.Application.Json)
            setBody(flowsBody(10))
        }.status shouldBe HttpStatusCode.OK
    }

    @Test
    fun oversizedChunkedBodyIsRejectedWith413() = withAdminServer(small) {
        val response = client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            setBody(streamed(ContentType.Application.Json) { writeStringUtf8(flowsBody(2000)) })
        }
        response.status shouldBe HttpStatusCode.PayloadTooLarge
        runtime.deployments.size shouldBe 0
    }

    @Test
    fun defaultLimitIsFiveMegabytes() {
        testConfig.apiMaxLength shouldBe 5L * 1024 * 1024
        testConfig.commsQueueLimit shouldBe 10_000
    }

    @Test
    fun oversizedCommsFrameClosesTheConnection() = withAdminServer(small) {
        client.webSocket(base.replace("http:", "ws:") + "/comms") {
            send(Frame.Text("""{"subscribe":"${"x".repeat(2000)}"}"""))
            var closed = false
            withTimeout(5000) {
                while (!closed) {
                    val frame = incoming.receiveCatching()
                    closed = frame.isClosed || frame.getOrNull() is Frame.Close
                }
            }
            closed shouldBe true
        }
    }

    @Test
    fun commsConnectionIsClosedWhenItsSendQueueOverflows() = withAdminServer(testConfig.copy(commsQueueLimit = 10)) {
        client.webSocket(base.replace("http:", "ws:") + "/comms") {
            send(Frame.Text("""{"subscribe":"flood"}"""))
            val reason = withTimeout(10_000) {
                // a flow publishing faster than the connection's queue allows (> 10 waiting messages)
                val flood = launch {
                    while (isActive) {
                        repeat(100) { runtime.events.emit("comms", obj("topic" to "flood", "data" to "x")) }
                        delay(5)
                    }
                }
                try {
                    for (frame in incoming) Unit // the server's frames until it closes the connection
                    closeReason.await()
                } finally {
                    flood.cancel()
                }
            }
            reason?.code shouldBe CloseReason.Codes.TRY_AGAIN_LATER.code
            reason?.message shouldBe "comms queue overflow"
        }
    }

    @Test
    fun defaultBindHostIsLoopback() = runTest(timeout = 60.seconds) {
        withContext(Dispatchers.Default) {
            val server = AdminServer(FakeRuntime(), testConfig)
            val port = server.start(port = 0) // documented default host: 127.0.0.1
            val client = HttpClient(CIO) { expectSuccess = false }
            try {
                client.get("http://127.0.0.1:$port/settings").status shouldBe HttpStatusCode.OK
                // bound to a loopback address, not a wildcard: other Host names are rejected (a wildcard bind
                // without allowedHosts would accept them)
                client.get("http://127.0.0.1:$port/settings") { header(HttpHeaders.Host, "lan-name.example") }
                    .status shouldBe HttpStatusCode.Forbidden
            } finally {
                client.close()
                server.stop()
            }
        }
    }

    @Test
    fun deployLockIsNotHeldWhileReadingTheBody() = withAdminServer {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        coroutineScope {
            val slow = async {
                client.post("$base/flows") {
                    header("Node-RED-API-Version", "v2")
                    setBody(
                        streamed(ContentType.Application.Json) {
                            writeStringUtf8("""{"flows":""")
                            flush()
                            started.complete(Unit)
                            gate.await()
                            writeStringUtf8("[]}")
                        }
                    )
                }
            }
            started.await()
            delay(300) // the server has received the headers and waits for the rest of the body
            val fast = withTimeoutOrNull(5000) {
                client.post("$base/flows") {
                    header("Node-RED-API-Version", "v2")
                    contentType(ContentType.Application.Json)
                    setBody(flowsBody(1))
                }.status
            }
            gate.complete(Unit)
            fast shouldBe HttpStatusCode.OK
            slow.await().status shouldBe HttpStatusCode.OK
        }
    }

    @Test
    fun foreignHostHeaderIsRejected() = withAdminServer {
        client.get("$base/settings") { header(HttpHeaders.Host, "evil.example:1880") }.status shouldBe
            HttpStatusCode.Forbidden
        client.get("$base/settings") { header(HttpHeaders.Host, "localhost:1880") }.status shouldBe HttpStatusCode.OK
        client.get("$base/settings") { header(HttpHeaders.Host, "[::1]:1880") }.status shouldBe HttpStatusCode.OK
        client.get("$base/settings").status shouldBe HttpStatusCode.OK
    }

    @Test
    fun allowedHostsExtendTheHostCheck() = withAdminServer(testConfig.copy(allowedHosts = listOf("Editor.Local"))) {
        client.get("$base/settings") { header(HttpHeaders.Host, "editor.local") }.status shouldBe HttpStatusCode.OK
        client.get("$base/settings") { header(HttpHeaders.Host, "other.local") }.status shouldBe
            HttpStatusCode.Forbidden
    }

    @Test
    fun wildcardAllowedHostsDisablesTheHostCheck() = withAdminServer(testConfig.copy(allowedHosts = listOf("*"))) {
        client.get("$base/settings") { header(HttpHeaders.Host, "anything.example") }.status shouldBe
            HttpStatusCode.OK
    }

    @Test
    fun crossOriginRequestIsRejected() = withAdminServer {
        val host = base.removePrefix("http://").substringBefore('/')
        client.post("$base/flows") {
            header(HttpHeaders.Origin, "http://evil.example")
            contentType(ContentType.Application.Json)
            setBody(flowsBody(1))
        }.status shouldBe HttpStatusCode.Forbidden
        client.get("$base/settings") { header(HttpHeaders.Origin, "null") }.status shouldBe HttpStatusCode.Forbidden
        client.get("$base/settings") { header(HttpHeaders.Origin, "http://$host") }.status shouldBe HttpStatusCode.OK
        runtime.deployments.size shouldBe 0
    }

    @Test
    fun crossSiteWebsocketIsRejected() = withAdminServer {
        val result = runCatching {
            client.webSocket(
                base.replace("http:", "ws:") + "/comms",
                { header(HttpHeaders.Origin, "http://evil.example") }
            ) {
                incoming.receive()
            }
        }
        result.isFailure shouldBe true
    }

    @Test
    fun originOfAnAllowedHostIsAcceptedBehindAProxy() = withAdminServer(
        testConfig.copy(allowedHosts = listOf("kg.example"))
    ) {
        client.get("$base/settings") { header(HttpHeaders.Origin, "https://kg.example") }.status shouldBe
            HttpStatusCode.OK
        // another loopback port is a different origin
        client.get("$base/settings") { header(HttpHeaders.Origin, "http://localhost:9") }.status shouldBe
            HttpStatusCode.Forbidden
    }

    private fun streamed(type: ContentType, write: suspend ByteWriteChannel.() -> Unit) =
        object : OutgoingContent.WriteChannelContent() {
            override val contentType = type

            override suspend fun writeTo(channel: ByteWriteChannel) = channel.write()
        }
}
