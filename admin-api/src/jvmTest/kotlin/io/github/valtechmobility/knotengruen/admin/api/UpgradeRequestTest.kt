package io.github.valtechmobility.knotengruen.admin.api

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Socket
import kotlin.test.Test

/**
 * Clients that offer an HTTP/2 upgrade on cleartext (`Connection: Upgrade, HTTP2-Settings`, `Upgrade: h2c`;
 * e.g. the JDK's HttpClient by default) get a normal HTTP/1.1 answer with `Connection: close` — Ktor 2.1.3's CIO server
 * answers no further request on such a connection, so the client must not reuse it.
 */
class UpgradeRequestTest {
    /** Status line and header lines of one request on a fresh connection. */
    private suspend fun rawGet(port: Int, path: String, upgrade: String = "h2c"): List<String> =
        withContext(Dispatchers.IO) {
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                socket.getOutputStream().write(
                    (
                        "GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: Upgrade, HTTP2-Settings\r\n" +
                            "Upgrade: $upgrade\r\nHTTP2-Settings: AAEAAEAAAAIAAAABAAMAAABkAAQBAAAAAAUAAEAA\r\n\r\n"
                        ).encodeToByteArray()
                )
                val input = socket.getInputStream().bufferedReader()
                generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            }
        }

    @Test
    fun h2cUpgradeOffersAreAnsweredWithHttp11AndConnectionClose() = withAdminServer {
        val port = base.substringAfter("127.0.0.1:").substringBefore('/').toInt()
        for ((path, status) in listOf("/settings" to 200, "/settings?x=1" to 200, "/nope" to 404)) {
            val head = rawGet(port, path)
            head.first() shouldStartWith "HTTP/1.1 $status"
            head.map { it.lowercase() } shouldContain "connection: close"
        }
        // a websocket upgrade offered to a plain route is not performed either
        rawGet(port, "/flows", upgrade = "websocket").map { it.lowercase() } shouldContain "connection: close"
    }
}
