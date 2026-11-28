// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * HTTPS against a local server whose certificate is signed by the test-only CA (trusted only by the test setup,
 * see [HttpsTestSupport]), plus a negative test with a self-signed certificate nobody trusts.
 */
class HttpsTest {
    private fun flow(url: String) =
        """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"$url"},{"id":"n2","type":"helper"}]"""

    @Test
    fun `https - should get content from a server with a trusted certificate`() = httpSpec {
        val server = HttpsTestSupport.start("test")
        try {
            types = listOf(HttpRequestNode.typeWith(HttpsTestSupport.trustingTransport()))
            load(flow("https://localhost:${server.port}/text"))
            receive("""{"payload":"foo"}""")
            val msg = next()
            msg["payload"] shouldBe KgString("hello")
            msg["statusCode"] shouldBe KgNumber(200.0)
            (msg["headers"] as KgObject)["content-length"] shouldBe KgString("5")
            msg["responseUrl"].toString() shouldStartWith "KgString(value=https://"
        } finally {
            server.close()
        }
    }

    @Test
    fun `https - should reject a server certificate that is not trusted`() = httpSpec {
        val server = HttpsTestSupport.start("untrusted")
        try {
            types = listOf(HttpRequestNode.typeWith(HttpsTestSupport.trustingTransport()))
            load(flow("https://localhost:${server.port}/text"))
            receive("""{"payload":"foo"}""")
            val msg = next()
            (msg["payload"] as KgString).value shouldStartWith "RequestError: "
            assertTrue(msg["statusCode"] is KgString, "statusCode is the error code: ${msg["statusCode"]}")
            calls().errors.single().message shouldStartWith "RequestError: "
        } finally {
            server.close()
        }
    }

    @Test
    fun `https - the default client does not trust the test CA on JVM and Android`() = httpSpec {
        // Node.js: the test CA is added process-wide for the test run
        if (Platform.testCaTrustedProcessWide) return@httpSpec
        val server = HttpsTestSupport.start("test")
        try {
            load(flow("https://localhost:${server.port}/text"))
            receive("""{"payload":"foo"}""")
            (next()["payload"] as KgString).value shouldStartWith "RequestError: "
        } finally {
            server.close()
        }
    }
}
