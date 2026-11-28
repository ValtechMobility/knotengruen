// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.testkit

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class TestClockTest {
    @Test
    fun `the scheduler-bound clock follows virtual time`() = runTest {
        val clock = testScheduler.asKnotengruenClock(1_000_000)
        clock.nowMillis() shouldBe 1_000_000
        advanceTimeBy(1_500)
        clock.nowMillis() shouldBe 1_001_500
        delay(500)
        clock.nowMillis() shouldBe 1_002_000
    }

    @Test
    fun `NodeTestHelper's default clock moves with virtual time`() = runTest {
        val helper = NodeTestHelper(this)
        val before = helper.clock.nowMillis()
        advanceTimeBy(60_000)
        helper.clock.nowMillis() shouldBe before + 60_000
    }
}
