// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/** OkHttp engine exceptions (JVM/Android) map to got's error codes (`msg.statusCode` with `senderr`-less nodes). */
class OkHttpErrorMappingTest {
    private fun flow(url: String) =
        """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"$url"},{"id":"n2","type":"helper"}]"""

    @Test
    fun `connection refused maps to ECONNREFUSED`() = httpSpec {
        load(flow("http://127.0.0.1:1/"))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ECONNREFUSED")
        msg["payload"] shouldBe KgString("RequestError: connect ECONNREFUSED 127.0.0.1:1 : http://127.0.0.1:1/")
    }

    @Test
    fun `unknown host maps to ENOTFOUND`() = httpSpec {
        load(flow("http://knotengruen-does-not-exist.invalid/"))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ENOTFOUND")
        msg["payload"] shouldBe
            KgString(
                "RequestError: getaddrinfo ENOTFOUND knotengruen-does-not-exist.invalid : http://knotengruen-does-not-exist.invalid/"
            )
    }

    @Test
    fun `untrusted certificate maps to UNABLE_TO_VERIFY_LEAF_SIGNATURE`() = httpSpec {
        val server = HttpsTestSupport.start("untrusted")
        try {
            types = listOf(HttpRequestNode.typeWith(HttpsTestSupport.trustingTransport()))
            load(flow("https://localhost:${server.port}/text"))
            receive("""{"payload":"foo"}""")
            val msg = next()
            msg["statusCode"] shouldBe KgString("UNABLE_TO_VERIFY_LEAF_SIGNATURE")
            (msg["payload"] as KgString).value shouldStartWith "RequestError: "
        } finally {
            server.close()
        }
    }

    /** OkHttp uses the platform TLS stack: TLS 1.3-only servers work (Ktor CIO before task 038: TLS 1.2 only). */
    @Test
    fun `TLS 1_3-only server works`() = httpSpec {
        val server = HttpsTestSupport.start("test", arrayOf("TLSv1.3"))
        try {
            types = listOf(HttpRequestNode.typeWith(HttpsTestSupport.trustingTransport()))
            load(flow("https://localhost:${server.port}/text"))
            receive("""{"payload":"foo"}""")
            val msg = next()
            msg["statusCode"] shouldBe KgNumber(200.0)
            msg["payload"] shouldBe KgString("hello")
        } finally {
            server.close()
        }
    }

    /** Node.js sends 0x80-0xFF as Latin-1 bytes; OkHttp can only write ASCII (or UTF-8) header values. */
    @Test
    fun `Latin-1 header values are unsupported on JVM and Android`() = httpSpec {
        load(
            """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt",""" +
                """"url":"${url("/text")}"},{"id":"n2","type":"helper"}]"""
        )
        receive("""{"payload":"","headers":{"X-Name":"M\u00fcller"}}""")
        settle(300)
        calls().errors.single().message shouldBe "Error: unsupported: non-ASCII header value (X-Name)"
        helper.helperNode("n2").messages.size shouldBe 0
    }
}
