// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/** The HTTP client decides the `User-Agent`; Knotengruen adds none (R-NETWORK-16). */
class HttpUserAgentTest {
    private suspend fun HttpSpec.sentUserAgent(msg: String): Any? {
        load(
            """[{"id":"n1","type":"http request","method":"POST","ret":"obj","url":"${url("/postInspect")}",""" +
                """"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        receive(msg)
        val headers = (next()["payload"] as KgObject)["headers"] as KgObject
        return headers["user-agent"].let { if (it == KgUndefined) null else (it as KgString).value }
    }

    @Test
    fun `no User-Agent of our own - the client's default is sent`() = httpSpec {
        val ua = sentUserAgent("""{"payload":"x"}""")
        val prefix = Platform.defaultUserAgentPrefix
        if (prefix == null) ua shouldBe null else (ua as String) shouldStartWith prefix
    }

    @Test
    fun `a User-Agent from msg_headers is sent as given`() = httpSpec {
        sentUserAgent("""{"payload":"x","headers":{"User-Agent":"my-app/1.0"}}""") shouldBe "my-app/1.0"
    }

    @Test
    fun `a msg_headers User-Agent of ktor-client is sent as given`() = httpSpec {
        sentUserAgent("""{"payload":"x","headers":{"user-agent":"ktor-client"}}""") shouldBe "ktor-client"
    }
}
