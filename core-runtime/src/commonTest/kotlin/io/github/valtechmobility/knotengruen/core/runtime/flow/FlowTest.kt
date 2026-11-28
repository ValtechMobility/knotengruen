// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.github.valtechmobility.knotengruen.core.runtime.json
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Ports of `flows/Flow_spec.js` (driven through the public runtime instead of a bare Flow object). */
class FlowTest {
    private fun KgObject.path(vararg keys: String): Any? {
        var v: io.github.valtechmobility.knotengruen.core.model.KgValue = this
        keys.forEach { v = (v as KgObject)[it] }
        return when (val r = v) {
            is KgString -> r.value
            is KgNumber -> r.value
            KgUndefined -> null
            else -> r
        }
    }

    @Test
    fun `start - instantiates an initial configuration and stops it`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"4","z":"t1","type":"test","foo":"a"}]"""
            )
        )
        listOf("1", "2", "3", "4").forEach { f.runtime.getNode(it)!!.id shouldBe it }
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        listOf("1", "2", "3").forEach { f[it].handled shouldBe 1 }
        f.runtime.stop()
        f.probe.stoppedOrder.toSet() shouldBe setOf("1", "2", "3", "4")
        assertNull(f.runtime.getNode("1"))
    }

    @Test
    fun `send - delivers to nodes on other tabs`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"t2","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t2","type":"test","wires":[]}]"""
            )
        )
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["2"].handled shouldBe 1
        f.runtime.stop()
    }

    @Test
    fun `getNode - prefers the stub tab instance of a config node with an unknown z`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("""[{"id":"4","z":"t9","type":"test","foo":"a"}]"""))
        val node = f.runtime.getNode("4")!!
        f.runtime.envOf(node)!!.getSetting("NR_NODE_PATH") shouldBe KgString("t9/4")
        f.runtime.stop()
    }

    @Test
    fun `start - instantiates config nodes in the right order`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"4","z":"t1","type":"test","foo":"5"},
                {"id":"5","z":"t1","type":"test"}]"""
            )
        )
        f.probe.created shouldContainExactly listOf("5", "4", "1", "2", "3")
        f.runtime.stop()
        f.probe.stoppedOrder.toSet() shouldBe setOf("1", "2", "3", "4", "5")
    }

    @Test
    fun `start - detects dependency loops in config nodes`() = runTest {
        // Flow.start rejects; flows/index.js start() logs the error and keeps starting the other flows
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"node1","z":"t1","type":"test","foo":"node2"},
                {"id":"node2","z":"t1","type":"test","foo":"node1"},
                {"id":"n3","x":10,"y":10,"z":"t1","type":"test","wires":[]},
                {"id":"t2","type":"tab"},{"id":"n4","x":10,"y":10,"z":"t2","type":"test","wires":[]}]"""
            )
        )
        val error = f.logs.single { it.level == LogLevel.ERROR }.msg as IllegalStateException
        error.message shouldBe "Circular config node dependency detected: node1"
        listOf("node1", "node2", "n3").forEach { assertNull(f.runtime.getNode(it)) }
        f.runtime.getNode("n4")!!.id shouldBe "n4"
        f.runtime.stop()
    }

    @Test
    fun `start - a node whose id equals its type and has no x-y is a self-referencing config node`() = runTest {
        // Verified with Node-RED 5.0.8: the `type` property references the config node itself
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"test","z":"t1","type":"test"},
                {"id":"t2","type":"tab"},{"id":"n4","x":10,"y":10,"z":"t2","type":"test","wires":[]}]"""
            )
        )
        (f.logs.single { it.level == LogLevel.ERROR }.msg as Throwable).message shouldBe
            "Circular config node dependency detected: test"
        assertNull(f.runtime.getNode("test"))
        f.runtime.getNode("n4")!!.id shouldBe "n4"
        f.runtime.stop()
    }

    @Test
    fun `start - instantiates a node with environment variable property values`() = runTest {
        val f = fixture(env = mapOf("NODE_RED_TEST_VALUE" to "a-value"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"$(NODE_RED_TEST_VALUE)","wires":[]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":{"a":"$(NODE_RED_TEST_VALUE)"},"wires":[]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":" $(NODE_RED_TEST_VALUE)","wires":[]},
                {"id":"4","x":10,"y":10,"z":"t1","type":"test","foo":"$(NODE_RED_TEST_VALUE) ","wires":[]},
                {"id":"5","x":10,"y":10,"z":"t1","type":"test","foo":"$(NODE_RED_TEST_VALUE_NONE)","wires":[]},
                {"id":"6","x":10,"y":10,"z":"t1","type":"test","foo":["$(NODE_RED_TEST_VALUE)"],"wires":[]},
                {"id":"7","x":10,"y":10,"z":"t1","type":"test","foo":"${'$'}{NODE_RED_TEST_VALUE}","wires":[]}]"""
            )
        )
        fun foo(id: String) = f[id].config["foo"]
        foo("1") shouldBe KgString("a-value")
        (foo("2") as KgObject)["a"] shouldBe KgString("a-value")
        foo("3") shouldBe KgString(" $(NODE_RED_TEST_VALUE)")
        foo("4") shouldBe KgString("$(NODE_RED_TEST_VALUE) ")
        foo("5") shouldBe KgString("$(NODE_RED_TEST_VALUE_NONE)")
        (foo("6") as io.github.valtechmobility.knotengruen.core.model.KgArray)[0] shouldBe KgString("a-value")
        foo("7") shouldBe KgString("a-value")
        f.runtime.stop()
    }

    @Test
    fun `start - ignores disabled nodes`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","d":true,"type":"test","foo":"a","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"4","z":"t1","type":"test","foo":"a"},
                {"id":"5","z":"t1","type":"test","d":true,"foo":"a"}]"""
            )
        )
        assertNull(f.runtime.getNode("2"))
        assertNull(f.runtime.getNode("5"))
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["1"].handled shouldBe 1
        f["3"].handled shouldBe 0
        f.runtime.stop()
        f.probe.stoppedOrder.toSet() shouldBe setOf("1", "3", "4")
    }

    @Test
    fun `start - does not start disabled tabs`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","disabled":true},{"id":"1","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""
            )
        )
        assertNull(f.runtime.getNode("1"))
    }

    @Test
    fun `start - logs constructor errors and skips the node`() = runTest {
        val f = fixture(
            extraTypes = listOf(
                io.github.valtechmobility.knotengruen.core.model.NodeType("broken", "test/broken") {
                    throw IllegalStateException("ctor")
                }
            )
        )
        f.runtime.start(
            flowOf("""[{"id":"t1","type":"tab"},{"id":"b","x":1,"y":1,"z":"t1","type":"broken","wires":[]}]""")
        )
        assertNull(f.runtime.getNode("b"))
        assertTrue(f.logs.any { it.level == LogLevel.ERROR && it.id == "b" })
    }

    @Test
    fun `stop - stops all nodes`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"testAsync","closeDelay":50,"foo":"a","wires":[]}]"""
            )
        )
        f.runtime.stop()
        f.probe.stoppedOrder.toSet() shouldBe setOf("1", "2", "3")
    }

    @Test
    fun `stop - stops config nodes last`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"c1","z":"t1","type":"test"},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]},
                {"id":"c2","z":"t1","type":"test"},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"c3","z":"t1","type":"test"}]"""
            )
        )
        f.probe.stoppedOrder shouldBe emptyList()
        f.runtime.stop()
        f.probe.stoppedOrder shouldContainExactly listOf("1", "2", "3", "c1", "c2", "c3")
    }

    @Test
    fun `stop - Times out a node that fails to close`() = runTest {
        val f = fixture(settings = """{"nodeCloseTimeout":50}""")
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"testAsync","closeDelay":80,"foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]}]"""
            )
        )
        f.runtime.stop()
        // Deviation: the timed-out close is cancelled instead of finishing in the background
        f.probe.stoppedOrder.toSet() shouldBe setOf("2", "3")
        val err = f.logs.single { it.level == LogLevel.ERROR }
        err.id shouldBe "1"
        err.msg shouldBe "Error stopping node: Close timed out"
    }

    @Test
    fun `getNode - gets a node known to the flow`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]}]"""
            )
        )
        assertSame(f["1"], f.runtime.getNode("1"))
        assertSame(f["1"], f.runtime.red.getNode("1"))
    }

    @Test
    fun `getNode - passes to parent if node not known locally`() = runTest {
        // a node in a tab sending to a global config node id resolves it through the global flow
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[["g"]]},{"id":"g","type":"test"}]"""
            )
        )
        f["1"].receive(objOf("{}"))
        advanceUntilIdle()
        f["g"].handled shouldBe 1
        assertSame(f["g"], f.runtime.getNode("g"))
    }

    @Test
    fun `handleStatus - passes a status event to the adjacent status node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"status","foo":"a","wires":[]},
                {"id":"sn2","x":10,"y":10,"z":"t1","type":"status","foo":"a","wires":[]}]"""
            )
        )
        f["1"].status(io.github.valtechmobility.knotengruen.core.model.NodeStatus(text = "my-status"))
        advanceUntilIdle()
        listOf("sn", "sn2").forEach { id ->
            f[id].handled shouldBe 1
            val m = f[id].messages[0]
            m.path("status", "text") shouldBe "my-status"
            m.path("status", "source", "id") shouldBe "1"
            m.path("status", "source", "type") shouldBe "test"
            m.path("status", "source", "name") shouldBe "a"
        }
        f.runtime.stop()
    }

    @Test
    fun `handleStatus - passes a status event to the adjacent scoped status node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"status","scope":["2"],"foo":"a","wires":[]},
                {"id":"sn2","x":10,"y":10,"z":"t1","type":"status","scope":["1"],"foo":"a","wires":[]}]"""
            )
        )
        f["1"].status(io.github.valtechmobility.knotengruen.core.model.NodeStatus(text = "my-status"))
        advanceUntilIdle()
        f["sn"].handled shouldBe 0
        f["sn2"].handled shouldBe 1
        f["sn2"].messages[0].path("status", "source", "id") shouldBe "1"
    }

    @Test
    fun `handleStatus - passes a status event to the group scoped status node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"g1","type":"group","g":"g3","z":"t1"},{"id":"g2","type":"group","z":"t1"},{"id":"g3","type":"group","z":"t1"},
                {"id":"1","x":10,"y":10,"z":"t1","g":"g1","type":"test","name":"a","wires":[["2"]]},
                {"id":"sn","x":10,"y":10,"z":"t1","g":"g1","type":"status","scope":"group","wires":[]},
                {"id":"sn2","x":10,"y":10,"z":"t1","g":"g2","type":"status","scope":"group","wires":[]},
                {"id":"sn3","x":10,"y":10,"z":"t1","g":"g3","type":"status","scope":"group","wires":[]},
                {"id":"sn4","x":10,"y":10,"z":"t1","g":"g2","type":"status","wires":[]}]"""
            )
        )
        f["1"].status(io.github.valtechmobility.knotengruen.core.model.NodeStatus(text = "my-status"))
        advanceUntilIdle()
        f["sn"].handled shouldBe 1
        f["sn2"].handled shouldBe 0
        f["sn3"].handled shouldBe 1
        f["sn4"].handled shouldBe 1
    }

    @Test
    fun `handleStatus - status nodes drop directly wired nodes from their scope`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":1,"y":1,"z":"t1","type":"test","wires":[]},
                {"id":"sn","x":1,"y":1,"z":"t1","type":"status","scope":["1"],"wires":[["1"]]}]"""
            )
        )
        f["1"].status(io.github.valtechmobility.knotengruen.core.model.NodeStatus(text = "x"))
        advanceUntilIdle()
        f["sn"].handled shouldBe 0
    }

    @Test
    fun `handleError - passes an error event to the adjacent catch node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"catch","foo":"a","wires":[]},
                {"id":"sn2","x":10,"y":10,"z":"t1","type":"catch","foo":"a","wires":[]},
                {"id":"sn3","x":10,"y":10,"z":"t1","type":"catch","uncaught":true,"wires":[]}]"""
            )
        )
        f["1"].error("my-error", objOf("""{"a":"foo"}"""))
        advanceUntilIdle()
        listOf("sn", "sn2").forEach { id ->
            f[id].handled shouldBe 1
            val m = f[id].messages[0]
            m.path("a") shouldBe "foo"
            m.path("error", "message") shouldBe "my-error"
            m.path("error", "source", "id") shouldBe "1"
            m.path("error", "source", "type") shouldBe "test"
            m.path("error", "source", "name") shouldBe "a"
            m.path("error", "source", "count") shouldBe 1.0
        }
        f["sn3"].handled shouldBe 0
        assertTrue(f.logs.none { it.level == LogLevel.ERROR })
    }

    @Test
    fun `handleError - passes an error event to the adjacent scoped catch node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"catch","scope":["2"],"foo":"a","wires":[]},
                {"id":"sn2","x":10,"y":10,"z":"t1","type":"catch","scope":["1"],"foo":"a","wires":[]},
                {"id":"sn3","x":10,"y":10,"z":"t1","type":"catch","uncaught":true,"wires":[]},
                {"id":"sn4","x":10,"y":10,"z":"t1","type":"catch","uncaught":true,"wires":[]}]"""
            )
        )
        f["1"].error("my-error", objOf("""{"a":"foo"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 0
        f["sn2"].handled shouldBe 1
        f["sn3"].handled shouldBe 0
        f["sn4"].handled shouldBe 0
        f["3"].error("my-error-2", objOf("""{"a":"foo-2"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 0
        f["sn2"].handled shouldBe 1
        f["sn3"].handled shouldBe 1
        f["sn4"].handled shouldBe 1
        f["sn3"].messages[0].path("error", "message") shouldBe "my-error-2"
        f["sn3"].messages[0].path("error", "source", "id") shouldBe "3"
    }

    @Test
    fun `handleError - passes an error event to the group scoped catch node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"g1","type":"group","g":"g3","z":"t1"},{"id":"g2","type":"group","z":"t1"},{"id":"g3","type":"group","z":"t1"},
                {"id":"1","x":10,"y":10,"z":"t1","g":"g1","type":"test","name":"a","wires":[["2"]]},
                {"id":"sn","x":10,"y":10,"z":"t1","g":"g1","type":"catch","scope":"group","wires":[]},
                {"id":"sn2","x":10,"y":10,"z":"t1","g":"g2","type":"catch","scope":"group","wires":[]},
                {"id":"sn3","x":10,"y":10,"z":"t1","g":"g3","type":"catch","scope":"group","wires":[]},
                {"id":"sn4","x":10,"y":10,"z":"t1","g":"g2","type":"catch","wires":[]}]"""
            )
        )
        f["1"].error("my-error", objOf("""{"a":"foo"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 1
        f["sn2"].handled shouldBe 0
        f["sn3"].handled shouldBe 1
        f["sn4"].handled shouldBe 1
    }

    @Test
    fun `handleError - group catch-all ignores handled errors regardless of catch node order`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"g1","type":"group","z":"t1"},{"id":"g2","type":"group","z":"t1"},
                {"id":"1","x":10,"y":10,"z":"t1","g":"g1","type":"test","name":"a","wires":[]},
                {"id":"3","x":10,"y":10,"z":"t1","g":"g1","type":"test","name":"c","wires":[]},
                {"id":"c1-scoped","x":10,"y":10,"z":"t1","g":"g1","type":"catch","scope":["1"],"wires":[]},
                {"id":"c1-all","x":10,"y":10,"z":"t1","g":"g1","type":"catch","scope":"group","uncaught":true,"wires":[]},
                {"id":"2","x":10,"y":10,"z":"t1","g":"g2","type":"test","name":"b","wires":[]},
                {"id":"c2-all","x":10,"y":10,"z":"t1","g":"g2","type":"catch","scope":"group","uncaught":true,"wires":[]},
                {"id":"c2-scoped","x":10,"y":10,"z":"t1","g":"g2","type":"catch","scope":["2"],"wires":[]}]"""
            )
        )
        f["1"].error("my-error", objOf("""{"a":"foo"}"""))
        f["2"].error("my-error", objOf("""{"a":"foo"}"""))
        advanceUntilIdle()
        f["c1-scoped"].handled shouldBe 1
        f["c2-scoped"].handled shouldBe 1
        f["c1-all"].handled shouldBe 0
        f["c2-all"].handled shouldBe 0
        f["3"].error("unhandled-error", objOf("""{"a":"bar"}"""))
        advanceUntilIdle()
        f["c1-all"].handled shouldBe 1
        f["c1-scoped"].handled shouldBe 1
    }

    @Test
    fun `handleError - moves any existing error object sideways`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"catch","foo":"a","wires":[]}]"""
            )
        )
        f["1"].error("my-error", objOf("""{"a":"foo","error":"existing"}"""))
        advanceUntilIdle()
        val m = f["sn"].messages[0]
        m.path("_error") shouldBe "existing"
        m.path("error", "message") shouldBe "my-error"
        m.path("error", "source", "name") shouldBe "a"
    }

    @Test
    fun `handleError - prevents an error looping more than 10 times`() = runTest {
        val f = fixture()
        // catch node wired back into the failing node
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":1,"y":1,"z":"t1","type":"testError","wires":[]},
                {"id":"c","x":1,"y":1,"z":"t1","type":"catch","wires":[["1"]]}]"""
            )
        )
        f["1"].receive(objOf("{}"))
        advanceUntilIdle()
        f["1"].handled shouldBe 10
        f["c"].handled shouldBe 9
        f["c"].messages.last().path("error", "source", "count") shouldBe 9.0
        val warn = f.logs.single { it.level == LogLevel.WARN }
        warn.msg shouldBe "Message exceeded maximum number of catches"
        f.logs.single { it.level == LogLevel.ERROR }.msg shouldBe "test error"
    }

    @Test
    fun `handleError - reports error code and stack for exceptions`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":1,"y":1,"z":"t1","type":"testThrow","wires":[]},
                {"id":"c","x":1,"y":1,"z":"t1","type":"catch","wires":[]}]"""
            )
        )
        f["1"].receive(objOf("{}"))
        advanceUntilIdle()
        val err = f["c"].messages[0]["error"] as KgObject
        err.path("message") shouldBe "Error: thrown"
        (err.path("stack") as String) shouldStartWith "Error: thrown"
    }

    @Test
    fun `handleError - copies the code of a CodedException into msg error code`() = runTest {
        val f = fixture(
            extraTypes = listOf(
                io.github.valtechmobility.knotengruen.core.model.NodeType("coded", "test/coded") { env ->
                    object : io.github.valtechmobility.knotengruen.core.model.KgNode(env) {
                        override suspend fun onInput(
                            msg: KgObject,
                            send: io.github.valtechmobility.knotengruen.core.model.Send,
                            done: io.github.valtechmobility.knotengruen.core.model.Done,
                        ) {
                            red.util.evaluateNodeProperty(KgString("12"), "bin", this, msg)
                        }
                    }
                }
            )
        )
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":1,"y":1,"z":"t1","type":"coded","wires":[]},
                {"id":"c","x":1,"y":1,"z":"t1","type":"catch","wires":[]}]"""
            )
        )
        f.runtime.getNode("1")!!.receive(objOf("{}"))
        advanceUntilIdle()
        val err = f["c"].messages[0]["error"] as KgObject
        err.path("code") shouldBe "INVALID_BUFFER_DATA"
        err.path("message") shouldBe "Error: Not string or array"
    }

    @Test
    fun `handleError - copies name, code and cause of a JsError into msg error`() = runTest {
        val cause = objOf("""{"errno":-111,"code":"ECONNREFUSED","syscall":"connect"}""")
        val f = fixture(
            extraTypes = listOf(
                io.github.valtechmobility.knotengruen.core.model.NodeType("failing", "test/failing") { env ->
                    object : io.github.valtechmobility.knotengruen.core.model.KgNode(env) {
                        override suspend fun onInput(
                            msg: KgObject,
                            send: io.github.valtechmobility.knotengruen.core.model.Send,
                            done: io.github.valtechmobility.knotengruen.core.model.Done,
                        ) {
                            error(
                                io.github.valtechmobility.knotengruen.core.model.JsError(
                                    "connect ECONNREFUSED",
                                    "RequestError",
                                    "ECONNREFUSED",
                                    cause
                                ),
                                msg
                            )
                        }
                    }
                }
            )
        )
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":1,"y":1,"z":"t1","type":"failing","wires":[]},
                {"id":"c","x":1,"y":1,"z":"t1","type":"catch","wires":[]}]"""
            )
        )
        f.runtime.getNode("1")!!.receive(objOf("{}"))
        advanceUntilIdle()
        val err = f["c"].messages[0]["error"] as KgObject
        err.path("message") shouldBe "RequestError: connect ECONNREFUSED"
        err.path("code") shouldBe "ECONNREFUSED"
        KgJson.stringify(err["cause"]) shouldBe KgJson.stringify(cause)
        (err["cause"] === cause) shouldBe false // cloned like the message
    }

    @Test
    fun `handleComplete - passes a complete event to the adjacent Complete node`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"testDone","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"testDone","foo":"a","wires":[]},
                {"id":"cn","x":10,"y":10,"z":"t1","type":"complete","scope":["1","3"],"foo":"a","wires":[]}]"""
            )
        )
        f["1"].receive(objOf("""{"payload":"hello world"}"""))
        advanceUntilIdle()
        f["cn"].handled shouldBe 2
        f["cn"].messages[0].path("handled") shouldBe 1.0
        f["cn"].messages[1].path("handled") shouldBe 2.0
        f["cn"].messages[0].path("complete", "source", "id") shouldBe "1"
        f["cn"].messages[1].path("complete", "source", "id") shouldBe "3"
        f["cn"].messages[0].path("payload") shouldBe "hello world"
    }

    @Test
    fun `handleComplete - done with an error goes to catch, not complete`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":1,"y":1,"z":"t1","type":"testDoneError","wires":[]},
                {"id":"cn","x":1,"y":1,"z":"t1","type":"complete","scope":["1"],"wires":[]},
                {"id":"c","x":1,"y":1,"z":"t1","type":"catch","wires":[]}]"""
            )
        )
        f["1"].receive(objOf("{}"))
        advanceUntilIdle()
        f["cn"].handled shouldBe 0
        f["c"].messages[0].path("error", "message") shouldBe "boom"
    }

    @Test
    fun `send - sends a message - no cloning`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["3"]]}]"""
            )
        )
        val msg = objOf("""{"payload":"hello world"}""")
        f["1"].receive(msg)
        advanceUntilIdle()
        assertSame(msg, f["2"].messages[0])
    }

    @Test
    fun `send - sends a message - cloning`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2","3"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"testDone","wires":[]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"testDone","wires":[]}]"""
            )
        )
        val msg = objOf("""{"payload":"hello world"}""")
        f["1"].receive(msg)
        advanceUntilIdle()
        assertSame(msg, f["2"].messages[0])
        val clone = f["3"].messages[0]
        assertTrue(clone !== msg)
        clone["_msgid"] shouldBe msg["_msgid"]
        clone.path("payload") shouldBe "hello world"
    }

    @Test
    fun `send - sends multiple messages`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[["2"],["3"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"testDone","wires":[]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"testDone","wires":[]}]"""
            )
        )
        val m1 = objOf("""{"payload":"one"}""")
        val m2 = objOf("""{"payload":"two"}""")
        val m3 = objOf("""{"payload":"three"}""")
        (f["1"].nodeEnv).send(
            json("[]").also { a ->
                a as io.github.valtechmobility.knotengruen.core.model.KgArray
                a.items += io.github.valtechmobility.knotengruen.core.model.KgArray(mutableListOf(m1, m2))
                a.items += m3
            }
        )
        advanceUntilIdle()
        f["2"].messages.map { it.path("payload") } shouldContainExactly listOf("one", "two")
        f["3"].messages.map { it.path("payload") } shouldContainExactly listOf("three")
        assertSame(m1, f["2"].messages[0])
        // all id-less messages share the first generated id
        f["2"].messages[1]["_msgid"] shouldBe f["2"].messages[0]["_msgid"]
        f["3"].messages[0]["_msgid"] shouldBe f["2"].messages[0]["_msgid"]
    }

    @Test
    fun `env - can instantiate a node with environment variable property values of group and tab`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","label":"T1","env":[{"name":"V0","value":"t1v0","type":"str"},{"name":"V1","value":"t1v1","type":"str"},{"name":"V2","value":"t1v2","type":"str"}]},
                {"id":"g1","type":"group","name":"G1","z":"t1","env":[{"name":"V0","value":"g1v0","type":"str"},{"name":"V1","value":"g1v1","type":"str"}]},
                {"id":"g2","type":"group","name":"G2","z":"t1","g":"g1","env":[{"name":"V0","value":"g2v0","type":"str"}]},
                {"id":"1","x":10,"y":10,"z":"t1","g":"g2","type":"test","foo":"${'$'}{V0}","bar":"${'$'}{V1}","baz":"${'$'}{V2}","wires":[]},
                {"id":"2","x":10,"y":10,"z":"t1","g":"g1","type":"test","foo":"${'$'}{V0}","bar":"${'$'}{V1}","baz":"${'$'}{V2}","wires":[]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"${'$'}{V0}","bar":"${'$'}{V1}","baz":"${'$'}{V2}","wires":[]}]"""
            )
        )
        fun props(id: String) = listOf("foo", "bar", "baz").map { (f[id].config[it] as KgString).value }
        props("1") shouldContainExactly listOf("g2v0", "g1v1", "t1v2")
        props("2") shouldContainExactly listOf("g1v0", "g1v1", "t1v2")
        props("3") shouldContainExactly listOf("t1v0", "t1v1", "t1v2")
        val env = f["1"].nodeEnv
        env.getSetting("NR_GROUP_NAME") shouldBe KgString("G2")
        env.getSetting("NR_GROUP_ID") shouldBe KgString("g2")
        env.getSetting("NR_FLOW_NAME") shouldBe KgString("T1")
        env.getSetting("NR_FLOW_ID") shouldBe KgString("t1")
        env.getSetting("NR_NODE_ID") shouldBe KgString("1")
        env.getSetting("NR_NODE_PATH") shouldBe KgString("t1/1")
        env.getSetting("NR_NODE_NAME") shouldBe KgUndefined
    }

    @Test
    fun `env - can access environment variable property using $parent`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","env":[{"name":"V0","value":"t1v0","type":"str"},{"name":"V1","value":"t1v1","type":"str"}]},
                {"id":"g1","type":"group","z":"t1","env":[{"name":"V0","value":"g1v0","type":"str"},{"name":"V1","value":"g1v1","type":"str"}]},
                {"id":"1","x":10,"y":10,"z":"t1","g":"g1","type":"test","foo":"${'$'}{${'$'}parent.V0}","bar":"${'$'}{${'$'}parent.V1}","wires":[]}]"""
            )
        )
        f["1"].config["foo"] shouldBe KgString("t1v0")
        f["1"].config["bar"] shouldBe KgString("t1v1")
    }

    @Test
    fun `env - global flow can access global-config defined environment variables`() = runTest {
        val f = fixture(env = mapOf("PROC" to "p"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"gc","type":"global-config","env":[{"name":"GLOBAL","value":"gv","type":"str"},{"name":"N","value":"5","type":"num"},{"name":"B","value":"true","type":"bool"},{"name":"J","value":"{\"a\":1}","type":"json"},{"name":"E","value":"PROC","type":"env"},{"name":"C","value":"","type":"cred"}]},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"${'$'}{GLOBAL}","wires":[]}]"""
            ),
            objOf("""{"gc":{"map":{"C":"secret"}}}""")
        )
        f["1"].config["foo"] shouldBe KgString("gv")
        val env = f["1"].nodeEnv
        env.getSetting("N") shouldBe KgNumber(5.0)
        env.getSetting("B") shouldBe io.github.valtechmobility.knotengruen.core.model.KgBool(true)
        (env.getSetting("J") as KgObject)["a"] shouldBe KgNumber(1.0)
        env.getSetting("E") shouldBe KgString("p")
        env.getSetting("C") shouldBe KgString("secret")
        env.getSetting("PROC") shouldBe KgString("p")
        env.getSetting("UNKNOWN") shouldBe KgUndefined
    }

    @Test
    fun `env - jsonata env values report unsupported`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("""[{"id":"t1","type":"tab","env":[{"name":"J","value":"1+1","type":"jsonata"}]}]"""))
        f.logs.single { it.level == LogLevel.ERROR }.msg shouldBe
            "Error evaluating env property 'J': Error: unsupported: jsonata"
    }

    @Test
    fun `source name - a truthy configured name by default, the node's nodeName where it overrides it`() = runTest {
        // Node-RED: the base Node sets this.name only for a truthy n.name; debug, delay and template assign
        // this.name = n.name, so their sources (and NR_NODE_NAME) keep an empty or non-string name
        val keepsName = NodeType("keepsName", "test/keepsName") { env ->
            object : KgNode(env) {
                override val nodeName: KgValue get() = config["name"]
            }
        }
        val f = fixture(extraTypes = listOf(keepsName))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"e","x":10,"y":10,"z":"t1","type":"test","name":"","wires":[]},
                {"id":"n","x":10,"y":10,"z":"t1","type":"test","name":7,"wires":[]},
                {"id":"z","x":10,"y":10,"z":"t1","type":"test","name":0,"wires":[]},
                {"id":"k","x":10,"y":10,"z":"t1","type":"keepsName","name":"","wires":[]},
                {"id":"m","x":10,"y":10,"z":"t1","type":"keepsName","wires":[]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"status","wires":[]}]"""
            )
        )
        val ids = listOf("e", "n", "z", "k", "m")
        ids.forEach { f.runtime.getNode(it)!!.status(NodeStatus(text = it)) }
        advanceUntilIdle()
        val sources = f["sn"].messages.map { (it["status"] as KgObject)["source"] as KgObject }
        sources.map { it["id"] } shouldBe ids.map { KgString(it) }
        val expected = listOf(KgUndefined, KgNumber(7.0), KgUndefined, KgString(""), KgUndefined)
        sources.map { it["name"] } shouldBe expected
        ids.map { id ->
            val node = f.runtime.getNode(id)!!
            f.runtime.envOf(node)!!.getSetting("NR_NODE_NAME")
        } shouldBe expected
        f.runtime.stop()
    }

    @Test
    fun `source name - NR_NODE_NAME read while the node is constructed is the base Node's truthy name`() = runTest {
        // Node-RED's createNode sets a truthy name before the constructor body runs; this.name = n.name comes later
        val seen = mutableListOf<KgValue>()
        val readsName = NodeType("readsName", "test/readsName") { env ->
            seen += env.getSetting("NR_NODE_NAME")
            object : KgNode(env) {
                override val nodeName: KgValue get() = config["name"]
            }
        }
        val f = fixture(extraTypes = listOf(readsName))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"e","x":10,"y":10,"z":"t1","type":"readsName","name":"","wires":[]},
                {"id":"a","x":10,"y":10,"z":"t1","type":"readsName","name":"a","wires":[]}]"""
            )
        )
        seen shouldBe listOf(KgUndefined, KgString("a"))
        f.runtime.stop()
    }

    @Test
    fun `source name - log records carry a truthy name only, as a string`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"n","x":10,"y":10,"z":"t1","type":"test","name":7,"wires":[]},
                {"id":"z","x":10,"y":10,"z":"t1","type":"test","name":0,"wires":[]}]"""
            )
        )
        f.runtime.getNode("n")!!.warn("w")
        f.runtime.getNode("z")!!.warn("w")
        f.logs.filter { it.level == LogLevel.WARN }.map { it.name } shouldBe listOf("7", null)
        f.runtime.stop()
    }
}
