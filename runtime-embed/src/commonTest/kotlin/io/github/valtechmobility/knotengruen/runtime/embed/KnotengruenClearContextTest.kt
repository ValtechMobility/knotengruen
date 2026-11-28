// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Writes (`msg.op == "set"`) or reads node/flow/global context `k` in `msg.store` and reports what it read. */
private class ContextNode(env: NodeEnv, private val reads: MutableList<List<KgValue>>) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val store = (msg["store"] as? KgString)?.value
        if (msg["op"] == KgString("set")) {
            context.set("k", KgString("node"), store)
            context.flow.set("k", KgString("flow"), store)
            context.global.set("k", KgString("global"), store)
            context.global.set("seed", KgNumber(2.0), store)
        } else {
            reads += listOf(
                context.get("k", store),
                context.flow.get("k", store),
                context.global.get("k", store),
                context.global.get("seed", store)
            )
        }
        done()
    }
}

class KnotengruenClearContextTest {
    private val flows = """[{"id":"t1","type":"tab","label":"Flow 1"},{"id":"c","type":"ctx","z":"t1","wires":[]}]"""
    private val reads = mutableListOf<List<KgValue>>()
    private val ctxType = NodeType("ctx", "test/ctx") { ContextNode(it, reads) }

    private fun TestScope.knotengruen(dir: String? = null) = testKnotengruen {
        nodeTypes(ctxType)
        functionGlobalContext = KgJson.parse("""{"seed":1}""") as KgObject
        if (dir != null) {
            userDir = dir
            contextStorage = KgJson.parse(
                """{"default":{"module":"localfilesystem"},"mem":{"module":"memory"}}"""
            ) as KgObject
        }
    }

    private suspend fun TestScope.send(knotengruen: Knotengruen, op: String, store: String? = null) {
        knotengruen.advanced.withRuntime {
            getNode("c")!!.receive(
                KgObject().also {
                    it["op"] = KgString(op)
                    if (store != null) it["store"] = KgString(store)
                }
            )
        }
        runCurrent()
    }

    private val cleared = listOf(KgUndefined, KgUndefined, KgUndefined, KgNumber(1.0))
    private val written = listOf(KgString("node"), KgString("flow"), KgString("global"), KgNumber(2.0))

    @Test
    fun `clearContext removes node, flow and global context of the memory store`() = runTest {
        val knotengruen = knotengruen()
        knotengruen.setFlows(flows)
        knotengruen.start()
        send(knotengruen, "set")
        send(knotengruen, "get")
        knotengruen.stop()
        knotengruen.clearContext()
        knotengruen.start()
        send(knotengruen, "get")
        reads shouldBe listOf(written, cleared) // global is reset to functionGlobalContext
        knotengruen.close()
    }

    @Test
    fun `clearContext removes localfilesystem files, memory stores and pending writes`() = runTest {
        val dir = tempDir()
        try {
            val knotengruen = knotengruen(dir)
            knotengruen.setFlows(flows)
            knotengruen.start()
            send(knotengruen, "set")
            send(knotengruen, "set", "mem")
            advanceTimeBy(31_000) // localfilesystem flush
            SystemFileSystem.exists(Path(dir, "context", "global", "global.json")) shouldBe true
            SystemFileSystem.exists(Path(dir, "context", "t1", "c.json")) shouldBe true
            send(knotengruen, "set") // pending write while clearing
            knotengruen.stop()
            knotengruen.clearContext()
            advanceTimeBy(60_000)
            SystemFileSystem.list(Path(dir, "context")).shouldBeEmpty()
            knotengruen.start()
            send(knotengruen, "get")
            send(knotengruen, "get", "mem")
            reads shouldBe listOf(cleared, cleared)
            knotengruen.close()
            SystemFileSystem.list(Path(dir, "context")).shouldBeEmpty()
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `clearContext before the first start removes the stored context of an earlier runtime`() = runTest {
        val dir = tempDir()
        try {
            val first = knotengruen(dir)
            first.setFlows(flows)
            first.start()
            send(first, "set")
            first.close() // flushes
            SystemFileSystem.exists(Path(dir, "context", "global", "global.json")) shouldBe true
            val second = knotengruen(dir)
            second.clearContext()
            SystemFileSystem.list(Path(dir, "context")).shouldBeEmpty()
            second.setFlows(flows)
            second.start()
            send(second, "get")
            reads shouldBe listOf(cleared)
            second.close()
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `clearContext is rejected while flows run and after close`() = runTest {
        val knotengruen = knotengruen()
        knotengruen.setFlows(flows)
        knotengruen.start()
        send(knotengruen, "set")
        assertFailsWith<IllegalStateException> { knotengruen.clearContext() }
        send(knotengruen, "get")
        reads shouldBe listOf(written) // nothing was cleared
        knotengruen.close()
        assertFailsWith<IllegalStateException> { knotengruen.clearContext() }
        advanceUntilIdle()
    }

    // ---- stop() closes the context stores like Node-RED's runtime stop(), start() loads them again -------------

    @Test
    fun `stop flushes localfilesystem context and start reads the files again`() = runTest {
        val dir = tempDir()
        try {
            val knotengruen = knotengruen(dir)
            knotengruen.setFlows(flows)
            knotengruen.start()
            send(knotengruen, "set")
            val global = Path(dir, "context", "global", "global.json")
            SystemFileSystem.exists(global) shouldBe false // cached, flushed after 30 s
            knotengruen.stop()
            KgJson.parse(SystemFileSystem.source(global).buffered().use { it.readString() })
                .let { (it as KgObject)["k"] } shouldBe KgString("global")
            // the store is opened again on start: changes made to the files while stopped are read
            SystemFileSystem.sink(global).buffered().use { it.writeString("""{"k":"edited","seed":3}""") }
            knotengruen.start()
            send(knotengruen, "get")
            reads shouldBe listOf(listOf(KgString("node"), KgString("flow"), KgString("edited"), KgNumber(3.0)))
            knotengruen.close()
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `clearContext after stop leaves the stores closed and close after stop flushes nothing twice`() = runTest {
        val dir = tempDir()
        try {
            val knotengruen = knotengruen(dir)
            knotengruen.setFlows(flows)
            knotengruen.start()
            send(knotengruen, "set")
            knotengruen.stop()
            knotengruen.clearContext()
            SystemFileSystem.list(Path(dir, "context")).shouldBeEmpty()
            // closed again: a file written while stopped is read by the next start
            val global = Path(dir, "context", "global", "global.json")
            SystemFileSystem.createDirectories(Path(dir, "context", "global"))
            SystemFileSystem.sink(global).buffered().use { it.writeString("""{"k":"outside"}""") }
            knotengruen.start()
            send(knotengruen, "get")
            reads shouldBe listOf(listOf(KgUndefined, KgUndefined, KgString("outside"), KgNumber(1.0)))
            knotengruen.stop()
            knotengruen.close() // the stores are already closed: nothing is flushed again, no failure
            SystemFileSystem.source(global).buffered().use { it.readString() } shouldBe """{"k":"outside"}"""
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `clearContext before the first start leaves the stores closed so start reads files written after it`() =
        runTest {
            // clearContext() opens the stores; start() must load them again, not reuse that load
            val dir = tempDir()
            try {
                val knotengruen = knotengruen(dir)
                knotengruen.clearContext()
                val global = Path(dir, "context", "global", "global.json")
                SystemFileSystem.createDirectories(Path(dir, "context", "global"))
                SystemFileSystem.sink(global).buffered().use { it.writeString("""{"k":"outside"}""") }
                knotengruen.setFlows(flows)
                knotengruen.start()
                send(knotengruen, "get")
                reads shouldBe listOf(listOf(KgUndefined, KgUndefined, KgString("outside"), KgNumber(1.0)))
                knotengruen.close()
            } finally {
                deleteRecursively(dir)
            }
        }

    @Test
    fun `stop and start drop a configured memory store like Node-RED`() = runTest {
        val dir = tempDir()
        try {
            val knotengruen = knotengruen(dir)
            knotengruen.setFlows(flows)
            knotengruen.start()
            send(knotengruen, "set", "mem")
            send(knotengruen, "get", "mem")
            knotengruen.stop()
            knotengruen.start()
            send(knotengruen, "get", "mem")
            reads shouldBe listOf(written, cleared) // Node-RED creates the store again in start()
            knotengruen.close()
        } finally {
            deleteRecursively(dir)
        }
    }

    @Test
    fun `stop and start keep flow and global context without contextStorage`() = runTest {
        val knotengruen = knotengruen()
        knotengruen.setFlows(flows)
        knotengruen.start()
        send(knotengruen, "set")
        knotengruen.stop()
        knotengruen.start()
        send(knotengruen, "get")
        // node context is deleted when the node closes (no configured store), the default memory store is kept
        reads shouldBe listOf(listOf(KgUndefined, KgString("flow"), KgString("global"), KgNumber(2.0)))
        knotengruen.close()
    }

    @Test
    fun `stopFlows keeps the context stores open`() = runTest {
        val dir = tempDir()
        try {
            val knotengruen = knotengruen(dir)
            knotengruen.setFlows(flows)
            knotengruen.start()
            send(knotengruen, "set")
            knotengruen.stopFlows() // Node-RED's "Stop flows" does not close the context
            val global = Path(dir, "context", "global", "global.json")
            SystemFileSystem.exists(global) shouldBe false
            advanceTimeBy(31_000) // the flush timer of the open store still runs
            SystemFileSystem.exists(global) shouldBe true
            knotengruen.startFlows()
            send(knotengruen, "get")
            reads shouldBe listOf(written)
            knotengruen.close()
        } finally {
            deleteRecursively(dir)
        }
    }
}
