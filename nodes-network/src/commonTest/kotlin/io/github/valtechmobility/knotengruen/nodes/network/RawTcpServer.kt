package io.github.valtechmobility.knotengruen.nodes.network

/**
 * a minimal TCP server for [TestHttpServer] without Ktor (Ktor 2.1.3 has no js sockets): `java.net` sockets on
 * jvm / android host, Node's `net` module on Node.js. Binds to 127.0.0.1.
 */
interface RawConnection {
    /** One line without `\r\n` (Latin-1/UTF-8 bytes decoded as UTF-8), or `null` at end of stream. */
    suspend fun readLine(): String?

    /** Exactly [count] bytes (fewer at end of stream). */
    suspend fun readBytes(count: Int): ByteArray

    suspend fun write(bytes: ByteArray)

    fun close()
}

interface RawTcpServer {
    val port: Int

    fun close()
}

/** Starts accepting on 127.0.0.1:[port] (0 = any free port); [onConnection] runs per connection in its own coroutine. */
expect suspend fun startRawTcpServer(port: Int, onConnection: suspend (RawConnection) -> Unit): RawTcpServer
