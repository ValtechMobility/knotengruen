package io.github.valtechmobility.knotengruen.nodes.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

actual suspend fun startRawTcpServer(port: Int, onConnection: suspend (RawConnection) -> Unit): RawTcpServer =
    withContext(Dispatchers.IO) {
        val server = ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val sockets = java.util.Collections.synchronizedList(mutableListOf<Socket>())
        scope.launch {
            while (isActive) {
                val socket = try {
                    server.accept()
                } catch (e: java.io.IOException) {
                    break // closed
                }
                sockets += socket
                launch { onConnection(JvmConnection(socket)) }
            }
        }
        object : RawTcpServer {
            override val port: Int = server.localPort

            override fun close() {
                scope.cancel()
                runCatching { server.close() }
                // blocking reads cannot be interrupted by cancellation: closing the sockets ends them
                synchronized(sockets) { sockets.forEach { runCatching { it.close() } } }
            }
        }
    }

private class JvmConnection(private val socket: Socket) : RawConnection {
    private val input = BufferedInputStream(socket.getInputStream())

    override suspend fun readLine(): String? = withContext(Dispatchers.IO) {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return@withContext if (out.size() == 0) null else out.toByteArray().decodeToString()
            if (b == '\n'.code) break
            out.write(b)
        }
        out.toByteArray().decodeToString().removeSuffix("\r")
    }

    override suspend fun readBytes(count: Int): ByteArray = withContext(Dispatchers.IO) {
        val out = ByteArray(count)
        var n = 0
        while (n < count) {
            val r = input.read(out, n, count - n)
            if (r < 0) break
            n += r
        }
        if (n == count) out else out.copyOf(n)
    }

    override suspend fun write(bytes: ByteArray) = withContext(Dispatchers.IO) {
        socket.getOutputStream().apply {
            write(bytes)
            flush()
        }
        Unit
    }

    override fun close() {
        runCatching { socket.close() }
    }
}
