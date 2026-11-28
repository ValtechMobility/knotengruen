// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpRequestLimits
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.github.valtechmobility.knotengruen.nodes.network.http.httpRequestSemantics
import io.github.valtechmobility.knotengruen.nodes.network.http.okHttp
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.TlsVersion
import java.net.InetAddress
import java.net.Socket
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import kotlin.test.Test
import kotlin.test.assertFailsWith

/**
 * A host-supplied OkHttpClient (`NetworkNodes(transport = HttpTransports.okHttp(appClient))`, DECISIONS D27): the
 * host's interceptors, socket factory, DNS, connection specs and trust store apply to http request traffic; only
 * Node-RED semantics (redirects, cookies, timeouts) are changed on the derived client.
 */
class HostClientTest {
    private fun flow(url: String, extra: String = "") =
        """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"$url"$extra},{"id":"n2","type":"helper"}]"""

    private fun HttpSpec.useHostClient(client: OkHttpClient) {
        types = NetworkNodes(transport = HttpTransports.okHttp(client)).types
    }

    @Test
    fun `host interceptors see the node's requests`() = httpSpec {
        val seen = Collections.synchronizedList(mutableListOf<String>())
        val wire = Collections.synchronizedList(mutableListOf<okhttp3.Headers>())
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                seen += chain.request().url.encodedPath
                val request = chain.request().newBuilder().header("X-App-Language", "de-DE")
                // the host decides the User-Agent: the node sets none
                if (chain.request().header("User-Agent") == null) request.header("User-Agent", "app/2.0")
                chain.proceed(request.build())
            }
            .addNetworkInterceptor { chain ->
                wire += chain.request().headers
                chain.proceed(chain.request())
            }
            .build()
        useHostClient(client)
        load(flow(url("/rawHeaders"), ""","ret":"obj""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        val headers = (msg["payload"] as KgObject)["headers"] as KgObject
        headers["X-App-Language"] shouldBe KgString("de-DE")
        // got semantics on the wire: no transparent gzip
        headers["Accept-Encoding"] shouldBe KgUndefined
        seen shouldBe listOf("/rawHeaders")
        wire.single()["Accept-Encoding"] shouldBe null
        wire.single()["X-App-Language"] shouldBe "de-DE"
        headers["User-Agent"] shouldBe KgString("app/2.0")
    }

    @Test
    fun `the expected OkHttp version is on the runtime classpath`() {
        // 4.12.0 (preferred); 4.9.3 in jvmTestOkHttpMinimum (the lowest accepted version)
        okHttpRuntimeVersion shouldBe expectedOkHttpVersion
    }

    @Test
    fun `host socket factory and dns are used`() = httpSpec {
        val lookups = AtomicInteger()
        val sockets = AtomicInteger()
        val dns = object : Dns { // OkHttp 4: not a fun interface
            override fun lookup(hostname: String): List<InetAddress> {
                lookups.incrementAndGet()
                return if (hostname ==
                    "knotengruen-bound.test"
                ) {
                    listOf(InetAddress.getByName("127.0.0.1"))
                } else {
                    Dns.SYSTEM.lookup(hostname)
                }
            }
        }
        val socketFactory = object : SocketFactory() {
            private val delegate = getDefault()
            override fun createSocket(): Socket = sockets.incrementAndGet().let { delegate.createSocket() }
            override fun createSocket(host: String, port: Int) = delegate.createSocket(host, port)
            override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int) =
                delegate.createSocket(host, port, local, localPort)
            override fun createSocket(host: InetAddress, port: Int) = delegate.createSocket(host, port)
            override fun createSocket(address: InetAddress, port: Int, local: InetAddress, localPort: Int) =
                delegate.createSocket(address, port, local, localPort)
        }
        useHostClient(OkHttpClient.Builder().dns(dns).socketFactory(socketFactory).build())
        load(flow(url("/text").replace("localhost", "knotengruen-bound.test")))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        lookups.get() shouldBe 1
        sockets.get() shouldBe 1
    }

    @Test
    fun `host connection specs are respected`() = httpSpec {
        val tls13Only = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS).tlsVersions(TlsVersion.TLS_1_3).build()
        val client = HttpsTestSupport.trustingOkHttpClient().newBuilder().connectionSpecs(listOf(tls13Only)).build()
        val tls12Server = HttpsTestSupport.start("test", arrayOf("TLSv1.2"))
        val tls13Server = HttpsTestSupport.start("test", arrayOf("TLSv1.3"))
        try {
            useHostClient(client)
            load(flow("https://localhost:${tls12Server.port}/text"))
            receive("""{"payload":"foo"}""")
            val failed = next()
            failed["statusCode"] shouldBe KgString("EPROTO")
            (failed["payload"] as KgString).value shouldStartWith "RequestError: "

            load(flow("https://localhost:${tls13Server.port}/text"))
            receive("""{"payload":"foo"}""")
            next()["payload"] shouldBe KgString("hello")
        } finally {
            tls12Server.close()
            tls13Server.close()
        }
    }

    @Test
    fun `host trust store is used instead of the global one`() = httpSpec {
        val server = HttpsTestSupport.start("test")
        try {
            useHostClient(HttpsTestSupport.trustingOkHttpClient())
            load(flow("https://localhost:${server.port}/text"))
            receive("""{"payload":"foo"}""")
            next()["payload"] shouldBe KgString("hello")
        } finally {
            server.close()
        }
    }

    @Test
    fun `node semantics override host redirects, cookies and timeouts`() = httpSpec {
        val jarUsed = AtomicInteger()
        val hostJar = object : CookieJar {
            override fun loadForRequest(url: HttpUrl): List<Cookie> = jarUsed.incrementAndGet().let { emptyList() }
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                jarUsed.incrementAndGet()
            }
        }
        val client = OkHttpClient.Builder()
            .followRedirects(true)
            .cookieJar(hostJar)
            .readTimeout(10, TimeUnit.MILLISECONDS)
            .build()
        useHostClient(client)
        load(flow(url("/redirectToSameDomain")))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        (msg["redirectList"] as KgArray).items.size shouldBe 1 // the node followed the redirect itself
        jarUsed.get() shouldBe 0

        // the host's 10 ms read timeout does not apply; the node's request timeout does
        load(flow(url("/timeout50ms")))
        receive("""{"payload":"foo","requestTimeout":5000}""")
        next()["payload"] shouldBe KgString("hello")
    }

    @Test
    fun `host client stays usable after the runtime unloads`() = httpSpec {
        val client = OkHttpClient()
        useHostClient(client)
        load(flow(url("/text")))
        receive("""{"payload":"foo"}""")
        next()["payload"] shouldBe KgString("hello")
        helper.unload()
        val code = withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url("/text")).build()).execute().use { it.code }
        }
        code shouldBe 200
    }

    @Test
    fun `derived client keeps host settings and changes only node semantics`() {
        val appInterceptor = okhttp3.Interceptor { it.proceed(it.request()) }
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname)
        }
        val specs = listOf(ConnectionSpec.RESTRICTED_TLS)
        val trusting = HttpsTestSupport.trustingOkHttpClient()
        val host = trusting.newBuilder().addInterceptor(appInterceptor).dns(dns).connectionSpecs(specs)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)).callTimeout(5, TimeUnit.SECONDS).build()
        val derived = host.newBuilder()
            .httpRequestSemantics(host.dispatcher.executorService, HttpRequestLimits.DEFAULT)
            .build()

        // own capped queue on the host's threads
        derived.dispatcher shouldNotBe host.dispatcher
        derived.dispatcher.executorService shouldBe host.dispatcher.executorService
        derived.dispatcher.maxRequests shouldBe 256
        derived.dispatcher.maxRequestsPerHost shouldBe 64
        host.dispatcher.maxRequestsPerHost shouldBe 5
        derived.connectionPool shouldBe host.connectionPool
        derived.dns shouldBe dns
        derived.socketFactory shouldBe host.socketFactory
        derived.sslSocketFactory shouldBe host.sslSocketFactory
        derived.x509TrustManager shouldBe host.x509TrustManager
        derived.connectionSpecs shouldBe specs
        derived.certificatePinner shouldBe host.certificatePinner
        derived.interceptors.drop(1) shouldBe listOf(appInterceptor) // the node's interceptor runs first

        derived.protocols shouldBe listOf(Protocol.HTTP_1_1)
        derived.followRedirects shouldBe false
        derived.followSslRedirects shouldBe false
        derived.retryOnConnectionFailure shouldBe false
        derived.callTimeoutMillis shouldBe 0
        derived.readTimeoutMillis shouldBe 0
        derived.cookieJar shouldBe CookieJar.NO_COOKIES
        derived.cache shouldBe null
        host.interceptors shouldBe listOf(appInterceptor) // the host's client is unchanged
    }

    /** The caps of [HttpRequestLimits] are enforced: never more calls in flight to one host than allowed. */
    @Test
    fun `request limits cap concurrent calls per host`() = httpSpec {
        val lock = Mutex()
        var open = 0
        var maxOpen = 0
        val slow = TestHttpServer.start {
            lock.withLock {
                open++
                maxOpen = maxOf(maxOpen, open)
            }
            delay(SLOW_MS)
            lock.withLock { open-- }
            TestResponse(200, body = "ok".encodeToByteArray())
        }
        try {
            val limits = HttpRequestLimits(maxRequests = 8, maxRequestsPerHost = 2)
            types = listOf(HttpRequestNode.typeWith(HttpTransports.okHttp(OkHttpClient(), limits)))
            load(
                """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt",""" +
                    """"url":"http://127.0.0.1:${slow.port}/"},{"id":"n2","type":"helper"}]"""
            )
            repeat(CALLS) { receive("""{"payload":"$it"}""") }
            List(CALLS) { next()["statusCode"] } shouldBe List(CALLS) { KgNumber(200.0) }
            maxOpen shouldBeLessThanOrEqual 2 // the cap; overlap itself depends on wall-clock timing
        } finally {
            slow.close()
        }
    }

    @Test
    fun `request limits must be positive`() {
        assertFailsWith<IllegalArgumentException> { HttpRequestLimits(maxRequests = 0) }
        assertFailsWith<IllegalArgumentException> { HttpRequestLimits(maxRequestsPerHost = 0) }
    }

    private companion object {
        const val SLOW_MS = 300L
        const val CALLS = 6
    }
}
