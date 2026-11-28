// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlin.test.Test

/** The host URL expander of http request (R-NETWORK-15). */
class HttpUrlExpanderTest {
    private fun flow(url: String?) = """[{"id":"n1","type":"http request","method":"GET","ret":"txt",""" +
        (if (url == null) "" else """"url":"$url",""") +
        """"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""

    private class Recorder(val result: (String) -> String) {
        val urls = mutableListOf<String>()
        val msgs = mutableListOf<KgObject>()
        val expander = HttpUrlExpander { url, msg ->
            urls += url
            msgs += msg
            result(url)
        }
    }

    private fun HttpSpec.use(recorder: Recorder) {
        types = NetworkNodes(urlExpander = recorder.expander).types
    }

    @Test
    fun `the hook result may contain mustache placeholders`() = httpSpec {
        val r = Recorder { it.replace("{base}", server.url("")) }
        use(r)
        load(flow("{base}/te{{p}}"))
        receive("""{"payload":"foo","p":"xt"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        r.urls shouldBe listOf("{base}/te{{p}}")
    }

    @Test
    fun `mustache placeholders produced by the hook are rendered`() = httpSpec {
        val r = Recorder { url("/te{{p}}") }
        use(r)
        load(flow("{base}"))
        receive("""{"payload":"foo","p":"xt"}""")
        next()["payload"] shouldBe KgString("hello")
    }

    @Test
    fun `an empty hook result is no-url`() = httpSpec {
        use(Recorder { "" })
        load(flow("{base}/text"))
        receive("""{"payload":"foo","url":"${url("/text")}"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
        calls().errors.single().message shouldBe "httpin.errors.no-url"
    }

    @Test
    fun `a hook result with a non-http scheme is rejected`() = httpSpec {
        use(Recorder { "ftp://foo" })
        load(flow("{base}"))
        receive("""{"payload":"foo"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
        calls().warnings shouldBe listOf("httpin.errors.invalid-transport")
    }

    @Test
    fun `the hook gets a copy of the message`() = httpSpec {
        val r = Recorder { url("/text") }
        val mutating = HttpUrlExpander { url, msg ->
            msg["topic"] = KgString("changed")
            r.expander.expand(url, msg)
        }
        types = NetworkNodes(urlExpander = mutating).types
        load(flow("{base}"))
        receive("""{"payload":"foo","topic":"t","p":{"a":1}}""")
        val msg = next()
        msg["topic"] shouldBe KgString("t")
        (r.msgs.single()["p"] as KgObject)["a"] shouldBe KgNumber(1.0)
    }

    @Test
    fun `a hook exception is a node error with the message`() = httpSpec {
        types = NetworkNodes(urlExpander = { _, _ -> throw IllegalStateException("no base URL configured") }).types
        load(flow("{base}/text"))
        receive("""{"payload":"foo","topic":"t"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
        val error = calls().errors.single()
        error.message shouldBe "no base URL configured"
        error.msg!!["topic"] shouldBe KgString("t")
    }

    @Test
    fun `a timeout inside the hook is a node error`() = httpSpec {
        types = NetworkNodes(urlExpander = { u, _ ->
            withTimeout(1) { delay(10) }
            u
        }).types
        load(flow("{base}/text"))
        receive("""{"payload":"foo"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
        calls().errors.single().message shouldStartWith "Timed out" // wording differs between real and virtual time
    }

    @Test
    fun `a hook exception without a message`() = httpSpec {
        types = NetworkNodes(urlExpander = { _, _ -> throw IllegalStateException() }).types
        load(flow("{base}/text"))
        receive("""{"payload":"foo"}""")
        settle(50)
        calls().errors.single().message shouldBe "IllegalStateException"
    }

    @Test
    fun `no hook call for msg_url`() = httpSpec {
        val r = Recorder { "ftp://never" }
        use(r)
        load(flow(null))
        receive("""{"payload":"foo","url":"${url("/text")}"}""")
        next()["payload"] shouldBe KgString("hello")
        r.urls shouldBe emptyList()
    }

    @Test
    fun `the hook is called for every message`() = httpSpec {
        var n = 0
        types = NetworkNodes(urlExpander = { u, _ ->
            n++
            u.replace("{base}", server.url(""))
        }).types
        load(flow("{base}/text"))
        receive("""{"payload":1}""")
        next()
        receive("""{"payload":2}""")
        next()
        n shouldBe 2
    }
}
