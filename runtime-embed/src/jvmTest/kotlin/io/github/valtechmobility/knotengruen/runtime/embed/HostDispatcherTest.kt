package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test

/** Sends [COUNT] messages per input: each delivery is its own coroutine on the runtime dispatcher. */
private class BurstNode(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        repeat(COUNT) { send(KgObject()) }
        done()
    }

    companion object {
        const val COUNT = 40
    }
}

/** Records how many input handlers run at the same time; blocks briefly so overlapping threads would show. */
private class ProbeNode(env: NodeEnv, private val probe: Probe) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val now = probe.active.incrementAndGet()
        probe.maxActive.accumulateAndGet(now, ::maxOf)
        Thread.sleep(2)
        probe.active.decrementAndGet()
        probe.handled.incrementAndGet()
        done()
    }
}

private class Probe {
    val active = AtomicInteger()
    val maxActive = AtomicInteger()
    val handled = AtomicInteger()
}

class HostDispatcherTest {
    @Test
    fun `a multi-threaded host dispatcher is confined to one flow at a time`() = runBlocking {
        val probe = Probe()
        val knotengruen = Knotengruen {
            dispatcher = Dispatchers.IO // not single-threaded: Knotengruen must serialise it (D8)
            nodeTypes(
                NodeType("burst", "test/burst") { BurstNode(it) },
                NodeType("probe", "test/probe") { ProbeNode(it, probe) }
            )
        }
        knotengruen.setFlows(
            """[{"id":"t1","type":"tab"},
                {"id":"b","type":"burst","z":"t1","wires":[["p"]]},
                {"id":"p","type":"probe","z":"t1","wires":[]}]"""
        )
        knotengruen.start()
        knotengruen.advanced.withRuntime { getNode("b")!!.receive(KgObject()) }
        withTimeout(10_000) { while (probe.handled.get() < BurstNode.COUNT) delay(10) }
        probe.maxActive.get() shouldBe 1
        knotengruen.close()
    }
}
