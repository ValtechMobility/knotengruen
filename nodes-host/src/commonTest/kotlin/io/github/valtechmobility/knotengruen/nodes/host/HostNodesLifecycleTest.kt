// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.host

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Host bridge behaviour across deploys and runtime re-creation. */
class HostNodesLifecycleTest {
    private val slowClose = NodeType("slow close", "test/slow") { env ->
        object : KgNode(env) {
            override suspend fun onClose(removed: Boolean) = delay(1_000)
        }
    }

    private fun TestScope.knotengruen(hostNodes: HostNodes = HostNodes()) = Knotengruen {
        dispatcher = StandardTestDispatcher(testScheduler)
        nodes(CommonNodes, hostNodes)
        nodeTypes(slowClose)
    }

    private fun msg(n: Int) = KgObject().also { it["payload"] = KgNumber(n.toDouble()) }

    private val passThrough = """[{"id":"t1","type":"tab"},
        {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["o"]]},
        {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]},
        {"id":"s","type":"slow close","z":"t1","wires":[]}]"""

    private val changedPassThrough = passThrough.replace("\"type\":\"tab\"}", "\"type\":\"tab\",\"label\":\"x\"}")

    @Test
    fun `a message sent during a deploy reaches the redeployed flows`() = runTest {
        val knotengruen = knotengruen()
        val out = mutableListOf<KgObject>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            knotengruen.host.channel("out").messages.toList(out)
        }
        knotengruen.setFlows(passThrough)
        knotengruen.start()
        advanceUntilIdle()
        val deploy = launch { knotengruen.setFlows(changedPassThrough) }
        advanceTimeBy(500) // the deploy waits for the slow node; `host in` is already closed
        runCurrent()
        val sent = async { knotengruen.host.channel("in").send(msg(1)) }
        advanceUntilIdle()
        deploy.join()
        sent.await() shouldBe 1
        out.map { it["payload"].toJsString() } shouldBe listOf("1")
        knotengruen.close()
    }

    @Test
    fun `a HostNodes instance serves a new runtime after the old one is closed`() = runTest {
        val shared = HostNodes()
        val first = knotengruen(shared)
        val firstOut = mutableListOf<KgObject>()
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            first.host.channel("out").messages.toList(firstOut)
        }
        first.setFlows(passThrough)
        first.start()
        first.host.channel("in").send(msg(1))
        advanceUntilIdle()
        first.close()
        advanceUntilIdle()
        collector.isCompleted shouldBe true
        firstOut.size shouldBe 1

        val second = knotengruen(shared)
        val secondOut = mutableListOf<KgObject>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            second.host.channel("out").messages.toList(secondOut)
        }
        second.setFlows(passThrough)
        second.start()
        second.host.channel("in").send(msg(2)) shouldBe 1
        advanceUntilIdle()
        secondOut.map { it["payload"].toJsString() } shouldBe listOf("2")
        firstOut.size shouldBe 1
        second.close()
    }

    @Test
    fun `a close cancelled while a deploy holds the lock stays closed and releases HostNodes`() = runTest {
        val shared = HostNodes()
        val first = knotengruen(shared)
        first.setFlows(passThrough)
        first.start()
        advanceUntilIdle()
        val deploy = launch { first.setFlows(changedPassThrough) }
        advanceTimeBy(500) // the deploy holds the lock while the slow node closes
        runCurrent()
        val closing = launch { first.close() }
        runCurrent()
        closing.cancel() // e.g. onDestroy's wait expired while close() waits for the deploy
        advanceUntilIdle()
        deploy.join()
        first.state.value shouldBe Knotengruen.State.CLOSED
        assertFailsWith<IllegalStateException> { first.start() }

        val second = knotengruen(shared)
        val out = mutableListOf<KgObject>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            second.host.channel("out").messages.toList(out)
        }
        second.setFlows(passThrough)
        second.start()
        second.host.channel("in").send(msg(3)) shouldBe 1
        advanceUntilIdle()
        out.map { it["payload"].toJsString() } shouldBe listOf("3")
        second.close()
    }

    @Test
    fun `collecting a channel of a closed runtime completes at once`() = runTest {
        val knotengruen = knotengruen()
        knotengruen.close()
        knotengruen.host.channel("out").messages.toList() shouldBe emptyList()
        assertFailsWith<IllegalStateException> { knotengruen.host.channel("in").send(msg(1)) }
    }

    @Test
    fun `two HostNodes instances in one runtime are rejected`() = runTest {
        val knotengruen = Knotengruen {
            dispatcher = StandardTestDispatcher(testScheduler)
            nodes(CommonNodes, HostNodes(), HostNodes())
        }
        assertFailsWith<IllegalStateException> { knotengruen.host }.message!! shouldContain "one HostNodes"
        knotengruen.close()
    }

    @Test
    fun `a cancelled receive is not counted as a dropped message`() = runTest {
        val nodes = HostNodes(bufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val subscriber = nodes.subscribe("out")
        val receiver = launch { subscriber.channel.receive() }
        runCurrent() // the receiver is suspended in receive()
        subscriber.channel.trySend(msg(1)) // handed to the receiver, which has not resumed yet
        receiver.cancel() // the element is undelivered
        advanceUntilIdle()
        subscriber.dropped shouldBe 0L
        nodes.unsubscribe("out", subscriber)
    }
}
