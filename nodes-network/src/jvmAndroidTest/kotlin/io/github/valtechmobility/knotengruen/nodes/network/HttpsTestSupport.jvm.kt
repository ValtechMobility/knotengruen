package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.github.valtechmobility.knotengruen.nodes.network.http.okHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** JDK TLS (javax.net.ssl) server sockets; the request handling mirrors [TestHttpServer]. */
actual object HttpsTestSupport {
    private fun certificate(pem: String): X509Certificate = CertificateFactory.getInstance(
        "X.509"
    ).generateCertificate(ByteArrayInputStream(pem.toByteArray())) as X509Certificate

    actual suspend fun start(prefix: String, handler: (TestRequest) -> TestResponse): HttpsTestServer =
        start(prefix, null, handler)

    /** Like [start], restricted to the TLS [protocols] (e.g. `TLSv1.3`) when given. */
    suspend fun start(
        prefix: String,
        protocols: Array<String>?,
        handler: (TestRequest) -> TestResponse = ::hello,
    ): HttpsTestServer = withContext(Dispatchers.Default) {
        val cert = certificate(testCert("$prefix-server-cert.pem"))
        val keyDer = Base64.getMimeDecoder().decode(
            testCert("$prefix-server-key.pem").lines().filter { !it.startsWith("-----") }.joinToString("")
        )
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyDer))
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("server", key, CharArray(0), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, CharArray(0))
        }
        val context = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val socket = context.serverSocketFactory.createServerSocket(
            0,
            50,
            InetAddress.getByName("127.0.0.1")
        ) as SSLServerSocket
        if (protocols != null) socket.enabledProtocols = protocols
        thread(isDaemon = true, name = "https-test-server") {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { c ->
                        try {
                            val request = readRequest(c.getInputStream())
                            c.getOutputStream().apply {
                                write(TestHttpServer.serialise(request, handler(request)))
                                flush()
                            }
                        } catch (e: Exception) {
                            // handshake failures of the negative tests end here
                        }
                    }
                }
            }
        }
        object : HttpsTestServer {
            override val port: Int = socket.localPort
            override suspend fun close() = withContext(Dispatchers.Default) { socket.close() }
        }
    }

    private fun readLine(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return String(out.toByteArray(), Charsets.ISO_8859_1) // JDK 8 API (-Xjdk-release=1.8)
    }

    private fun readRequest(input: InputStream): TestRequest {
        val parts = readLine(input).split(' ')
        val headers = mutableListOf<Pair<String, String>>()
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) break
            headers += line.substringBefore(':') to line.substringAfter(':').trim()
        }
        val length = headers.firstOrNull { it.first.equals("content-length", true) }?.second?.toInt() ?: 0
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) break
            read += n
        }
        return TestRequest(parts[0], parts.getOrElse(1) { "/" }, headers, body)
    }

    /** A trust manager trusting only the test CA. */
    fun testTrustManager(): X509TrustManager {
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("test-ca", certificate(testCert("test-ca.pem")))
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trustStore) }
        return tmf.trustManagers.first() as X509TrustManager
    }

    /** An OkHttpClient (as a host would supply it) trusting only the test CA. */
    fun trustingOkHttpClient(): OkHttpClient {
        val trustManager = testTrustManager()
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
        return OkHttpClient.Builder().sslSocketFactory(context.socketFactory, trustManager).build()
    }

    actual fun trustingTransport(): HttpTransport = HttpTransports.okHttp(trustingOkHttpClient())
}
