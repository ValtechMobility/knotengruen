// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.runtime.NodeObserver
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Ports of `nodes/Node_spec.js` (via the runtime instead of stubbed flows). */
class NodeInstanceTest {
    private val chain = """[{"id":"t1","type":"tab"},
        {"id":"n1","x":1,"y":1,"z":"t1","type":"testDone","wires":[["n2"]]},
        {"id":"n2","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},
        {"id":"n3","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},
        {"id":"n4","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},
        {"id":"n5","x":1,"y":1,"z":"t1","type":"testDone","wires":[]}]"""

    private suspend fun TestScope.started(json: String = chain) = fixture().also { it.runtime.start(flowOf(json)) }

    @Test
    fun `constructor - is called with an id, a type, a name and some wires`() = runTest {
        val f = started(
            """[{"id":"t1","type":"tab"},{"id":"123","x":1,"y":1,"z":"t1","type":"test","name":"barney","wires":[["456"],["789"]]}]"""
        )
        val n = f["123"]
        n.id shouldBe "123"
        n.type shouldBe "test"
        n.name shouldBe "barney"
        n.z shouldBe "t1"
        n.config.wires shouldBe listOf(listOf("456"), listOf("789"))
    }

    @Test
    fun `close - accepts a callback with removed and done parameters`() = runTest {
        val f = started()
        f.runtime.setFlows(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"n1","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},{"id":"n3","x":1,"y":1,"z":"t1","type":"testDone","d":true,"wires":[]}]"""
            )
        )
        // first instances: n1 kept (removed=false), n2/n4/n5 deleted, n3 disabled → removed=true
        f.probe.stoppedOrder shouldContainExactly listOf("n1", "n2", "n3", "n4", "n5")
        f.probe.created shouldContainExactly listOf("n1", "n2", "n3", "n4", "n5", "n1")
        f["n1"].removedFlag shouldBe null // new instance still running
        f.runtime.stop()
        f["n1"].removedFlag shouldBe false
    }

    @Test
    fun `close - removed flag is true for deleted and disabled nodes`() = runTest {
        val f = started()
        val first = f.probe.nodes.toMap()
        f.runtime.setFlows(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"n1","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},{"id":"n3","x":1,"y":1,"z":"t1","type":"testDone","d":true,"wires":[]}]"""
            )
        )
        first.getValue("n1").removedFlag shouldBe false
        first.getValue("n2").removedFlag shouldBe true
        first.getValue("n3").removedFlag shouldBe true
        f.runtime.setFlows(
            flowOf(
                """[{"id":"t1","type":"tab","disabled":true},{"id":"n1","x":1,"y":1,"z":"t1","type":"testDone","wires":[]}]"""
            )
        )
        assertTrue(f.probe.nodes.getValue("n1") !== first.getValue("n1"))
        f.probe.nodes.getValue("n1").removedFlag shouldBe true
    }

    @Test
    fun `close - cancels the node scope and ignores further input`() = runTest {
        val f = started()
        var fired = false
        f["n2"].scope.launch {
            delay(1000)
            fired = true
        }
        f.runtime.stop()
        advanceUntilIdle()
        fired shouldBe false
        f["n2"].receive(objOf("{}"))
        f["n2"].handled shouldBe 0
    }

    @Test
    fun `close - nodeCloseTimeout 0 or missing uses 15000 ms, negative uses 1 ms`() = runTest {
        // Node-RED: setTimeout(…, settings.nodeCloseTimeout || 15000); Node clamps delays < 1 to 1 ms
        val slowClose = """[{"id":"t1","type":"tab"},
            {"id":"n1","x":1,"y":1,"z":"t1","type":"test","closeDelay":100,"wires":[]},
            {"id":"n2","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""
        for (setting in listOf("0", "\"\"", "null")) {
            val f = fixture(settings = """{"nodeCloseTimeout":$setting}""")
            f.runtime.start(flowOf(slowClose))
            f.runtime.stop()
            f.probe.stoppedOrder.toSet() shouldBe setOf("n1", "n2")
            f.logs.none { it.level == LogLevel.ERROR } shouldBe true
        }
        for (setting in listOf("-5", "0.5", "\"x\"", "3000000000")) {
            val f = fixture(settings = """{"nodeCloseTimeout":$setting}""")
            f.runtime.start(flowOf(slowClose))
            f.runtime.stop()
            // the close handler runs; only the slow one times out after 1 ms
            f.probe.stoppedOrder shouldBe listOf("n2")
            f.logs.single { it.level == LogLevel.ERROR }.msg shouldBe "Error stopping node: Close timed out"
        }
        val f = fixture(settings = """{"nodeCloseTimeout":"200"}""")
        f.runtime.start(flowOf(slowClose))
        f.runtime.stop()
        f.probe.stoppedOrder.toSet() shouldBe setOf("n1", "n2")
    }

    @Test
    fun `receive - emits input event when called`() = runTest {
        val f = started()
        val msg = objOf("""{"payload":"hello world"}""")
        f["n1"].receive(msg)
        f["n1"].handled shouldBe 1
        assertSame(msg, f["n1"].messages[0])
        (msg["_msgid"] as KgString).value shouldMatch Regex("[0-9a-f]{16}")
    }

    @Test
    fun `receive - handles thrown errors`() = runTest {
        val f = started("""[{"id":"t1","type":"tab"},{"id":"n1","x":1,"y":1,"z":"t1","type":"testThrow","wires":[]}]""")
        f["n1"].receive(objOf("{}"))
        val e = f.logs.single { it.level == LogLevel.ERROR }
        e.id shouldBe "n1"
        (e.msg as IllegalStateException).message shouldBe "thrown"
    }

    @Test
    fun `receive - logs error if callback provides error`() = runTest {
        val f =
            started("""[{"id":"t1","type":"tab"},{"id":"n1","x":1,"y":1,"z":"t1","type":"testDoneError","wires":[]}]""")
        f["n1"].receive(objOf("{}"))
        f.logs.single { it.level == LogLevel.ERROR }.msg shouldBe "boom"
    }

    @Test
    fun `send - emits a single message`() = runTest {
        val f = started()
        val msg = objOf("""{"payload":"hello world"}""")
        f["n1"].nodeEnv.send(msg)
        advanceUntilIdle()
        assertSame(msg, f["n2"].messages.single())
        assertTrue(msg["_msgid"] is KgString)
    }

    @Test
    fun `send - emits multiple messages on a single output`() = runTest {
        val f = started()
        val messages = listOf(objOf("""{"payload":"hello world"}"""), objOf("""{"payload":"hello world again"}"""))
        f["n1"].nodeEnv.send(KgArray(mutableListOf(KgArray(messages.toMutableList()))))
        advanceUntilIdle()
        val got = f["n2"].messages
        got.size shouldBe 2
        assertSame(messages[0], got[0])
        assertTrue(messages[1] !== got[1]) // second event is cloned
        got[1]["payload"] shouldBe KgString("hello world again")
    }

    @Test
    fun `send - emits messages to multiple outputs`() = runTest {
        val f = started(
            """[{"id":"t1","type":"tab"},
            {"id":"n1","x":1,"y":1,"z":"t1","type":"testDone","wires":[["n2"],["n3"],["n4","n5"]]},
            {"id":"n2","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},{"id":"n3","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},
            {"id":"n4","x":1,"y":1,"z":"t1","type":"testDone","wires":[]},{"id":"n5","x":1,"y":1,"z":"t1","type":"testDone","wires":[]}]"""
        )
        val m0 = objOf("""{"payload":"hello world"}""")
        val m2 = objOf("""{"payload":"hello world again"}""")
        f["n1"].nodeEnv.send(KgArray(mutableListOf(m0, KgNull, m2)))
        advanceUntilIdle()
        assertSame(m0, f["n2"].messages.single())
        f["n3"].messages.size shouldBe 0
        val c4 = f["n4"].messages.single()
        val c5 = f["n5"].messages.single()
        assertTrue(c4 !== m2 && c5 !== m2)
        c4["_msgid"] shouldBe m0["_msgid"]
        c5["_msgid"] shouldBe m0["_msgid"]
    }

    @Test
    fun `send - emits no messages`() = runTest {
        val f = started()
        f["n1"].nodeEnv.send(KgUndefined)
        f["n1"].nodeEnv.send(KgNull)
        f["n1"].nodeEnv.send(KgArray())
        advanceUntilIdle()
        f["n2"].handled shouldBe 0
    }

    @Test
    fun `send - keeps an existing _msgid and reports non-message values`() = runTest {
        val f = started()
        val msg = objOf("""{"_msgid":"abc"}""")
        f["n1"].nodeEnv.send(msg)
        f["n1"].nodeEnv.send(KgNumber(1.0))
        f["n1"].nodeEnv.send(KgArray(mutableListOf(KgArray(mutableListOf(KgString("x"))))))
        advanceUntilIdle()
        f["n2"].messages.single()["_msgid"] shouldBe KgString("abc")
        f.logs.filter { it.level == LogLevel.ERROR }.map { it.msg } shouldContainExactly listOf(
            "Node tried to send a message of type number",
            "Node tried to send a message of type string"
        )
    }

    @Test
    fun `send - reports Buffer, Date and nested array messages as unsupported`() = runTest {
        // Node-RED delivers any typeof 'object' value as a message; Knotengruen messages are plain objects (D4)
        val f = started()
        f["n1"].nodeEnv.send(KgBuffer(byteArrayOf(1)))
        f["n1"].nodeEnv.send(KgArray(mutableListOf(KgDate(0.0))))
        f["n1"].nodeEnv.send(KgArray(mutableListOf(KgArray(mutableListOf(KgArray())))))
        advanceUntilIdle()
        f["n2"].handled shouldBe 0
        f.logs.filter { it.level == LogLevel.ERROR }.map { it.msg } shouldContainExactly listOf(
            "unsupported: message of type Buffer",
            "unsupported: message of type Date",
            "unsupported: message of type Array"
        )
    }

    @Test
    fun `send - nodes without wires drop everything`() = runTest {
        val f = started()
        f["n3"].nodeEnv.send(KgNumber(1.0))
        f.logs.none { it.level == LogLevel.ERROR } shouldBe true
    }

    @Test
    fun `send - delivers synchronously with runtimeSyncDelivery`() = runTest {
        val f = fixture(settings = """{"runtimeSyncDelivery":true}""")
        f.runtime.start(flowOf(chain))
        f["n1"].receive(objOf("{}"))
        f["n2"].handled shouldBe 1
    }

    @Test
    fun `send - runtimeSyncDelivery uses JS truthiness`() = runTest {
        for (setting in listOf("\"true\"", "1", "\"false\"")) {
            val f = fixture(settings = """{"runtimeSyncDelivery":$setting}""")
            f.runtime.start(flowOf(chain))
            f["n1"].receive(objOf("{}"))
            f["n2"].handled shouldBe 1
        }
        for (setting in listOf("0", "\"\"", "null", "false")) {
            val f = fixture(settings = """{"runtimeSyncDelivery":$setting}""")
            f.runtime.start(flowOf(chain))
            f["n1"].receive(objOf("{}"))
            f["n2"].handled shouldBe 0
        }
    }

    @Test
    fun `send - delivery is asynchronous and FIFO`() = runTest {
        val f = started(
            """[{"id":"t1","type":"tab"},
            {"id":"a","x":1,"y":1,"z":"t1","type":"testDone","wires":[["c"]]},
            {"id":"b","x":1,"y":1,"z":"t1","type":"testDone","wires":[["c"]]},
            {"id":"c","x":1,"y":1,"z":"t1","type":"testDone","wires":[]}]"""
        )
        f["a"].receive(objOf("""{"payload":1}"""))
        f["b"].receive(objOf("""{"payload":2}"""))
        f["a"].receive(objOf("""{"payload":3}"""))
        f["c"].handled shouldBe 0
        advanceUntilIdle()
        f["c"].messages.map { it["payload"] } shouldContainExactly listOf(1, 2, 3).map { KgNumber(it.toDouble()) }
    }

    @Test
    fun `log - produces a log message with a name`() = runTest {
        val f =
            started(
                """[{"id":"t1","type":"tab"},{"id":"123","x":1,"y":1,"z":"t1","type":"test","name":"barney","wires":[]}]"""
            )
        f["123"].log("a log message")
        f["123"].warn("a warning")
        f["123"].debug("d")
        f["123"].trace("t")
        val logs = f.logs.filter { it.id == "123" }
        logs.map { it.level } shouldContainExactly listOf(LogLevel.INFO, LogLevel.WARN, LogLevel.DEBUG, LogLevel.TRACE)
        logs[0].msg shouldBe "a log message"
        logs[0].name shouldBe "barney"
        logs[0].type shouldBe "test"
        logs[0].z shouldBe "t1"
        logs[0].path shouldBe "t1"
    }

    @Test
    fun `error - produces an error message`() = runTest {
        val f = started()
        f["n1"].error("This is an error")
        f.logs.single { it.level == LogLevel.ERROR }.msg shouldBe "This is an error"
    }

    @Test
    fun `status - publishes status`() = runTest {
        val f = started()
        val events = mutableListOf<KgValue>()
        f.runtime.events.on("node-status") { events += it }
        f["n1"].status(NodeStatus(fill = "green", shape = "dot", text = "connected"))
        val e = events.single() as KgObject
        e["id"] shouldBe KgString("n1")
        (e["status"] as KgObject).keys() shouldContainExactly listOf("fill", "shape", "text")
        f.runtime.comms.retained().single { it.topic.startsWith("status/") }.topic shouldBe "status/n1"
        f["n1"].status(NodeStatus.Clear)
        f.runtime.comms.retained().none { it.topic == "status/n1" } shouldBe true
    }

    @Test
    fun `observer receives node calls`() = runTest {
        val calls = mutableListOf<String>()
        val observer = object : NodeObserver {
            override fun onSend(node: NodeEnv, output: KgValue) {
                calls += "send:${node.config.id}"
            }
            override fun onReceive(node: NodeEnv, msg: KgObject) {
                calls += "receive:${node.config.id}"
            }
            override fun onStatus(node: NodeEnv, status: NodeStatus) {
                calls += "status:${status.text}"
            }
            override fun onError(node: NodeEnv, error: Any, msg: KgObject?) {
                calls += "error:$error"
            }
            override fun onLog(node: NodeEnv, level: LogLevel, message: Any) {
                calls += "log:$message"
            }
        }
        val f = fixture(observer = observer)
        f.runtime.start(flowOf(chain))
        f["n1"].receive(objOf("{}"))
        advanceUntilIdle()
        f["n1"].status(NodeStatus(text = "s"))
        f["n1"].error("e")
        f["n1"].warn("w")
        calls shouldContainExactly
            listOf("receive:n1", "send:n1", "receive:n2", "send:n2", "status:s", "error:e", "log:w")
    }

    @Test
    fun `context is created lazily and deleted on close`() = runTest {
        val f = started()
        f["n1"].context.set("a", KgNumber(1.0))
        f["n1"].context.flow.set("f", KgNumber(2.0))
        f["n1"].context.get("a") shouldBe KgNumber(1.0)
        f["n2"].context.flow.get("f") shouldBe KgNumber(2.0)
        val ctx = f["n1"].context
        f.runtime.stop()
        ctx.get("a") shouldBe KgUndefined
        ctx.flow.get("f") shouldBe KgNumber(2.0)
    }
}
