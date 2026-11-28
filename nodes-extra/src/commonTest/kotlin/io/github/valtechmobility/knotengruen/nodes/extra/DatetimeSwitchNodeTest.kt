// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** R-EXTRA-6, R-EXTRA-7, R-EXTRA-10 warnings and the "datetime_switch routing" feature of the spec. */
class DatetimeSwitchNodeTest {
    /** A settable runtime clock; the node runs in UTC unless a test passes another zone. */
    private class TestClock(var now: Long) : KnotengruenClock {
        override fun nowMillis(): Long = now
    }

    private val clock = TestClock(local("2024-03-12T11:00:00"))

    private fun local(text: String, zone: KnotengruenTimeZone = KnotengruenTimeZone.UTC): Long = localMillis(text, zone)

    private fun btwn(v: String, v2: String) = """{"t":"btwn","v":"$v","vt":"str","v2":"$v2","v2t":"str"}"""

    private val otherwise = """{"t":"else"}"""

    private fun flow(rules: List<String>, outputs: Int = rules.size, extra: String = "") = """[
        {"id":"f1","type":"tab"},
        {"id":"n1","type":"datetime_switch","z":"f1","name":"","rules":[${rules.joinToString(",")}],
         "outputs":${rules.size}$extra,"wires":[${(1..outputs).joinToString(",") { "[\"h$it\"]" }}]},
        ${(1..maxOf(outputs, 1)).joinToString(",") { """{"id":"h$it","type":"helper","z":"f1"}""" }}
    ]"""

    private suspend fun TestScope.start(
        flow: String,
        zone: KnotengruenTimeZone = KnotengruenTimeZone.UTC,
    ): NodeTestHelper = NodeTestHelper(this, messages = ExtraNodes().messages, clock = clock).also {
        it.load(ExtraNodes(zone).types, flow)
    }

    private fun TestScope.send(
        helper: NodeTestHelper,
        msg: KgObject = KgObject().also {
            it["payload"] = KgString("p")
        },
    ) {
        helper.getNode("n1")!!.receive(msg)
        runCurrent()
    }

    private fun NodeTestHelper.received(outputs: Int): List<Int> = (1..outputs).map { helperNode("h$it").messages.size }

    private val routing = listOf(btwn("T08:00", "T12:00"), btwn("T10:00", "T18:00"), otherwise)

    @Test
    fun `The first matching rule gets the message`() = runTest {
        val helper = start(flow(routing))
        val msg = KgObject().also {
            it["payload"] = KgString("p")
            it["topic"] = KgString("t")
        }
        send(helper, msg)
        helper.received(3) shouldContainExactly listOf(1, 0, 0)
        val out = helper.helperNode("h1").messages.single()
        out.keys() shouldContainExactly msg.keys()
        out["payload"] shouldBe KgString("p")
        out["topic"] shouldBe KgString("t")
        helper.calls("n1").errors.shouldBeEmpty()
        helper.calls("n1").warnings.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `the message object itself is sent on the matching output`() = runTest {
        val helper = start(flow(routing))
        val msg = KgObject().also { it["payload"] = KgString("p") }
        helper.getNode("n1")!!.receive(msg)
        runCurrent()
        val sent = helper.calls("n1").sends.single() as io.github.valtechmobility.knotengruen.core.model.KgArray
        sent.items.size shouldBe 3
        sent.items[0] shouldBeSameInstanceAs msg
        sent.items[1] shouldBe io.github.valtechmobility.knotengruen.core.model.KgNull
        sent.items[2] shouldBe io.github.valtechmobility.knotengruen.core.model.KgNull
        helper.unload()
    }

    @Test
    fun `Otherwise catches everything else`() = runTest {
        clock.now = local("2024-03-12T20:00:00")
        val helper = start(flow(routing))
        send(helper)
        helper.received(3) shouldContainExactly listOf(0, 0, 1)
        helper.unload()
    }

    @Test
    fun `No matching rule and no otherwise drops the message`() = runTest {
        clock.now = local("2024-03-12T20:00:00")
        val helper = start(flow(listOf(btwn("T08:00", "T12:00"))))
        send(helper)
        helper.received(1) shouldContainExactly listOf(0)
        helper.calls("n1").sends.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `the clock is read for every message`() = runTest {
        val helper = start(flow(routing))
        send(helper)
        clock.now = local("2024-03-12T13:00:00")
        send(helper)
        clock.now = local("2024-03-12T23:00:00")
        send(helper)
        helper.received(3) shouldContainExactly listOf(1, 1, 1)
        helper.unload()
    }

    @Test
    fun `the local time of the configured time zone decides, not UTC`() = runTest {
        // 11:00 UTC is 13:00 at UTC+2 -> second rule
        val helper = start(flow(routing), KnotengruenTimeZone.of("+02:00"))
        send(helper)
        helper.received(3) shouldContainExactly listOf(0, 1, 0)
        helper.unload()
    }

    @Test
    fun `Invalid values are reported and never match`() = runTest {
        for (value in listOf("8:00", "T25:00", "2024-13-01", "T::", "tomorrow")) {
            val helper = start(flow(listOf(btwn(value, "T18:00"), otherwise)))
            runCurrent()
            val errors = helper.calls("n1").errors
            errors shouldHaveSize 1
            errors[0].message shouldContain "\"$value\""
            errors[0].message shouldContain "rule 1"
            helper.calls("n1").statuses.last().fill shouldBe "red"
            for (hour in listOf("00", "08", "12", "17")) {
                clock.now = local("2024-03-12T$hour:00:00")
                send(helper)
            }
            helper.received(2) shouldContainExactly listOf(0, 4)
            helper.unload()
        }
    }

    @Test
    fun `an invalid end value is reported too`() = runTest {
        val helper = start(flow(listOf(btwn("T08:00", "T18:0"))))
        runCurrent()
        helper.calls("n1").errors.single().message shouldContain "\"T18:0\""
        send(helper)
        helper.received(1) shouldContainExactly listOf(0)
        helper.unload()
    }

    @Test
    fun `valid rules show no status`() = runTest {
        val helper = start(flow(routing))
        runCurrent()
        helper.calls("n1").statuses.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `an unknown rule type never matches and is warned once at start`() = runTest {
        val helper = start(flow(listOf("""{"t":"eq","v":"1","vt":"num"}""", otherwise)))
        send(helper)
        send(helper)
        helper.received(2) shouldContainExactly listOf(0, 2)
        val warnings = helper.calls("n1").warnings
        warnings shouldHaveSize 1
        warnings[0].toString() shouldContain "\"eq\""
        helper.unload()
    }

    @Test
    fun `start after end with years never matches and is warned at start`() = runTest {
        clock.now = local("2024-01-05T00:00:00")
        val helper = start(flow(listOf(btwn("2024-01-10", "2024-01-01"), otherwise)))
        send(helper)
        helper.received(2) shouldContainExactly listOf(0, 1)
        helper.calls("n1").warnings.single().toString() shouldContain "rule 1"
        helper.unload()
    }

    @Test
    fun `empty bounds are open`() = runTest {
        val helper = start(flow(listOf("""{"t":"btwn","v":"","v2":""}""", otherwise)))
        send(helper)
        helper.received(2) shouldContainExactly listOf(1, 0)
        helper.unload()
    }

    @Test
    fun `missing values are open bounds`() = runTest {
        val helper = start(flow(listOf("""{"t":"btwn"}""", otherwise)))
        send(helper)
        helper.received(2) shouldContainExactly listOf(1, 0)
        helper.calls("n1").errors.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `a non-string value is reported as invalid`() = runTest {
        val helper = start(flow(listOf("""{"t":"btwn","v":1300,"v2":"T18:00"}""")))
        runCurrent()
        helper.calls("n1").errors.single().message shouldContain "\"1300\""
        helper.unload()
    }

    @Test
    fun `legacy keys vt2 property propertyType checkall and repair are accepted and ignored`() = runTest {
        val legacy = """{"t":"btwn","v":"T08:00","vt":"str","v2":"T12:00","vt2":"str"}"""
        val extra = ""","property":"payload","propertyType":"msg","checkall":"true","repair":false"""
        val helper = start(flow(listOf(legacy, otherwise), extra = extra))
        send(helper)
        helper.received(2) shouldContainExactly listOf(1, 0)
        helper.calls("n1").errors.shouldBeEmpty()
        helper.calls("n1").warnings.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `an otherwise rule before other rules is not moved`() = runTest {
        val helper = start(flow(listOf(otherwise, btwn("T08:00", "T12:00"))))
        send(helper)
        helper.received(2) shouldContainExactly listOf(1, 0)
        helper.unload()
    }

    @Test
    fun `fewer wired outputs than rules does not crash`() = runTest {
        clock.now = local("2024-03-12T20:00:00")
        val helper = start(flow(routing, outputs = 1))
        send(helper)
        helper.received(1) shouldContainExactly listOf(0)
        helper.calls("n1").errors.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `more wired outputs than rules leaves the extra outputs unused`() = runTest {
        val helper = start(flow(listOf(otherwise), outputs = 3))
        send(helper)
        helper.received(3) shouldContainExactly listOf(1, 0, 0)
        helper.unload()
    }

    @Test
    fun `a node without rules sends nothing`() = runTest {
        val flow = """[{"id":"f1","type":"tab"},{"id":"n1","type":"datetime_switch","z":"f1","wires":[]}]"""
        val helper = start(flow)
        send(helper)
        helper.calls("n1").sends.shouldBeEmpty()
        helper.calls("n1").errors.shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `invalid rule status is shown once with all errors`() = runTest {
        val helper = start(flow(listOf(btwn("x", "y"), otherwise)))
        runCurrent()
        helper.calls("n1").errors shouldHaveSize 2
        helper.calls("n1").statuses shouldContainExactly
            listOf(NodeStatus(fill = "red", shape = "ring", text = "invalid rules"))
        helper.unload()
    }
}
