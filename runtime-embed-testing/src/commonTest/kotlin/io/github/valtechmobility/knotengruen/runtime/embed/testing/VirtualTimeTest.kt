// Kotlin/JS 2.0 rejects names with spaces (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed.testing

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Virtual-time helpers for host tests. */
class VirtualTimeTest {
    private val start = 1_700_000_000_000L

    /** inject every second, payload = Date.now(), into the test node t1. */
    private val ticker = """[
        {"id":"f1","type":"tab"},
        {"id":"i1","type":"inject","z":"f1","repeat":"1","props":[{"p":"payload","v":"","vt":"date"}],"wires":[["t1"]]},
        {"id":"t1","type":"test","z":"f1","wires":[]}
    ]"""

    @Test
    fun `the clock follows the scheduler's virtual time`() = runTest {
        val clock = testScheduler.asKnotengruenClock(start)
        clock.nowMillis() shouldBe start
        advanceTimeBy(1_500)
        clock.nowMillis() shouldBe start + 1_500
    }

    @Test
    fun `virtualTime moves timers and the wall clock together`() = runTest {
        val testNodes = TestNodes()
        val knotengruen = Knotengruen {
            nodes(CommonNodes, testNodes)
            virtualTime(testScheduler, start)
        }
        try {
            knotengruen.setFlows(ticker)
            knotengruen.start()
            advanceTimeBy(3_500)
            testNodes.messages("t1").map { (it["payload"] as KgNumber).value } shouldBe
                listOf(start + 1_000.0, start + 2_000.0, start + 3_000.0)
        } finally {
            // in the test body, also when it fails: runTest's final drain never ends while the ticker runs
            knotengruen.close()
        }
    }

    @Test
    fun `runAtCurrentTime completes runtime calls without moving virtual time`() = runTest {
        val testNodes = TestNodes()
        val knotengruen = Knotengruen {
            nodes(CommonNodes, testNodes)
            virtualTime(testScheduler, start)
        }
        val revision = testScheduler.runAtCurrentTime {
            knotengruen.setFlows(ticker)
            knotengruen.start()
            knotengruen.getFlows().revision
        }
        revision shouldBe knotengruen.getFlows().revision
        testScheduler.currentTime shouldBe 0L
        testNodes.messages("t1") shouldBe emptyList()
        testScheduler.runAtCurrentTime { knotengruen.close() }
        knotengruen.state.value shouldBe Knotengruen.State.CLOSED
    }

    @Test
    fun `runAtCurrentTime fails if the call waits for a later time`() = runTest {
        val e = assertFailsWith<IllegalStateException> { testScheduler.runAtCurrentTime { delay(10) } }
        e.message!! shouldContain "runAtCurrentTime"
        testScheduler.currentTime shouldBe 0L
    }

    @Test
    fun `runAtCurrentTime rethrows the call's exception`() = runTest {
        val e = assertFailsWith<IllegalArgumentException> {
            testScheduler.runAtCurrentTime { throw IllegalArgumentException("boom") }
        }
        e.message shouldBe "boom"
    }
}
