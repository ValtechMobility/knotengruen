package io.github.valtechmobility.knotengruen.nodes.network

import kotlinx.coroutines.delay

/** A request as received by [TestHttpServer], with the raw header lines (original case). */
class TestRequest(
    val method: String,
    /** Request target, e.g. `/a?b=1`. */
    val target: String,
    val rawHeaders: List<Pair<String, String>>,
    val body: ByteArray,
) {
    val path: String get() = target.substringBefore('?')
    val query: String? get() = target.substringAfter('?', "").takeIf { '?' in target }
    fun header(name: String): String? = rawHeaders.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
    val bodyText: String get() = body.decodeToString()

    /** Cookies sent in the `Cookie` header (`cookie-parser` with `decode: String`). */
    val cookies: Map<String, String>
        get() = header("cookie")?.split(';')?.mapNotNull { p ->
            val i = p.indexOf('=')
            if (i < 0) null else p.substring(0, i).trim() to p.substring(i + 1).trim()
        }?.toMap() ?: emptyMap()
}

/** A response; [raw] bytes are written as they are (for malformed responses). */
class TestResponse(
    val status: Int = 200,
    val headers: List<Pair<String, String>> = emptyList(),
    val body: ByteArray = ByteArray(0),
    val raw: ByteArray? = null,
    /** Delay before answering (real time). */
    val delayMs: Long = 0,
)

/**
 * A minimal HTTP/1.1 server on raw TCP sockets ([startRawTcpServer]: jvm, android host and Node.js). Every connection
 * serves one request and is closed (`Connection: close`), and no `Date` header is added, so responses are
 * deterministic and exactly as specified by the handler.
 */
class TestHttpServer private constructor(private val server: RawTcpServer) {
    val port: Int get() = server.port

    fun url(path: String, host: String = "localhost") = "http://$host:$port$path"

    suspend fun close() {
        server.close()
    }

    companion object {
        suspend fun start(port: Int = 0, handler: suspend (TestRequest) -> TestResponse): TestHttpServer =
            TestHttpServer(
                startRawTcpServer(port) { connection ->
                    try {
                        val request = readRequest(connection)
                        if (request != null) {
                            val response = handler(request)
                            if (response.delayMs > 0) delay(response.delayMs)
                            connection.write(response.raw ?: serialise(request, response))
                        }
                    } catch (e: Throwable) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                    } finally {
                        connection.close()
                    }
                }
            )

        private suspend fun readRequest(input: RawConnection): TestRequest? {
            val requestLine = input.readLine() ?: return null
            val parts = requestLine.split(' ')
            val headers = mutableListOf<Pair<String, String>>()
            while (true) {
                val line = input.readLine() ?: break
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                headers += line.substring(0, i) to line.substring(i + 1).trim()
            }
            val length = headers.firstOrNull { it.first.equals("content-length", true) }?.second?.toIntOrNull()
            val chunked = headers.any { it.first.equals("transfer-encoding", true) && it.second.contains("chunked") }
            val body = when {
                length != null -> input.readBytes(length)

                chunked -> {
                    val out = mutableListOf<ByteArray>()
                    while (true) {
                        val size = input.readLine()?.substringBefore(';')?.trim()?.toInt(16) ?: 0
                        if (size == 0) {
                            input.readLine()
                            break
                        }
                        out += input.readBytes(size)
                        input.readLine()
                    }
                    out.fold(ByteArray(0)) { a, b -> a + b }
                }

                else -> ByteArray(0)
            }
            return TestRequest(parts[0], parts.getOrElse(1) { "/" }, headers, body)
        }

        /** The response headers as sent: `Content-Length` and `Connection: close` added unless present. */
        fun finalHeaders(response: TestResponse): List<Pair<String, String>> {
            var headers = response.headers
            if (headers.none { it.first.equals("content-length", true) } && response.status != 204 &&
                response.status != 304
            ) {
                headers = headers + ("Content-Length" to response.body.size.toString())
            }
            if (headers.none { it.first.equals("connection", true) }) headers = headers + ("Connection" to "close")
            return headers
        }

        fun serialise(request: TestRequest, response: TestResponse): ByteArray {
            val sb = StringBuilder("HTTP/1.1 ${response.status} ${reason(response.status)}\r\n")
            val headers = finalHeaders(response)
            headers.forEach { (n, v) -> sb.append(n).append(": ").append(v).append("\r\n") }
            sb.append("\r\n")
            val head = sb.toString().encodeToByteArray()
            return if (request.method == "HEAD") head else head + response.body
        }

        private fun reason(status: Int) = when (status) {
            200 -> "OK"
            201 -> "Created"
            204 -> "No Content"
            301 -> "Moved Permanently"
            302 -> "Found"
            303 -> "See Other"
            307 -> "Temporary Redirect"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            else -> "Status"
        }
    }
}

fun text(
    body: String,
    type: String = "text/plain",
    status: Int = 200,
    extra: List<Pair<String, String>> = emptyList(),
) = TestResponse(status, listOf("Content-Type" to type) + extra, body.encodeToByteArray())
