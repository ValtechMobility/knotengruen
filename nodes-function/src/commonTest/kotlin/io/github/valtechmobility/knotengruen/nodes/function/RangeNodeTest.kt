// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** Port of test/nodes/core/function/16-range_spec.js. */
class RangeNodeTest {
    private val types = listOf(RangeNode.type)

    private fun msg(vararg pairs: Pair<String, Any?>) = KgObject().also { m ->
        pairs.forEach { (k, v) ->
            m[k] =
                KgValue.of(v)
        }
    }

    private suspend fun TestScope.genericRangeTest(
        action: String,
        minin: Number,
        maxin: Number,
        minout: Number,
        maxout: Number,
        round: Boolean,
        aPayload: Number,
        expectedResult: Number,
    ) {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"rangeNode1","type":"range","minin":$minin,"maxin":$maxin,"minout":$minout,"maxout":$maxout,"action":"$action","round":$round,"name":"rangeNode","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        helper.getNode("rangeNode1")!!.receive(msg("payload" to aPayload))
        helper.helperNode("helperNode1").awaitMessage()["payload"] shouldBe KgNumber(expectedResult.toDouble())
        helper.unload()
    }

    @Test
    fun `should load some defaults`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(types, """[{"id":"rangeNode1","type":"range","name":"rangeNode"}]""")
        val node = helper.getNode("rangeNode1") as RangeNode
        node.name shouldBe "rangeNode"
        node.round shouldBe false
        helper.unload()
    }

    @Test fun `ranges numbers up tenfold`() = runTest { genericRangeTest("scale", 0, 100, 0, 1000, false, 50, 500) }

    @Test fun `ranges numbers down such as centimetres to metres`() = runTest {
        genericRangeTest("scale", 0, 100, 0, 1, false, 55, 0.55)
    }

    @Test fun `wraps numbers down say for degree-rotation reading 1-2`() = runTest {
        genericRangeTest("roll", 0, 10, 0, 360, true, 15, 180)
    }

    @Test fun `wraps numbers around say for degree-rotation reading 1-3`() = runTest {
        genericRangeTest("roll", 0, 10, 0, 360, true, 13.3333, 120)
    }

    @Test fun `wraps numbers around say for degree-rotation reading 1-4`() = runTest {
        genericRangeTest("roll", 0, 10, 0, 360, true, 12.5, 90)
    }

    @Test fun `wraps numbers down say for degree-rotation reading 1-4`() = runTest {
        genericRangeTest("roll", 0, 10, 0, 360, true, -12.5, 270)
    }

    @Test fun `wraps numbers around say for degree-rotation reading 0`() = runTest {
        genericRangeTest("roll", 0, 10, 0, 360, true, -10, 0)
    }

    @Test fun `clamps numbers within a range - over max`() = runTest {
        genericRangeTest("clamp", 0, 10, 0, 1000, false, 111, 1000)
    }

    @Test fun `clamps numbers within a range - below min`() = runTest {
        genericRangeTest("clamp", 0, 10, 0, 1000, false, -1, 0)
    }

    @Test fun `clamps numbers within a range - above max fp`() = runTest {
        genericRangeTest("clamp", 0, 9.5, 0.5, 100.5, true, 13.1, 100)
    }

    @Test fun `clamps numbers within a range - below min fp`() = runTest {
        genericRangeTest("clamp", 0, 9.5, 0.3, 100.5, true, -13.1, 1)
    }

    @Test fun `handles input range where max lt min`() = runTest {
        genericRangeTest("scale", 100, 0, 0, -100, false, 40, -60)
    }

    @Test fun `handles input range where max lt min 2`() = runTest {
        genericRangeTest("scale", 100, 0, -100, 0, false, 10, -10)
    }

    @Test
    fun `drops msg if in drop mode and input outside range`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"rangeNode1","type":"range","minin":2,"maxin":8,"minout":20,"maxout":80,"action":"drop","round":true,"name":"rangeNode","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        val node = helper.getNode("rangeNode1")!!
        node.receive(msg("payload" to 1))
        node.receive(msg("payload" to 9))
        node.receive(msg("payload" to 5))
        advanceUntilIdle()
        helper.helperNode("helperNode1").messages.map { it["payload"] } shouldBe listOf(KgNumber(50.0))
        helper.unload()
    }

    @Test
    fun `just passes on msg if payload not present`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"rangeNode1","type":"range","minin":0,"maxin":100,"minout":0,"maxout":100,"action":"scale","round":true,"name":"rangeNode","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        helper.getNode("rangeNode1")!!.receive(msg("topic" to "pass on"))
        val out = helper.helperNode("helperNode1").awaitMessage()
        out.containsKey("payload") shouldBe false
        out["topic"] shouldBe KgString("pass on")
        helper.unload()
    }

    @Test
    fun `reports if input is not a number`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"rangeNode1","type":"range","minin":0,"maxin":0,"minout":0,"maxout":0,"action":"scale","round":true,"name":"rangeNode","wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[]}]"""
        )
        helper.getNode("rangeNode1")!!.receive(msg("payload" to "NOT A NUMBER"))
        advanceUntilIdle()
        val logs = helper.calls("rangeNode1").logs.filter { it.first == LogLevel.INFO }.map { it.second.toString() }
        logs shouldBe listOf("range.errors.notnumber: NOT A NUMBER")
        assertTrue(helper.helperNode("helperNode1").messages.isEmpty())
        helper.unload()
    }

    // Additional behaviour (not in the spec), verified against Node-RED 5.0.8.

    @Test
    fun `property, string limits, JS rounding and missing parent error`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"r","type":"range","property":"a.b","minin":"0","maxin":"10","minout":"0","maxout":"1","action":"scale","round":false,"wires":[["h"]]},
                {"id":"r2","type":"range","minin":0,"maxin":1,"minout":0,"maxout":1,"action":"scale","round":true,"wires":[["h"]]},
                {"id":"h","type":"helper","wires":[]}]"""
        )
        helper.getNode("r")!!.receive(KgObject().also { it["a"] = KgObject().also { a -> a["b"] = KgString("5") } })
        ((helper.helperNode("h").awaitMessage()["a"] as KgObject)["b"]) shouldBe KgNumber(0.5)
        helper.getNode("r2")!!.receive(msg("payload" to 2.5))
        helper.helperNode("h").awaitMessage()["payload"] shouldBe KgNumber(3.0)
        helper.getNode("r2")!!.receive(msg("payload" to -2.5))
        helper.helperNode("h").awaitMessage()["payload"] shouldBe KgNumber(-2.0)
        helper.getNode("r")!!.receive(msg("payload" to 1))
        advanceUntilIdle()
        helper.calls("r").errors.single().message shouldBe
            "TypeError: Cannot read properties of undefined (reading 'b')"
        helper.getNode("r2")!!.receive(msg("payload" to null))
        helper.helperNode("h").awaitMessage()["payload"] shouldBe KgNumber(0.0)
        helper.getNode("r2")!!.receive(KgObject().also { it["payload"] = KgUndefined })
        helper.helperNode("h").awaitMessage().containsKey("payload") shouldBe true
        helper.unload()
    }
}
