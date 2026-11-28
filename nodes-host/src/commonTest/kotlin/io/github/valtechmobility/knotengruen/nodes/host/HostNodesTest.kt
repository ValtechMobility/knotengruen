// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.host

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenBuild
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.KnotengruenConfig
import io.github.valtechmobility.knotengruen.runtime.embed.LogEvent
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class HostNodesTest {
    @Test
    fun versionIsTheProjectVersion() {
        HostNodes.VERSION shouldBe KnotengruenBuild.VERSION
    }

    private fun TestScope.knotengruen(
        hostNodes: HostNodes = HostNodes(),
        configure: KnotengruenConfig.() -> Unit = {
        },
    ) = Knotengruen {
        dispatcher = StandardTestDispatcher(testScheduler)
        nodes(CommonNodes, FunctionNodes, hostNodes)
        configure()
    }

    private fun <T> TestScope.collected(flow: Flow<T>): List<T> {
        val items = mutableListOf<T>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.toList(items) }
        return items
    }

    private fun msg(payload: Any?) = KgObject().also { it["payload"] = KgValue.of(payload) }

    private val passThrough = """[{"id":"t1","type":"tab"},
        {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["o"]]},
        {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]}]"""

    @Test
    fun `inject to host out is collected from the channel`() = runTest {
        val knotengruen = knotengruen()
        val received = collected(knotengruen.host.channel("events").messages)
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"in","type":"inject","z":"t1","once":true,"props":[{"p":"payload"},{"p":"topic","vt":"str"}],
             "payload":"42","payloadType":"num","topic":"answer","wires":[["o"]]},
            {"id":"o","type":"host out","z":"t1","channel":"events","wires":[]},
            {"id":"x","type":"host out","z":"t1","channel":"other","wires":[]}]"""
        )
        knotengruen.start()
        advanceUntilIdle()
        received.size shouldBe 1
        received[0]["payload"].toJsString() shouldBe "42"
        received[0]["topic"] shouldBe KgString("answer")
        (received[0]["_msgid"] is KgString) shouldBe true
        knotengruen.close()
    }

    @Test
    fun `host in to switch to host out routes messages`() = runTest {
        val knotengruen = knotengruen()
        val big = collected(knotengruen.host.channel("big").messages)
        val small = collected(knotengruen.host.channel("small").messages)
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"host in","z":"t1","channel":"numbers","wires":[["s"]]},
            {"id":"s","type":"switch","z":"t1","property":"payload","propertyType":"msg",
             "rules":[{"t":"gt","v":"10","vt":"num"},{"t":"else"}],"checkall":"true","outputs":2,"wires":[["b"],["l"]]},
            {"id":"b","type":"host out","z":"t1","channel":"big","wires":[]},
            {"id":"l","type":"host out","z":"t1","channel":"small","wires":[]}]"""
        )
        knotengruen.start()
        val channel = knotengruen.host.channel("numbers")
        channel.name shouldBe "numbers"
        listOf(5, 50, 7, 500).forEach { channel.send(msg(it)) shouldBe 1 }
        advanceUntilIdle()
        big.map { it["payload"].toJsString() } shouldContainExactly listOf("50", "500")
        small.map { it["payload"].toJsString() } shouldContainExactly listOf("5", "7")
        knotengruen.close()
    }

    @Test
    fun `send reaches every host in node of the channel and nothing when none runs`() = runTest {
        val knotengruen = knotengruen()
        val out = collected(knotengruen.host.channel("out").messages)
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i1","type":"host in","z":"t1","channel":"in","wires":[["o"]]},
            {"id":"i2","type":"host in","z":"t1","channel":"in","wires":[["o"]]},
            {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]}]"""
        )
        knotengruen.host.channel("in").send(msg("early")) shouldBe 0 // not started
        knotengruen.start()
        val original = msg("x")
        knotengruen.host.channel("in").send(original) shouldBe 2
        knotengruen.host.channel("nope").send(msg("y")) shouldBe 0
        advanceUntilIdle()
        out.size shouldBe 2
        assertSame(original, out[0])
        assertNotSame(out[0], out[1])
        out[1]["payload"] shouldBe KgString("x")
        knotengruen.stop()
        knotengruen.host.channel("in").send(msg("late")) shouldBe 0 // nodes closed
        knotengruen.close()
        assertFailsWith<IllegalStateException> { knotengruen.host.channel("in").send(msg("closed")) }
    }

    @Test
    fun `every collector gets the messages and cancelled collectors are removed`() = runTest {
        val hostNodes = HostNodes()
        val knotengruen = knotengruen(hostNodes)
        val a = mutableListOf<KgObject>()
        val b = mutableListOf<KgObject>()
        val jobA = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            knotengruen.host.channel("out").messages.toList(a)
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            knotengruen.host.channel("out").messages.toList(b)
        }
        knotengruen.setFlows(passThrough)
        knotengruen.start()
        knotengruen.host.channel("in").send(msg(1))
        advanceUntilIdle()
        hostNodes.subscribersOf("out").size shouldBe 2
        jobA.cancel()
        hostNodes.subscribersOf("out").size shouldBe 1
        knotengruen.host.channel("in").send(msg(2))
        advanceUntilIdle()
        a.map { it["payload"].toJsString() } shouldContainExactly listOf("1")
        b.map { it["payload"].toJsString() } shouldContainExactly listOf("1", "2")
        assertNotSame(a[0], b[0])
        knotengruen.close()
    }

    @Test
    fun `messages without collector are dropped with one warning`() = runTest {
        val warnings = mutableListOf<LogEvent>()
        val knotengruen = knotengruen { logger(LogLevel.WARN) { warnings += it } }
        knotengruen.setFlows(passThrough)
        knotengruen.start()
        repeat(3) { knotengruen.host.channel("in").send(msg(it)) }
        advanceUntilIdle()
        warnings.size shouldBe 1
        warnings[0].nodeId shouldBe "o"
        warnings[0].message shouldBe "no collector for host channel 'out': message dropped"
        val out = collected(knotengruen.host.channel("out").messages)
        knotengruen.host.channel("in").send(msg("seen"))
        advanceUntilIdle()
        out.size shouldBe 1
        knotengruen.close()
    }

    /** Starts a collector of channel "out" that blocks in its first emit until [gate] completes. */
    private fun TestScope.slowCollector(knotengruen: Knotengruen, gate: CompletableDeferred<Unit>): List<String> {
        val items = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            knotengruen.host.channel("out").messages.collect {
                items += it["payload"].toJsString()
                gate.await()
            }
        }
        return items
    }

    private suspend fun TestScope.overflowRun(overflow: BufferOverflow): Pair<List<String>, List<LogEvent>> {
        val warnings = mutableListOf<LogEvent>()
        val knotengruen = knotengruen(HostNodes(bufferCapacity = 2, onBufferOverflow = overflow)) {
            logger(LogLevel.WARN) { warnings += it }
        }
        val gate = CompletableDeferred<Unit>()
        val items = slowCollector(knotengruen, gate)
        knotengruen.setFlows(passThrough)
        knotengruen.start()
        (1..5).forEach { knotengruen.host.channel("in").send(msg(it)) }
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        knotengruen.close()
        return items to warnings
    }

    @Test
    fun `a slow collector loses the oldest messages by default`() = runTest {
        val (items, warnings) = overflowRun(BufferOverflow.DROP_OLDEST)
        items shouldContainExactly listOf("1", "4", "5")
        warnings.size shouldBe 1
        warnings[0].message shouldBe
            "host channel 'out': collector too slow, 1 message(s) dropped (buffer 2, DROP_OLDEST)"
    }

    @Test
    fun `DROP_LATEST keeps the buffered messages`() = runTest {
        val (items, warnings) = overflowRun(BufferOverflow.DROP_LATEST)
        items shouldContainExactly listOf("1", "2", "3")
        warnings.size shouldBe 1
        warnings[0].message shouldContain "DROP_LATEST"
    }

    @Test
    fun `SUSPEND makes host out wait until the collector takes the message`() = runTest {
        val (items, warnings) = overflowRun(BufferOverflow.SUSPEND)
        items shouldContainExactly listOf("1", "2", "3", "4", "5")
        warnings.size shouldBe 0
    }

    @Test
    fun `SUSPEND completes messages only after hand-off`() = runTest {
        val knotengruen = knotengruen(HostNodes(bufferCapacity = 1, onBufferOverflow = BufferOverflow.SUSPEND))
        val gate = CompletableDeferred<Unit>()
        val items = slowCollector(knotengruen, gate)
        val completed = collected(knotengruen.host.channel("done").messages)
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},
            {"id":"i","type":"host in","z":"t1","channel":"in","wires":[["o"]]},
            {"id":"o","type":"host out","z":"t1","channel":"out","wires":[]},
            {"id":"c","type":"complete","z":"t1","scope":["o"],"wires":[["d"]]},
            {"id":"d","type":"host out","z":"t1","channel":"done","wires":[]}]"""
        )
        knotengruen.start()
        (1..3).forEach { knotengruen.host.channel("in").send(msg(it)) }
        advanceUntilIdle()
        completed.map { it["payload"].toJsString() } shouldContainExactly listOf("1", "2") // 3 waits for buffer space
        gate.complete(Unit)
        advanceUntilIdle()
        completed.map { it["payload"].toJsString() } shouldContainExactly listOf("1", "2", "3")
        items shouldContainExactly listOf("1", "2", "3")
        knotengruen.close()
    }

    @Test
    fun `nodes without channel report an error`() = runTest {
        val errors = mutableListOf<LogEvent>()
        val knotengruen = knotengruen { logger(LogLevel.ERROR) { errors += it } }
        knotengruen.setFlows(
            """[{"id":"i","type":"host in","wires":[]},{"id":"o","type":"host out","channel":"","wires":[]}]"""
        )
        knotengruen.start()
        advanceUntilIdle()
        errors.map { it.nodeId to it.message } shouldContainExactly
            listOf("i" to "no channel configured", "o" to "no channel configured")
        knotengruen.close()
    }

    @Test
    fun `the bridge must be registered once per runtime`() = runTest {
        val plain = Knotengruen { dispatcher = StandardTestDispatcher(testScheduler) }
        assertFailsWith<IllegalStateException> { plain.host }.message!! shouldContain "HostNodes()"
        val shared = HostNodes()
        val first = knotengruen(shared)
        val second = knotengruen(shared)
        first.host
        assertFailsWith<IllegalStateException> { second.host }.message!! shouldContain "one Knotengruen"
        assertFailsWith<IllegalArgumentException> { HostNodes(bufferCapacity = 0) }
        listOf(plain, first, second).forEach { it.close() }
    }

    @Test
    fun `node set names and message catalog (D48)`() {
        HostNodes.SET_ID shouldBe "knotengruen-host/host"
        HostNodes().types.map { it.type } shouldContainExactly HostNodes.TYPES
        HostNodes().types.map { it.nodeSet }.toSet() shouldBe setOf(HostNodes.SET_ID)
        HostNodes().messages.map { it.namespace } shouldContainExactly listOf(HostNodes.SET_ID)
    }
}
