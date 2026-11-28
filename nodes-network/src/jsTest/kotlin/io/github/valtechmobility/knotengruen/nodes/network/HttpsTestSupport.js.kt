package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import kotlinx.coroutines.CompletableDeferred
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array

private val https: dynamic = js("require('https')")

/** Node's https module; the request handling mirrors [TestHttpServer]. */
actual object HttpsTestSupport {
    actual suspend fun start(prefix: String, handler: (TestRequest) -> TestResponse): HttpsTestServer {
        val options: dynamic = js("({})")
        options.key = testCert("$prefix-server-key.pem")
        options.cert = testCert("$prefix-server-cert.pem")
        val server = https.createServer(options) { req: dynamic, res: dynamic ->
            val chunks = js("[]")
            req.on("data") { c: dynamic -> chunks.push(c) }
            req.on("end") {
                val buffer: dynamic = js("Buffer").concat(chunks)
                val bytes = Int8Array(buffer.buffer, buffer.byteOffset, buffer.length).unsafeCast<ByteArray>().copyOf()
                val raw: Array<String> = req.rawHeaders
                val headers = (raw.indices step 2).map { raw[it] to raw[it + 1] }
                val request = TestRequest(req.method as String, req.url as String, headers, bytes)
                val response = handler(request)
                res.sendDate = false
                val flat = js("[]")
                TestHttpServer.finalHeaders(response).forEach { (n, v) ->
                    flat.push(n)
                    flat.push(v)
                }
                res.writeHead(response.status, flat)
                res.end(js("Buffer").from(Uint8Array(response.body.unsafeCast<Int8Array>().buffer)))
            }
        }
        val listening = CompletableDeferred<Unit>()
        server.listen(0, "127.0.0.1") { listening.complete(Unit) }
        listening.await()
        val port = (server.address().port as Number).toInt()
        return object : HttpsTestServer {
            override val port: Int = port
            override suspend fun close() {
                server.closeAllConnections()
                server.close()
            }
        }
    }

    /** The default client: the test CA comes from NODE_EXTRA_CA_CERTS (test process only, see build.gradle.kts). */
    actual fun trustingTransport(): HttpTransport = HttpTransports.default
}
