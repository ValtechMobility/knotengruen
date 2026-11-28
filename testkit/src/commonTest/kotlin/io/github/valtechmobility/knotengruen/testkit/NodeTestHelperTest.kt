// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NodeTestHelperTest {
    private val delayFlow = """[{"id":"d","type":"delay","timeout":1000,"wires":[["h"]]},{"id":"h","type":"helper"}]"""

    @Test
    fun `loads a flow without tab and delivers messages in virtual time`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(DelayStub.type), delayFlow)
        helper.getNode("d")!!.receive(KgObject().also { it["payload"] = KgString("x") })
        val h = helper.helperNode("h")
        advanceTimeBy(999)
        runCurrent()
        h.messages.size shouldBe 0
        val msg = h.awaitMessage()
        msg["payload"] shouldBe KgString("x")
        currentTime shouldBe 1000
        h.isIdle shouldBe true
        helper.unload()
        assertNull(helper.getNode("d"))
    }

    @Test
    fun `awaitMessage times out`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(DelayStub.type), delayFlow)
        assertFailsWith<TimeoutCancellationException> { helper.helperNode("h").awaitMessage(10) }
        helper.unload()
    }

    @Test
    fun `awaitMessages and onMessage`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(DelayStub.type), delayFlow)
        val seen = mutableListOf<KgObject>()
        helper.helperNode("h").onMessage { seen += it }
        repeat(3) { i -> helper.getNode("d")!!.receive(KgObject().also { it["payload"] = KgNumber(i.toDouble()) }) }
        helper.helperNode("h").awaitMessages(3).map { it["payload"] } shouldContainExactly
            listOf(0, 1, 2).map { KgNumber(it.toDouble()) }
        seen.size shouldBe 3
        helper.unload()
    }

    @Test
    fun `records node calls and logs`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(FailStub.type), """[{"id":"f","type":"fail"}]""")
        helper.getNode("f")!!.receive()
        val calls = helper.calls("f")
        calls.received.size shouldBe 1
        calls.warnings shouldContainExactly listOf("about to fail")
        calls.statuses.single().text shouldBe "failing"
        calls.errors.single().message shouldBe "Error: failed"
        helper.errorCalls.single().first shouldBe "f"
        assertTrue(helper.logs.any { it.level == LogLevel.ERROR && it.id == "f" })
        helper.runtime.red.t("some.key") shouldBe "some.key"
        helper.unload()
    }

    @Test
    fun `translates the namespaces of the given catalogs, other keys stay keys`() = runTest {
        val catalog = MessageCatalog("a-module/a-set") { """{"x":{"y":"text __p__"}}""" }
        val helper = NodeTestHelper(this, messages = listOf(catalog))
        helper.load(listOf(FailStub.type), """[{"id":"f","type":"fail"}]""")
        helper.runtime.red.t("a-module/a-set:x.y", mapOf("p" to 1)) shouldBe "text 1"
        helper.runtime.red.t("some.key") shouldBe "some.key"
        helper.unload()
    }

    @Test
    fun `fails on missing types`() = runTest {
        val helper = NodeTestHelper(this)
        assertFailsWith<MissingTypesException> {
            helper.load(emptyList(), """[{"id":"x","type":"nope"}]""")
        }.types shouldBe
            listOf("nope")
    }

    @Test
    fun `credentials, admin routes, redeploy and reload`() = runTest {
        val helper = NodeTestHelper(this, env = mapOf("A" to "1"))
        helper.load(listOf(DelayStub.type), delayFlow, """{"d":{"secret":"s"}}""")
        helper.getNode("d")!!.config.credentials["secret"] shouldBe KgString("s")
        helper.adminRequest("POST", "/delay/d").status shouldBe 200
        helper.adminRequest("POST", "/delay/zzz").status shouldBe 404
        helper.adminRequest("GET", "/delay/d").status shouldBe 404
        helper.adminRequest("POST", "/other/d/x").status shouldBe 404
        helper.helperNode("h").awaitMessage()
        val old = helper.getNode("d") as DelayStub
        helper.setFlows(
            """[{"id":"d","type":"delay","timeout":"${'$'}{A}","wires":[["h"]]},{"id":"h","type":"helper"}]"""
        )
        old.closed shouldBe true
        helper.getNode("d")!!.config["timeout"] shouldBe KgString("1")
        val kept = helper.getNode("d")
        helper.setFlows(
            """[{"id":"d","type":"delay","timeout":"${'$'}{A}","wires":[["h"]]},{"id":"h","type":"helper","name":"x"}]""",
            io.github.valtechmobility.knotengruen.core.runtime.DeployType.NODES
        )
        kotlin.test.assertSame(kept, helper.getNode("d"))
        helper.load(listOf(DelayStub.type), delayFlow)
        assertFailsWith<IllegalStateException> { helper.helperNode("d") }
        helper.unload()
        assertFailsWith<IllegalStateException> { helper.runtime }
        NodeTestHelper.matchPath("/a/{id}", "/a/1?x=2") shouldBe mapOf("id" to "1")
        advanceUntilIdle()
    }
}
