// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.concurrent.Volatile
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Several [Knotengruen] runtimes in one process (DECISIONS D36): same node modules, identical node ids, link names and
 * host channel names, different values — nothing may leak from one runtime into the other.
 */
class MultiRuntimeTest {
    /**
     * Makes the probe node of runtime A spin (block its thread) until [release] is called or [maxDuration] has passed.
     * No wall-clock assertion depends on it, so machine load cannot make the test flaky.
     */
    class BusyGate(val maxDuration: Duration) {
        val started = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()

        @Volatile
        var released = false

        fun release() {
            released = true
        }
    }

    /**
     * Test-only node: returns the previous `k` of node/flow/global context (memory and `file` store) in
     * `msg.before`, then stores `msg.payload` there; reports the payload as status and warning.
     */
    class ProbeNode(env: NodeEnv, private val gate: BusyGate?) : KgNode(env) {
        override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
            if (msg["topic"] == KgString("busy") && gate != null) {
                gate.started.complete(Unit)
                val mark = TimeSource.Monotonic.markNow()
                while (!gate.released && mark.elapsedNow() < gate.maxDuration) {
                    // spin: blocks runtime A's thread on purpose
                }
                gate.finished.complete(Unit)
            }
            val value = msg["payload"]
            fun shown(v: KgValue) = if (v == KgUndefined) KgString("-") else v
            msg["before"] = KgObject().also {
                it["node"] = shown(context.get("k"))
                it["flow"] = shown(context.flow.get("k"))
                it["global"] = shown(context.global.get("k"))
                it["file"] = shown(context.global.get("k", "file"))
            }
            context.set("k", value)
            context.flow.set("k", value)
            context.global.set("k", value)
            context.global.set("k", value, "file")
            context.flow.set("k", value, "file")
            status(NodeStatus(text = value.toJsString()))
            warn("probe " + value.toJsString())
            send(msg)
            done()
        }
    }

    private fun flows(label: String) = """[
        {"id":"t1","type":"tab","label":"$label"},
        {"id":"hin","type":"host in","z":"t1","channel":"cmd","wires":[["p1"]]},
        {"id":"p1","type":"probe","z":"t1","wires":[["lo"]]},
        {"id":"lo","type":"link out","z":"t1","name":"to-out","mode":"link","links":["li"],"wires":[]},
        {"id":"li","type":"link in","z":"t1","name":"to-out","links":["lo"],"wires":[["hout","dbg"]]},
        {"id":"hout","type":"host out","z":"t1","channel":"result","wires":[]},
        {"id":"dbg","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","wires":[]}
    ]"""

    private fun runtime(dir: String?, gate: BusyGate? = null) = Knotengruen {
        nodes(CommonNodes, FunctionNodes, HostNodes())
        nodeTypes(NodeType("probe", "test/probe") { ProbeNode(it, gate) })
        if (dir != null) {
            userDir = dir
            contextStorage = KgJson.parse(
                """{"default":{"module":"memory"},"file":{"module":"localfilesystem"}}"""
            ) as KgObject
            storage = FileFlowStorage(dir)
        }
    }

    private fun msg(payload: String, topic: String? = null) = KgObject().also {
        it["payload"] = KgString(payload)
        if (topic != null) it["topic"] = KgString(topic)
    }

    /** Collects [flow] into a channel; subscribed before this returns. */
    private fun <T> CoroutineScope.channelOf(flow: Flow<T>): Pair<Channel<T>, Job> {
        val channel = Channel<T>(Channel.UNLIMITED)
        val job = launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { channel.send(it) } }
        return channel to job
    }

    private fun read(dir: String, vararg parts: String) =
        SystemFileSystem.source(Path(dir, *parts)).buffered().use { it.readString() }

    private fun KgObject.before(scope: String) = (this["before"] as KgObject)[scope].toJsString()

    private suspend fun <T> Channel<T>.drain(count: Int): List<T> {
        val items = mutableListOf<T>()
        while (items.size < count) items += receive()
        return items
    }

    @Test
    fun `two runtimes keep context, links, host channels, observability and storage apart`() = runTest {
        val dirA = tempDir()
        val dirB = tempDir()
        try {
            withContext(Dispatchers.Default) {
                withTimeout(30.seconds) { isolationScenario(dirA, dirB) }
            }
            read(dirA, "flows.json") shouldContain "\"label\":\"A\""
            read(dirB, "flows.json") shouldContain "\"label\":\"B\""
            val globalA = read(dirA, "context", "global", "global.json")
            val globalB = read(dirB, "context", "global", "global.json")
            globalA shouldContain "a2"
            globalA shouldNotContain "b"
            globalB shouldContain "b2"
            globalB shouldNotContain "a"
            read(dirA, "context", "t1", "flow.json") shouldContain "a2"
            read(dirB, "context", "t1", "flow.json") shouldContain "b2"
        } finally {
            deleteRecursively(dirA)
            deleteRecursively(dirB)
        }
    }

    private suspend fun isolationScenario(dirA: String, dirB: String) = coroutineScope {
        val a = runtime(dirA)
        val b = runtime(dirB)
        val (resultsA, jobResA) = channelOf(a.host.channel("result").messages)
        val (resultsB, jobResB) = channelOf(b.host.channel("result").messages)
        val (debugA, jobDbgA) = channelOf(a.debugMessages)
        val (debugB, jobDbgB) = channelOf(b.debugMessages)
        val (statusA, jobStA) = channelOf(a.statuses.filter { it.nodeId == "p1" })
        val (statusB, jobStB) = channelOf(b.statuses.filter { it.nodeId == "p1" })
        val (logA, jobLogA) = channelOf(a.logs(LogLevel.WARN).filter { it.message.startsWith("probe") })
        val (logB, jobLogB) = channelOf(b.logs(LogLevel.WARN).filter { it.message.startsWith("probe") })
        a.setFlows(flows("A"))
        b.setFlows(flows("B"))
        a.start()
        b.start()

        a.host.channel("cmd").send(msg("a1")) shouldBe 1
        val a1 = resultsA.receive()
        b.host.channel("cmd").send(msg("b1")) shouldBe 1
        val b1 = resultsB.receive()
        a.host.channel("cmd").send(msg("a2")) shouldBe 1
        val a2 = resultsA.receive()
        b.host.channel("cmd").send(msg("b2")) shouldBe 1
        val b2 = resultsB.receive()

        // link out -> link in stayed within each runtime, and each runtime's context only saw its own values
        listOf(a1, a2, b1, b2).map { it["payload"].toJsString() } shouldBe listOf("a1", "a2", "b1", "b2")
        for (scope in listOf("node", "flow", "global", "file")) {
            a1.before(scope) shouldBe "-"
            b1.before(scope) shouldBe "-"
            a2.before(scope) shouldBe "a1"
            b2.before(scope) shouldBe "b1"
        }
        debugA.drain(2).map { it["msg"].toJsString() } shouldBe listOf("a1", "a2")
        debugB.drain(2).map { it["msg"].toJsString() } shouldBe listOf("b1", "b2")
        statusA.drain(2).map { it.status.text } shouldBe listOf("a1", "a2")
        statusB.drain(2).map { it.status.text } shouldBe listOf("b1", "b2")
        logA.drain(2).map { it.message } shouldBe listOf("probe a1", "probe a2")
        logB.drain(2).map { it.message } shouldBe listOf("probe b1", "probe b2")

        a.close()
        b.close()
        listOf(resultsA, resultsB, debugA, debugB, logA, logB).forEach {
            it.tryReceive().getOrNull() shouldBe null
        }
        listOf(jobResA, jobResB, jobDbgA, jobDbgB, jobStA, jobStB, jobLogA, jobLogB).forEach { it.cancel() }
    }

    @Test
    fun `a CPU-busy flow in one runtime does not stall another runtime where threads exist`() = runTest {
        withContext(Dispatchers.Default) {
            withTimeout(30.seconds) {
                val parallel = defaultDispatcherRunsInParallel()
                // JVM/Android: A spins until B has been served (released below; the cap only guards a hang).
                // JS: one thread, nobody can release A, so it spins a fixed time (mocha's per-test timeout is 2 s).
                val gate = BusyGate(if (parallel) 20.seconds else 400.milliseconds)
                val a = runtime(null, gate)
                val b = runtime(null)
                a.setFlows(flows("A"))
                b.setFlows(flows("B"))
                a.start()
                b.start()
                coroutineScope {
                    val (resultsB, job) = channelOf(b.host.channel("result").messages)
                    a.host.channel("cmd").send(msg("x", topic = "busy"))
                    gate.started.await()
                    val aStillBusy = try {
                        b.host.channel("cmd").send(msg("b1"))
                        resultsB.receive()["payload"] shouldBe KgString("b1")
                        !gate.finished.isCompleted
                    } finally {
                        gate.release() // never leave A spinning, also when an assertion fails
                    }
                    // JVM/Android: own runtime thread each, B is served while A spins (A spins until released, so
                    // this holds under any load). JS: one thread for all runtimes (like Node-RED itself), so B waits
                    // until A's node returns.
                    println("multi-runtime CPU isolation: parallel=$parallel, B served while A busy=$aStillBusy")
                    aStillBusy shouldBe parallel
                    job.cancel()
                }
                gate.finished.await()
                a.close()
                b.close()
            }
        }
    }

    private class Flag {
        @Volatile
        var set = false
    }

    /** True if two blocking tasks on [Dispatchers.Default] run at the same time (false on JS). */
    private suspend fun defaultDispatcherRunsInParallel(): Boolean = coroutineScope {
        val flag = Flag()
        val waiter = async(Dispatchers.Default) {
            val mark = TimeSource.Monotonic.markNow()
            while (!flag.set && mark.elapsedNow() < 200.milliseconds) {
                // spin: blocks this thread on purpose
            }
            flag.set
        }
        val setter = async(Dispatchers.Default) { flag.set = true }
        setter.await()
        waiter.await()
    }
}
