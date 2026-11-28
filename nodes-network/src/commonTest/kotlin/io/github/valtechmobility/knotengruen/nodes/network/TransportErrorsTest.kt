// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportRequest
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransportResponse
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpUrl
import io.github.valtechmobility.knotengruen.nodes.network.http.asTransportException
import io.github.valtechmobility.knotengruen.nodes.network.http.nodeHeaderText
import io.github.valtechmobility.knotengruen.nodes.network.http.toRequestFailure
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlin.test.Test

/** The `HttpTransportException` to Node error mapping (D4 table) and the public value types. */
class TransportErrorsTest {
    private val url = HttpUrl.parse("https://host.invalid:8443/p")

    private fun failure(code: String?, message: String? = null) =
        HttpTransportException(code, message).toRequestFailure(url)

    private fun KgObject.string(key: String) = (this[key] as KgString).value

    @Test
    fun `connect errors`() {
        for ((code, errno) in listOf("ECONNREFUSED" to -111, "EHOSTUNREACH" to -113, "ETIMEDOUT" to -110)) {
            val f = failure(code)
            f.name shouldBe "RequestError"
            f.code shouldBe code
            f.message shouldBe "connect $code host.invalid:8443"
            val cause = f.jsCause as KgObject
            cause["errno"] shouldBe KgNumber(errno.toDouble())
            cause.string("code") shouldBe code
            cause.string("syscall") shouldBe "connect"
            cause.string("address") shouldBe "host.invalid"
            cause["port"] shouldBe KgNumber(8443.0)
        }
    }

    @Test
    fun `ENOTFOUND`() {
        val f = failure("ENOTFOUND")
        f.message shouldBe "getaddrinfo ENOTFOUND host.invalid"
        val cause = f.jsCause as KgObject
        cause["errno"] shouldBe KgNumber(-3008.0)
        cause.string("syscall") shouldBe "getaddrinfo"
        cause.string("hostname") shouldBe "host.invalid"
    }

    @Test
    fun `ECONNRESET`() {
        val f = failure("ECONNRESET")
        f.message shouldBe "read ECONNRESET"
        val cause = f.jsCause as KgObject
        cause["errno"] shouldBe KgNumber(-104.0)
        cause.string("syscall") shouldBe "read"
    }

    @Test
    fun `TLS codes`() {
        failure("EPROTO").message shouldBe "TLS error"
        failure("ERR_TLS_CERT_ALTNAME_INVALID").message shouldBe "certificate altname invalid"
        failure("UNABLE_TO_VERIFY_LEAF_SIGNATURE").message shouldBe "unable to verify the first certificate"
        for (code in listOf("EPROTO", "ERR_TLS_CERT_ALTNAME_INVALID", "UNABLE_TO_VERIFY_LEAF_SIGNATURE")) {
            val cause = failure(code).jsCause as KgObject
            cause.string("code") shouldBe code
            cause.keys() shouldBe listOf("code")
        }
    }

    @Test
    fun `other codes and no code`() {
        val other = failure("CERT_HAS_EXPIRED")
        other.message shouldBe "CERT_HAS_EXPIRED"
        other.code shouldBe "CERT_HAS_EXPIRED"
        (other.jsCause as KgObject).keys() shouldBe listOf("code")
        val none = failure(null)
        none.message shouldBe "Request failed"
        none.code shouldBe null
        none.jsCause shouldBe KgUndefined
    }

    @Test
    fun `an explicit message wins over the table`() {
        failure("ECONNREFUSED", "custom").message shouldBe "custom"
        failure(null, "custom").message shouldBe "custom"
    }

    @Test
    fun `a built-in failure keeps its exact shape`() {
        val exact = io.github.valtechmobility.knotengruen.nodes.network.http.RequestFailure(
            "ECONNREFUSED",
            "connect ECONNREFUSED 127.0.0.1:1",
            cause = KgString("x")
        )
        val e = exact.asTransportException()
        e.code shouldBe "ECONNREFUSED"
        e.toRequestFailure(url) shouldBeSameInstanceAs exact
    }

    @Test
    fun `node header text is UTF-8 bytes as Latin-1 chars`() {
        nodeHeaderText("plain") shouldBe "plain"
        nodeHeaderText("café") shouldBe "cafÃ©"
    }

    @Test
    fun `request value type`() {
        val r = HttpTransportRequest("GET", "http://h/p", listOf("X-A" to "1", "x-a" to "2"), null, 10)
        r.header("x-A") shouldBe "1"
        r.header("nope") shouldBe null
        r.toString() shouldBe "HttpTransportRequest(GET http://h/p)"
        val c = r.copy(method = "POST", body = ByteArray(0))
        c.method shouldBe "POST"
        c.url shouldBe "http://h/p"
        c.headers shouldBe r.headers
        c.body!!.size shouldBe 0
        c.timeoutMillis shouldBe 10L
    }

    @Test
    fun `response value type`() {
        val r = HttpTransportResponse(200, listOf("A" to "1", "B" to "2", "b" to "3"), ByteArray(512))
        r.header("b") shouldBe "2"
        r.header("c") shouldBe null
        r.toString() shouldBe "HttpTransportResponse(200, 3 headers, 512 bytes)"
        HttpTransportResponse(204).body.size shouldBe 0
        HttpTransportResponse(204).headers shouldBe emptyList()
    }

    @Test
    fun `exception carries code message and cause`() {
        val cause = IllegalStateException("c")
        val e = HttpTransportException("X", "m", cause)
        e.code shouldBe "X"
        e.message shouldBe "m"
        e.cause shouldBeSameInstanceAs cause
    }
}
