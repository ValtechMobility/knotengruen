// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeFixture
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * Ports of `flows/Subflow_spec.js` (driven through the runtime; `flow.*` calls go to the internal tab flow).
 * The JS specs use string wire ports (`wires:["2"]`, iterated per character); they are written as arrays here.
 */
class SubflowTest {
    private val RuntimeFixture.current: Set<String> get() = probe.nodes.keys - probe.stoppedOrder.toSet()

    private fun KgObject.str(vararg keys: String): String? {
        var v: KgValue = this
        keys.forEach { v = (v as KgObject)[it] }
        return (v as? KgString)?.value
    }

    @Test
    fun `start - instantiates a subflow and stops it`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"],["4"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"4","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-2","port":0}]},{"wires":[{"id":"sf1","port":0}]}]},
                {"id":"sf1-1","type":"test","z":"sf1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"test","z":"sf1","foo":"sf1-cn","x":166,"y":99,"wires":[[]]},
                {"id":"sf1-cn","type":"test","z":"sf1"}]"""
            )
        )
        val flow = f.runtime.activeFlow("t1")!!
        flow.activeNodes.keys shouldContainExactlyInAnyOrder listOf("1", "2", "3", "4")
        listOf("1", "2", "3", "4").forEach { flow.getNode(it)!!.id shouldBe it }
        f.current shouldContainExactlyInAnyOrder listOf("1", "3", "4", "2-sf1-1", "2-sf1-2", "2-sf1-cn")
        // config node references inside the subflow are remapped to the instance's copy
        f["2-sf1-2"].config["foo"] shouldBe KgString("2-sf1-cn")
        listOf("1", "3", "4").forEach { f[it].handled shouldBe 0 }

        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()

        f["1"].handled shouldBe 1
        f["2-sf1-1"].handled shouldBe 1
        f["2-sf1-2"].handled shouldBe 1
        f["3"].handled shouldBe 1
        f["4"].handled shouldBe 1

        f.runtime.stop()
        f.current.size shouldBe 0
        f.probe.stoppedOrder.size shouldBe 6
    }

    @Test
    fun `start - instantiates a subflow inside a subflow and stops it`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"],["4"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"4","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 1","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-2","port":0}]}]},
                {"id":"sf2","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[]}],"out":[{"wires":[{"id":"sf2","port":0}]}]},
                {"id":"sf1-1","type":"test","z":"sf1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"subflow:sf2","z":"sf1","x":166,"y":99,"wires":[[]]}]"""
            )
        )
        f["1"].handled shouldBe 0
        f["3"].handled shouldBe 0
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["1"].handled shouldBe 1
        f["3"].handled shouldBe 1
        f.runtime.stop()
        f.current.size shouldBe 0
    }

    @Test
    fun `start - rewires a subflow node on update-start`() = runTest {
        val f = fixture()
        val raw = """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[%s]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"4","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-2","port":0}]}]},
                {"id":"sf1-1","type":"test1","z":"sf1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"test2","z":"sf1","x":166,"y":99,"wires":[[]]}]"""
        f.runtime.start(flowOf(raw.replace("%s", "[\"3\"]")))
        f.runtime.activeFlow("t1")!!.activeNodes.size shouldBe 4
        listOf("1", "3", "4").forEach { f[it].handled shouldBe 0 }

        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["1"].handled shouldBe 1
        f["3"].handled shouldBe 1
        f["4"].handled shouldBe 0

        val created = f.probe.created.size
        f.runtime.setFlows(flowOf(raw.replace("%s", "[\"4\"]")), type = DeployType.NODES)
        f.probe.created.size shouldBe created // nothing was restarted, the instance was rewired
        f["1"].receive(objOf("""{"payload":"test2"}"""))
        advanceUntilIdle()
        f["1"].handled shouldBe 2
        f["3"].handled shouldBe 1
        f["4"].handled shouldBe 1
        f.runtime.stop()
    }

    @Test
    fun `stop - stops subflow instance nodes`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-1","port":0}]}]},
                {"id":"sf1-1","type":"test","z":"sf1","x":166,"y":99,"wires":[[]]}]"""
            )
        )
        val flow = f.runtime.activeFlow("t1")!!
        flow.activeNodes.size shouldBe 3
        f.probe.stoppedOrder.size shouldBe 0
        flow.stop(listOf("2"), emptySet())
        f.current shouldContainExactlyInAnyOrder listOf("1", "3")
        f.probe.stoppedOrder shouldBe listOf("2-sf1-1")
        f.runtime.stop()
    }

    @Test
    fun `stop - releases the subflow-status node job`() = runTest {
        val f = fixture()
        val flows = flowOf(subflowStatusFlow("""[{"id":"sf1-1","port":0}]"""))
        f.runtime.start(flows)
        advanceUntilIdle()
        val running = f.runtime.job.children.count()
        repeat(3) { f.runtime.setFlows(flows) }
        advanceUntilIdle()
        f.runtime.job.children.count() shouldBe running
        f.runtime.stop()
        advanceUntilIdle()
        f.runtime.job.children.count() shouldBe 0
    }

    private val statusSubflow = """{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-1","port":0}]}]},
                {"id":"sf1-1","type":"testStatus","name":"test-status-node","z":"sf1","x":166,"y":99,"wires":[[]]}"""

    @Test
    fun `handleStatus - passes a status event to the subflow's parent tab status node - all scope`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf("""[$statusSubflow,{"id":"sn","x":10,"y":10,"z":"t1","type":"status","foo":"a","wires":[]}]""")
        )
        f.runtime.activeFlow("t1")!!.activeNodes.getValue("1").receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 1
        val statusMessage = f["sn"].messages[0]
        statusMessage.str("status", "text") shouldBe "test status"
        statusMessage.str("status", "source", "type") shouldBe "testStatus"
        statusMessage.str("status", "source", "name") shouldBe "test-status-node"
        f.runtime.stop()
    }

    @Test
    fun `handleStatus - passes a status event to the subflow's parent tab status node - targetted scope`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf("""[$statusSubflow,{"id":"sn","x":10,"y":10,"z":"t1","type":"status","scope":["2"],"wires":[]}]""")
        )
        f.runtime.activeFlow("t1")!!.activeNodes.getValue("1").receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 1
        val statusMessage = f["sn"].messages[0]
        statusMessage.str("status", "text") shouldBe "test status"
        statusMessage.str("status", "source", "type") shouldBe "testStatus"
        statusMessage.str("status", "source", "name") shouldBe "test-status-node"
        f.runtime.stop()
    }

    private fun subflowStatusFlow(statusWires: String, internalType: String = "test") = """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-1","port":0}]}],
                    "status":{"wires":$statusWires}},
                {"id":"sf1-1","type":"$internalType","name":"test","z":"sf1","x":166,"y":99,"wires":[[]]},
                {"id":"sn","x":10,"y":10,"z":"t1","type":"status","foo":"a","wires":[]}]"""

    private suspend fun kotlinx.coroutines.test.TestScope.statusFor(
        input: String,
        statusWires: String = """[{"id":"sf1-1","port":0}]""",
    ): KgObject {
        val f = fixture()
        f.runtime.start(flowOf(subflowStatusFlow(statusWires)))
        f.runtime.activeFlow("t1")!!.activeNodes.getValue("1").receive(objOf(input))
        advanceUntilIdle()
        f["sn"].handled shouldBe 1
        val msg = f["sn"].messages[0]
        f.runtime.stop()
        return msg
    }

    @Test
    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    fun `status node - emits a status event when a message is passed to a subflow-status node - msg payload as string`() =
        runTest {
            val statusMessage = statusFor("""{"payload":"test-payload"}""")
            statusMessage.str("status", "text") shouldBe "test-payload"
            statusMessage.str("status", "source", "id") shouldBe "2"
            statusMessage.str("status", "source", "type") shouldBe "subflow:sf1"
        }

    @Test
    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    fun `status node - emits a status event when a message is passed to a subflow-status node - msg payload as status obj`() =
        runTest {
            val statusMessage = statusFor("""{"payload":{"text":"payload-obj"}}""")
            statusMessage.str("status", "text") shouldBe "payload-obj"
            statusMessage.str("status", "source", "id") shouldBe "2"
            statusMessage.str("status", "source", "type") shouldBe "subflow:sf1"
        }

    @Test
    fun `status node - emits a status event when a message is passed to a subflow-status node - msg status`() =
        runTest {
            val statusMessage = statusFor("""{"status":{"text":"status-obj"}}""")
            statusMessage.str("status", "text") shouldBe "status-obj"
            statusMessage.str("status", "source", "id") shouldBe "2"
            statusMessage.str("status", "source", "type") shouldBe "subflow:sf1"
        }

    @Test
    fun `status node - does not emit a regular status event if it contains a subflow-status node`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(subflowStatusFlow("[]", internalType = "testStatus")))
        f.runtime.activeFlow("t1")!!.activeNodes.getValue("1").receive(objOf("""{"payload":"test-payload"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 0
        f.runtime.stop()
    }

    @Test
    fun `status node - maps other payloads, common keys and the status wire of the instance input`() = runTest {
        statusFor("""{"payload":5}""").str("status", "text") shouldBe "5"
        statusFor("""{"payload":{"a":1}}""").str("status", "text") shouldBe "{ a: 1 }"
        statusFor("""{"payload":{"a":"012345678901234567890123456789"}}""").str("status", "text") shouldBe
            "{ a: '01234567890123456789012345..."
        statusFor("""{"payload":{}}""").str("status", "text") shouldBe null
        statusFor("""{"status":{"text":"common.status.ok"}}""").str("status", "text") shouldBe
            "node-red:common.status.ok"
        statusFor(
            """{"payload":"direct"}""",
            statusWires = """[{"id":"sf1","port":0}]"""
        ).str("status", "text") shouldBe
            "direct"
    }

    private val errorSubflow = """{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","name":"a","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                    "in":[{"wires":[{"id":"sf1-1"}]}],"out":[{"wires":[{"id":"sf1-1","port":0}]}]},
                {"id":"sf1-1","name":"test-error-node","type":"testError","z":"sf1","x":166,"y":99,"wires":[[]]}"""

    @Test
    fun `handleError - passes an error event to the subflow's parent tab catch node - all scope`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf("""[$errorSubflow,{"id":"sn","x":10,"y":10,"z":"t1","type":"catch","foo":"a","wires":[]}]""")
        )
        f.runtime.activeFlow("t1")!!.activeNodes.getValue("1").receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["sn"].handled shouldBe 1
        val m = f["sn"].messages[0]
        m.str("error", "message") shouldBe "test error"
        m.str("error", "source", "type") shouldBe "testError"
        m.str("error", "source", "name") shouldBe "test-error-node"
        f.runtime.stop()
    }

    @Test
    fun `handleError - passes an error event to the subflow's parent tab catch node - targetted scope`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf("""[$errorSubflow,{"id":"sn","x":10,"y":10,"z":"t1","type":"catch","scope":["2"],"wires":[]}]""")
        )
        f.runtime.activeFlow("t1")!!.activeNodes.getValue("1").receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f.logs.none { it.level == io.github.valtechmobility.knotengruen.core.model.LogLevel.ERROR } shouldBe true
        f["sn"].handled shouldBe 1
        val m = f["sn"].messages[0]
        m.str("error", "message") shouldBe "test error"
        m.str("error", "source", "type") shouldBe "testError"
        m.str("error", "source", "name") shouldBe "test-error-node"
        f.runtime.stop()
    }

    @Test
    fun `env var - can access process env var`() = runTest {
        val f = fixture(env = mapOf("__KEY__" to "__VAL__"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"t1.1","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"t1.3","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                 "in":[ {"wires":[{"id":"sf1-1"}]} ],
                 "out":[ {"wires":[{"id":"sf1-2","port":0}]} ]},
                {"id":"sf1-1","type":"test","z":"sf1","foo":"sf1.1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"testEnv","z":"sf1","foo":"sf1-cn","x":166,"y":99,"wires":[[]]}]"""
            )
        )
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["3"].messages.last().str("payload") shouldBe "__VAL__"
        f.runtime.stop()
    }

    @Test
    fun `env var - can access subflow env var`() = runTest {
        val f = fixture(env = mapOf("__KEY__" to "__VAL0__"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"t1.1","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"t1.3","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"","env":[{"name":"__KEY__","value":"__VAL1__","type":"str"}],
                    "in":[ {"wires":[{"id":"sf1-1"}]} ],
                    "out":[ {"wires":[{"id":"sf1-2","port":0}]} ]},
                {"id":"sf1-1","type":"test","z":"sf1","foo":"sf1.1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"testEnv","z":"sf1","foo":"sf1.2","x":166,"y":99,"wires":[[]]}]"""
            )
        )
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["3"].messages.last().str("payload") shouldBe "__VAL1__"
        f.runtime.stop()
    }

    @Test
    fun `env var - can access nested subflow env var`() = runTest {
        val f = fixture(env = mapOf("__KEY__" to "__VAL0__"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","env":[{"name":"__KEY1__","value":"t1","type":"str"}]},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"t1.1","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"t1.3","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 1","info":"",
                    "env":[{"name":"__KEY2__","value":"sf1","type":"str"}],
                    "in":[{"wires":[{"id":"sf1-1"}]}],
                    "out":[{"wires":[{"id":"sf1-2","port":0}]}]},
                {"id":"sf2","type":"subflow","name":"Subflow 2","info":"",
                    "env":[{"name":"__KEY3__","value":"sf2","type":"str"}],
                    "in":[{"wires":[{"id":"sf2-1"}]}],
                    "out":[{"wires":[{"id":"sf2-2","port":0}]}]},
                {"id":"sf1-1","type":"test","z":"sf1","foo":"sf1.1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"subflow:sf2","z":"sf1","x":166,"y":99,"wires":[[]],"env":[{"name":"__KEY4__","value":"sf1-2","type":"str"}]},
                {"id":"sf2-1","type":"test","z":"sf2","foo":"sf2.1","x":166,"y":99,"wires":[["sf2-2"]]},
                {"id":"sf2-2","type":"testEnv","z":"sf2","foo":"sf2.2","x":166,"y":99,"wires":[[]]}]"""
            )
        )
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        val m = f["3"].messages.last()
        m.str("receivedEnv", "__KEY__") shouldBe "__VAL0__"
        m.str("receivedEnv", "__KEY1__") shouldBe "t1"
        m.str("receivedEnv", "__KEY2__") shouldBe "sf1"
        m.str("receivedEnv", "__KEY3__") shouldBe "sf2"
        m.str("receivedEnv", "__KEY4__") shouldBe "sf1-2"
        f.runtime.stop()
    }

    private fun nameIdFlow(type: String) = """[{"id":"t1","type":"tab"},
                {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"t1.1","wires":[["2"]]},
                {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","name":"SFN","wires":[["3"]]},
                {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"t1.3","wires":[]},
                {"id":"sf1","type":"subflow","name":"Subflow 2","info":"",
                 "in":[ {"wires":[{"id":"sf1-1"}]} ],
                 "out":[ {"wires":[{"id":"sf1-2","port":0}]} ]},
                {"id":"sf1-1","type":"test","z":"sf1","foo":"sf1.1","x":166,"y":99,"wires":[["sf1-2"]]},
                {"id":"sf1-2","type":"$type","z":"sf1","foo":"sf1.2","x":166,"y":99,"wires":[[]]}]"""

    @Test
    fun `env var - can access name of subflow as env var`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(nameIdFlow("testNameEnv")))
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["3"].messages.last().str("payload") shouldBe "SFN"
        f.runtime.stop()
    }

    @Test
    fun `env var - can access id of subflow as env var`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(nameIdFlow("testIDEnv")))
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["3"].messages.last().str("payload") shouldBe "2"
        f.runtime.stop()
    }

    private fun brokenSubflowFlows(inTarget: String) = flowOf(
        """[{"id":"t1","type":"tab"},
        {"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[["2","3"]]},
        {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[["3"]]},
        {"id":"3","x":10,"y":10,"z":"t1","type":"test","wires":[]},
        {"id":"t2","type":"tab"},
        {"id":"4","x":10,"y":10,"z":"t2","type":"test","wires":[["2"]]},
        {"id":"sf1","type":"subflow","name":"SF","in":[{"wires":[{"id":"$inTarget"}]}],
            "out":[{"wires":[{"id":"sf1-1","port":0}]}]},
        {"id":"sf1-1","type":"test","z":"sf1","x":10,"y":10,"wires":[[]]}]"""
    )

    private fun RuntimeFixture.errorTexts() =
        logs.filter { it.level == LogLevel.ERROR }.map { it.msg.toString().lineSequence().first() }

    private val deliveryError = listOf(
        "Error delivering message to node:undefined [undefined]",
        "TypeError: sendEvent.destination.node.receive is not a function"
    )

    @Test
    fun `start - an instance whose input wire references an unknown node is not started`() = runTest {
        // Node-RED 5.0.8: Subflow.start throws a TypeError, Flow.start prints the stack
        // and keeps starting the flow; the broken instance stays registered and every message sent to it (from any
        // tab) logs two errors in deliverMessageToDestination
        val f = fixture()
        f.runtime.start(brokenSubflowFlows("missing"))
        f.logs.single { it.level == LogLevel.ERROR }.id shouldBe "2"
        f.logs.clear()
        f.current shouldContainExactlyInAnyOrder listOf("1", "3", "4")
        assertNull(f.runtime.getNode("2"))
        f["1"].receive(objOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        f["3"].handled shouldBe 1
        f.errorTexts() shouldBe deliveryError
        f.logs.filter { it.level == LogLevel.ERROR }.forEach { it.id shouldBe null }
        f.logs.clear()
        f["4"].receive(objOf("""{"payload":"other tab"}"""))
        advanceUntilIdle()
        f.errorTexts() shouldBe deliveryError
        f.runtime.stop()
    }

    @Test
    fun `start - a broken instance stays broken after a modified-nodes deploy, a full deploy restarts it`() = runTest {
        val f = fixture()
        f.runtime.start(brokenSubflowFlows("missing"))
        f.runtime.setFlows(brokenSubflowFlows("sf1-1"), type = DeployType.NODES)
        f.logs.clear()
        f["1"].receive(objOf("""{"payload":"a"}"""))
        advanceUntilIdle()
        f.errorTexts() shouldBe deliveryError
        f.runtime.setFlows(brokenSubflowFlows("sf1-1"), type = DeployType.FULL)
        f.logs.clear()
        f["1"].receive(objOf("""{"payload":"b"}"""))
        advanceUntilIdle()
        f.errorTexts() shouldBe emptyList()
        f["2-sf1-1"].handled shouldBe 1
        f.runtime.stop()
    }

    @Test
    fun `recursive subflow instance fails to start (RT-13)`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},
                {"id":"1","x":1,"y":1,"z":"t1","type":"subflow:sfA","wires":[]},
                {"id":"2","x":1,"y":1,"z":"t1","type":"test","wires":[]},
                {"id":"sfA","type":"subflow","in":[],"out":[]},
                {"id":"a1","x":1,"y":1,"z":"sfA","type":"subflow:sfB","wires":[]},
                {"id":"a2","x":1,"y":1,"z":"sfA","type":"subflow:sfA","wires":[]},
                {"id":"sfB","type":"subflow","in":[],"out":[]},
                {"id":"b1","x":1,"y":1,"z":"sfB","type":"subflow:sfA","wires":[]},
                {"id":"b2","x":1,"y":1,"z":"sfB","type":"test","wires":[]}]"""
            )
        )
        f.errorTexts() shouldBe listOf("recursive subflow: sfA", "recursive subflow: sfA")
        f.logs.filter { it.level == LogLevel.ERROR }.map { it.id } shouldBe listOf("1-a1-b1", "1-a2")
        f.current shouldContainExactlyInAnyOrder listOf("2", "1-a1-b2")
        f.runtime.getNode("1-a1") shouldNotBe null
        f.runtime.stop()
    }
}
