// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.nodes.network.HttpUrlExpander
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpRequestLimits
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransport
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportResponse
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.github.valtechmobility.knotengruen.nodes.network.http.okHttp
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A loopback HTTP server for the http request scenarios (JDK `com.sun.net.httpserver`, no extra dependency); it
 * records what it saw so the scenarios can assert on the requests.
 */
class TestHttpServer : AutoCloseable {
    private val executor: ExecutorService = Executors.newCachedThreadPool()
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    val paths = CopyOnWriteArrayList<String>()
    val contentTypes = CopyOnWriteArrayList<String>()
    val userAgents = CopyOnWriteArrayList<String>()
    val redirects = ConcurrentHashMap<String, String>()

    @Volatile
    var slowMillis = DEFAULT_SLOW_MS

    @Volatile
    var gate: CountDownLatch? = null
    private val open = AtomicInteger()
    val maxOpenSlow = AtomicInteger()

    val url: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = executor
        server.createContext("/") { exchange -> exchange.use { handle(it) } }
        server.start()
    }

    private fun handle(exchange: HttpExchange) {
        val path = exchange.requestURI.rawPath
        paths += path
        exchange.requestHeaders.getFirst("Content-Type")?.let { contentTypes += it }
        userAgents += exchange.requestHeaders.getFirst("User-Agent") ?: "(none)"
        val body = exchange.requestBody.readBytes()
        redirects[path]?.let { location ->
            exchange.responseHeaders.set("Location", location)
            exchange.sendResponseHeaders(HTTP_FOUND, -1)
            return
        }
        when {
            path == "/text" || path == "/new" || path.startsWith("/items/") -> reply(exchange, HTTP_OK, "hello")

            path == "/echo" -> reply(exchange, HTTP_OK, String(body), exchange.requestHeaders.getFirst("Content-Type"))

            // http request option scenarios
            path == "/json" -> reply(exchange, HTTP_OK, "{\"a\":1,\"list\":[true,null]}", "application/json")

            path == "/query" -> reply(exchange, HTTP_OK, exchange.requestURI.rawQuery ?: "")

            path == "/header" -> reply(exchange, HTTP_OK, exchange.requestHeaders.getFirst("X-Custom") ?: "(none)")

            path == "/method" -> reply(exchange, HTTP_OK, exchange.requestMethod)

            path == "/basic" -> if (exchange.requestHeaders.getFirst("Authorization") == "Basic dTpw") {
                reply(exchange, HTTP_OK, "basic ok")
            } else {
                exchange.responseHeaders.set("WWW-Authenticate", "Basic realm=\"test\"")
                reply(exchange, HTTP_UNAUTHORIZED, "unauthorised")
            }

            path == "/cookie" -> {
                exchange.responseHeaders.add("Set-Cookie", "session=abc; Path=/")
                reply(exchange, HTTP_OK, "cookie")
            }

            path == "/slow" -> {
                val now = open.incrementAndGet()
                maxOpenSlow.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                try {
                    Thread.sleep(slowMillis) // the server's own handler thread: simulates a slow backend
                } finally {
                    open.decrementAndGet()
                }
                reply(exchange, HTTP_OK, "slow")
            }

            path == "/gate" -> {
                val latch = checkNotNull(gate)
                latch.countDown()
                val opened = latch.await(GATE_TIMEOUT_S, TimeUnit.SECONDS)
                reply(exchange, if (opened) HTTP_OK else HTTP_UNAVAILABLE, "gate")
            }

            else -> reply(exchange, HTTP_NOT_FOUND, "not found")
        }
    }

    private fun reply(exchange: HttpExchange, status: Int, text: String, type: String? = "text/plain") {
        val bytes = text.toByteArray()
        type?.let { exchange.responseHeaders.set("Content-Type", it) }
        exchange.sendResponseHeaders(status, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    private companion object {
        const val HTTP_OK = 200
        const val HTTP_FOUND = 302
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_NOT_FOUND = 404
        const val HTTP_UNAVAILABLE = 503
        const val DEFAULT_SLOW_MS = 300L
        const val GATE_TIMEOUT_S = 20L
    }
}

/** Steps of the nodes-network spec (http request against [TestHttpServer]; needs `@real-time`). */
class HttpSteps {
    private var server: TestHttpServer? = null
    private val intercepted = CopyOnWriteArrayList<String>()
    private val expanded = CopyOnWriteArrayList<String>()

    private val srv get() = checkNotNull(server) { "no local HTTP test server" }

    @Given("^a local HTTP test server$")
    fun aLocalServer() {
        val s = TestHttpServer()
        server = s
        world.onClose { s.close() }
        world.placeholders["<server>"] = s.url
    }

    @Given("^the server redirects $Q to $Q(?: \\(UTF-8 bytes in the Location header\\))?$")
    fun theServerRedirects(from: String, to: String) {
        // HttpServer writes header values as ISO-8859-1: this sends the UTF-8 bytes of the location unchanged
        srv.redirects[from] = String(to.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
    }

    @Given("^the server delays \"/slow\" by (\\d+) s$")
    fun theServerDelays(seconds: Long) {
        srv.slowMillis = TimeUnit.SECONDS.toMillis(seconds)
    }

    @Given("^the server answers \"/gate\" only when (\\d+) requests are open at the same time$")
    fun theServerGate(count: Int) {
        srv.gate = CountDownLatch(count)
    }

    @Given(
        "^the host registers NetworkNodes\\(transport = HttpTransports.okHttp\\(appClient" +
            "(?:, HttpRequestLimits\\((\\d+), (\\d+)\\))?\\)\\)( with an interceptor that counts requests)?$"
    )
    fun theHostRegistersNetworkNodes(maxRequests: Int?, maxPerHost: Int?, counting: String?) {
        val appClient = OkHttpClient.Builder().apply {
            if (counting != null) {
                addInterceptor { chain ->
                    intercepted += chain.request().url.toString()
                    chain.proceed(chain.request())
                }
            }
        }.build()
        val limits = if (maxRequests !=
            null
        ) {
            HttpRequestLimits(maxRequests, maxPerHost!!)
        } else {
            HttpRequestLimits.DEFAULT
        }
        // registered after the default NetworkNodes: a later registration of a type replaces the earlier one
        world.addModule(NetworkNodes(transport = HttpTransports.okHttp(appClient, limits)))
        world.onClose { appClient.dispatcher.executorService.shutdown() }
    }

    @Given("^the host registers NetworkNodes\\(transport = HttpTransport\\) that answers $Q with $Q$")
    fun theHostRegistersATransport(url: String, body: String) {
        val answeredUrl = world.substitute(url)
        val answer = HttpTransportResponse(
            200,
            listOf("Content-Type" to "text/plain"),
            body.encodeToByteArray()
        )
        world.addModule(
            NetworkNodes(
                transport = HttpTransport { request ->
                    check(request.url == answeredUrl) { "unexpected request to ${request.url}" }
                    answer
                }
            )
        )
    }

    @Given("^the host registers NetworkNodes\\(urlExpander\\) replacing $Q with $Q$")
    fun theHostRegistersAUrlExpander(placeholder: String, value: String) {
        val replacement = world.substitute(value)
        world.addModule(
            NetworkNodes(
                urlExpander = HttpUrlExpander { url, _ ->
                    expanded += url
                    url.replace(placeholder, replacement)
                }
            )
        )
    }

    @Given("^the host registers NetworkNodes\\(urlExpander\\) that throws $Q$")
    fun theHostRegistersAThrowingUrlExpander(message: String) {
        world.addModule(
            NetworkNodes(
                urlExpander = HttpUrlExpander { url, _ ->
                    expanded += url
                    throw IllegalStateException(message)
                }
            )
        )
    }

    @Then("^the URL expander saw $Q$")
    fun theUrlExpanderSaw(url: String) {
        assertThat(expanded).containsExactly(url)
    }

    @Then("^the URL expander was not called$")
    fun theUrlExpanderWasNotCalled() {
        assertThat(expanded).isEmpty()
    }

    @Then("^the server received no request$")
    fun theServerReceivedNoRequest() {
        world.settle()
        assertThat(srv.paths).isEmpty()
    }

    @Then("^the server saw User-Agent starting with $Q$")
    fun theServerSawUserAgentStartingWith(prefix: String) {
        awaitThat({ "server saw ${srv.userAgents}" }) { srv.userAgents.isNotEmpty() }
        assertThat(srv.userAgents.last()).startsWith(prefix)
    }

    @Then("^the server saw User-Agent $Q$")
    fun theServerSawUserAgent(agent: String) {
        awaitThat({ "server saw ${srv.userAgents}" }) { agent in srv.userAgents }
    }

    @Then("^channel $Q receives a message with payload (.+) and statusCode (\\d+) and a headers object$")
    fun receivesPayloadStatusAndHeaders(channel: String, payload: String, status: Int) {
        val expected = json(payload)
        ChannelSteps.awaitMessage(channel, "payload ${show(expected)}, statusCode $status, headers") {
            it["payload"].sameAs(expected) && it["statusCode"] == KgNumber(status.toDouble()) &&
                it["headers"] is KgObject
        }
    }

    @Then("^the server saw content-type $Q$")
    fun theServerSawContentType(type: String) {
        assertThat(srv.contentTypes.map { it.substringBefore(';') }).contains(type)
    }

    @Then("^the server receives a request for $Q$")
    fun theServerReceives(path: String) {
        awaitThat({ "server saw ${srv.paths}" }) { path in srv.paths }
    }

    @Then("^channel $Q receives responseUrl ending in $Q and a redirectList with one entry$")
    fun receivesRedirect(channel: String, suffix: String) {
        val msg = ChannelSteps.awaitMessage(channel, "responseUrl *$suffix") {
            it["responseUrl"].str().endsWith(suffix)
        }
        assertThat((msg["redirectList"] as KgArray).size).isEqualTo(1)
    }

    @Then("^channel $Q receives responseUrl ending in $Q and redirectList location $Q$")
    fun receivesRedirectLocation(channel: String, suffix: String, location: String) {
        val msg = ChannelSteps.awaitMessage(channel, "responseUrl *$suffix") {
            it["responseUrl"].str().endsWith(suffix)
        }
        val list = msg["redirectList"] as KgArray
        assertThat(list.size).isEqualTo(1)
        assertThat(list[0].at("location").str()).isEqualTo(location)
    }

    @Then("^channel $Q receives the message with a timeout error$")
    fun receivesTheMessageWithATimeoutError(channel: String) {
        val msg = ChannelSteps.awaitMessage(channel, "an error") {
            it["error"] is KgObject && it.at("error.message") != KgUndefined
        }
        // Node-RED's text for a request timeout (common.notification.errors.no-response)
        assertThat(msg.at("error.message").str()).isEqualTo("no response from server")
    }

    @Then("^channel $Q receives (\\d+) messages with statusCode (\\d+)$")
    fun receivesMessagesWithStatus(channel: String, count: Int, status: Int) {
        awaitThat({ "got ${ChannelSteps.messages(channel).map { show(it["statusCode"]) }}" }) {
            ChannelSteps.messages(channel).size >= count
        }
        world.settle()
        val codes = ChannelSteps.messages(channel).map { it["statusCode"] }
        assertThat(codes).hasSize(count)
        assertThat(codes.toSet()).containsExactly(KgNumber(status.toDouble()))
    }

    @Then(
        "^channel $Q receives (\\d+) messages with statusCode (\\d+) and the server never saw more than (\\d+) at the same time$"
    )
    fun receivesMessagesWithCap(channel: String, count: Int, status: Int, cap: Int) {
        receivesMessagesWithStatus(channel, count, status)
        assertThat(srv.maxOpenSlow.get()).isAtMost(cap)
        assertThat(srv.maxOpenSlow.get()).isEqualTo(cap) // the cap was reached, so it really limited something
    }

    @Then("^the interceptor has seen one request to $Q$")
    fun theInterceptorHasSeen(url: String) {
        assertThat(intercepted).containsExactly(world.substitute(url))
    }
}
