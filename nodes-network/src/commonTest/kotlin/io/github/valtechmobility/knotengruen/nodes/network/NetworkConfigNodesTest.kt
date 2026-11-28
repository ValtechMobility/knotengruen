// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * The `tls-config` and `http proxy` config nodes (`05-tls.js`, `06-httpproxy.js`) are registered so flows containing
 * them load; http request nodes using them fail per message with `unsupported: …` (D12, R-NETWORK-6).
 */
class NetworkConfigNodesTest {
    private fun HttpSpec.flow() = """[
        {"id":"tls1","type":"tls-config","name":"my tls","cert":"","key":"","ca":"","certname":"","keyname":"",
         "caname":"","servername":"","verifyservercert":true,"alpnprotocol":""},
        {"id":"px1","type":"http proxy","name":"my proxy","url":"http://proxy.example:3128","noproxy":["localhost"]},
        {"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"${url("/text")}",
         "tls":"tls1"},
        {"id":"n3","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"${url("/text")}",
         "proxy":"px1"},
        {"id":"n4","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"${url("/text")}"},
        {"id":"n2","type":"helper"}]"""

    private val credentials =
        """{"tls1":{"cadata":"-----BEGIN CERTIFICATE-----","passphrase":"secret"},
            "px1":{"username":"u","password":"p"}}"""

    @Test
    fun `flows with tls-config and http proxy config nodes load`() = httpSpec {
        types = NetworkNodes.types
        load(flow(), credentials)
        val tls = helper.getNode("tls1")!!
        tls.config["name"] shouldBe KgString("my tls")
        tls.config.credentials["passphrase"] shouldBe KgString("secret")
        val proxy = helper.getNode("px1")!!
        proxy.config["url"] shouldBe KgString("http://proxy.example:3128")
        proxy.config.credentials["username"] shouldBe KgString("u")
        // http request nodes without the config nodes still work
        receive("""{"payload":"foo"}""", "n4")
        next()["payload"] shouldBe KgString("hello")
    }

    @Test
    fun `http request using a tls-config node fails per message`() = httpSpec {
        types = NetworkNodes.types
        load(flow(), credentials)
        receive("""{"payload":"foo"}""", "n1")
        settle(100)
        calls("n1").errors.single().message shouldBe "Error: unsupported: tls-config"
        helper.helperNode("n2").messages.size shouldBe 0
    }

    @Test
    fun `http request using an http proxy node fails per message`() = httpSpec {
        types = NetworkNodes.types
        load(flow(), credentials)
        receive("""{"payload":"foo"}""", "n3")
        settle(100)
        calls("n3").errors.single().message shouldBe "Error: unsupported: proxy"
        helper.helperNode("n2").messages.size shouldBe 0
    }
}
