package io.github.valtechmobility.knotengruen.nodes.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.khronos.webgl.Int8Array

private val net: dynamic = js("require('net')")

actual suspend fun startRawTcpServer(port: Int, onConnection: suspend (RawConnection) -> Unit): RawTcpServer {
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    val sockets = mutableListOf<Any>()
    val server: dynamic = net.createServer { socket: dynamic ->
        sockets.add(socket.unsafeCast<Any>())
        val connection = NodeConnection(socket)
        scope.launch { onConnection(connection) }
    }
    val listening = CompletableDeferred<Unit>()
    server.on("error") { e: dynamic -> listening.completeExceptionally(IllegalStateException("listen: $e")) }
    server.listen(port, "127.0.0.1") { listening.complete(Unit) }
    listening.await()
    val boundPort = (server.address().port as Number).toInt()
    return object : RawTcpServer {
        override val port: Int = boundPort

        override fun close() {
            scope.cancel()
            server.close()
            sockets.forEach { it.asDynamic().destroy() } // close() alone waits for open connections
        }
    }
}

/** Buffers the socket's `data` chunks; reads suspend until enough bytes (or the end) arrived. */
private class NodeConnection(private val socket: dynamic) : RawConnection {
    private val chunks = Channel<ByteArray?>(Channel.UNLIMITED)
    private var buffer = ByteArray(0)
    private var ended = false

    init {
        socket.on("data") { chunk: dynamic ->
            val view = Int8Array(chunk.buffer, chunk.byteOffset, chunk.length)
            chunks.trySend(view.unsafeCast<ByteArray>().copyOf())
        }
        socket.on("end") { chunks.trySend(null) }
        socket.on("error") { _: dynamic -> chunks.trySend(null) }
    }

    /** Receives one more chunk into [buffer]; false at end of stream. */
    private suspend fun fill(): Boolean {
        if (ended) return false
        val chunk = chunks.receive()
        if (chunk == null) {
            ended = true
            return false
        }
        buffer += chunk
        return true
    }

    override suspend fun readLine(): String? {
        while (true) {
            val i = buffer.indexOf('\n'.code.toByte())
            if (i >= 0) {
                val line = buffer.copyOfRange(0, i).decodeToString().removeSuffix("\r")
                buffer = buffer.copyOfRange(i + 1, buffer.size)
                return line
            }
            if (!fill()) {
                if (buffer.isEmpty()) return null
                return buffer.decodeToString().also { buffer = ByteArray(0) }
            }
        }
    }

    override suspend fun readBytes(count: Int): ByteArray {
        while (buffer.size < count && fill()) Unit
        val n = minOf(count, buffer.size)
        return buffer.copyOfRange(0, n).also { buffer = buffer.copyOfRange(n, buffer.size) }
    }

    override suspend fun write(bytes: ByteArray) {
        val done = CompletableDeferred<Unit>()
        val view = bytes.unsafeCast<Int8Array>()
        socket.write(js("Buffer").from(view.buffer, view.byteOffset, view.length)) { done.complete(Unit) }
        done.await()
    }

    override fun close() {
        socket.end()
    }
}
