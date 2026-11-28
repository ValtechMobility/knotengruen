// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(ExperimentalCoroutinesApi::class)

package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * R-CONTRIB-2 (docs/superpowers/specs/nodes-contrib.md): node-red-contrib-throttle 0.1.7 ships no tests; these follow
 * `throttle.js` line by line. Behaviour against the real package is pinned by conformance/cases/contrib/throttle.
 */
class ThrottleNodeTest {
    private fun throttle(config: String) =
        """{"id":"n1","type":"throttle","z":"f1","name":"",$config,"wires":[["h1"]]}"""

    private suspend fun TestScope.start(config: String): NodeTestHelper = load(throttle(config))

    /** Sends payloads [from]..[to] to `n1`. */
    private fun TestScope.sendAll(helper: NodeTestHelper, from: Int, to: Int = from) =
        (from..to).forEach { send(helper, """{"payload":$it}""") }

    private fun NodeTestHelper.payloads(id: String = "h1") = received(id).map { it.json("payload") }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    // time mode

    @Test
    fun `time mode passes the first message and then one per time limit`() = runTest {
        val helper = start(""""throttleType":"time","timeLimit":2,"timeLimitType":"seconds"""")
        sendAll(helper, 1, 3)
        advance(1_999)
        sendAll(helper, 4)
        advance(1) // now == time + limit: still blocked (strict <)
        sendAll(helper, 5)
        advance(1)
        sendAll(helper, 6, 7)
        helper.payloads() shouldContainExactly listOf("1", "6")
        helper.unload()
    }

    @Test
    fun `time limit units hours minutes seconds and anything else as milliseconds`() = runTest {
        for ((type, ms) in listOf("hours" to 3_600_000L, "minutes" to 60_000L, "seconds" to 1_000L, "ms" to 1L)) {
            val helper = start(""""throttleType":"time","timeLimit":"1","timeLimitType":"$type"""")
            sendAll(helper, 1)
            advance(ms)
            sendAll(helper, 2)
            advance(1)
            sendAll(helper, 3)
            helper.payloads() shouldContainExactly listOf("1", "3")
            helper.unload()
        }
    }

    @Test
    fun `defaults are time mode with seconds`() = runTest {
        val helper = start(""""timeLimit":1""")
        sendAll(helper, 1)
        advance(1_000)
        sendAll(helper, 2)
        advance(1)
        sendAll(helper, 3)
        helper.payloads() shouldContainExactly listOf("1", "3")
        helper.unload()
    }

    @Test
    fun `time limit 0 passes every message unless it arrives in the same millisecond`() = runTest {
        val helper = start(""""throttleType":"time","timeLimit":0""")
        sendAll(helper, 1, 2)
        advance(1)
        sendAll(helper, 3)
        helper.payloads() shouldContainExactly listOf("1", "3")
        helper.unload()
    }

    @Test
    fun `locked time mode blocks until the limit has passed since the start`() = runTest {
        val helper = start(""""throttleType":"time","timeLimit":100,"timeLimitType":"ms","locked":true""")
        sendAll(helper, 1)
        advance(101)
        sendAll(helper, 2, 3)
        helper.payloads() shouldContainExactly listOf("2")
        helper.unload()
    }

    @Test
    fun `a non-numeric time limit reports an error with the message`() = runTest {
        val helper = start(""""throttleType":"time","timeLimit":"abc"""")
        sendAll(helper, 1)
        helper.payloads().shouldBeEmpty()
        helper.errorTexts() shouldContainExactly listOf("time limit is not numeric")
        helper.payloads("hc") shouldContainExactly listOf("1")
        helper.received("hc")[0].json("error") shouldContain """"message":"time limit is not numeric""""
        helper.unload()
    }

    @Test
    fun `an infinite time limit reports an error`() = runTest {
        val helper = start(""""throttleType":"time","timeLimit":"Infinity"""")
        sendAll(helper, 1)
        helper.errorTexts() shouldContainExactly listOf("time limit is not numeric")
        helper.unload()
    }

    // count mode

    @Test
    fun `count mode passes the first of every n messages`() = runTest {
        val helper = start(""""throttleType":"count","countLimit":"3"""")
        sendAll(helper, 1, 7)
        helper.payloads() shouldContainExactly listOf("1", "4", "7")
        helper.unload()
    }

    @Test
    fun `count limit 0 and 1 pass every message`() = runTest {
        for (limit in listOf("0", "1", "\"\"", "null")) {
            val helper = start(""""throttleType":"count","countLimit":$limit""")
            sendAll(helper, 1, 3)
            helper.payloads() shouldContainExactly listOf("1", "2", "3")
            helper.unload()
        }
    }

    @Test
    fun `count limit 2 passes every second message`() = runTest {
        val helper = start(""""throttleType":"count","countLimit":2""")
        sendAll(helper, 1, 5)
        helper.payloads() shouldContainExactly listOf("1", "3", "5")
        helper.unload()
    }

    @Test
    fun `negative or fractional count limits block everything`() = runTest {
        for (limit in listOf("-3", "0.5", "1.5")) {
            val helper = start(""""throttleType":"count","countLimit":$limit""")
            sendAll(helper, 1, 4)
            helper.payloads() shouldContainExactly if (limit == "1.5") listOf("1", "3") else emptyList()
            helper.unload()
        }
    }

    @Test
    fun `locked count mode starts mid-cycle`() = runTest {
        val helper = start(""""throttleType":"count","countLimit":3,"locked":true""")
        sendAll(helper, 1, 5)
        helper.payloads() shouldContainExactly listOf("3")
        helper.unload()
    }

    @Test
    fun `a non-numeric count limit reports an error`() = runTest {
        val helper = start(""""throttleType":"count","countLimit":"x"""")
        sendAll(helper, 1)
        helper.payloads().shouldBeEmpty()
        helper.errorTexts() shouldContainExactly listOf("count limit is not numeric")
        helper.unload()
    }

    // block mode

    @Test
    fun `block mode passes a block of messages until msg reset`() = runTest {
        val helper = start(""""throttleType":"block","blockSize":2""")
        sendAll(helper, 1, 4)
        send(helper, """{"payload":5,"reset":true}""")
        sendAll(helper, 6, 8)
        helper.payloads() shouldContainExactly listOf("1", "2", "6", "7")
        helper.unload()
    }

    @Test
    fun `a reset message inside the block is passed and does not reset`() = runTest {
        val helper = start(""""throttleType":"block","blockSize":2""")
        send(helper, """{"payload":1,"reset":true}""")
        sendAll(helper, 2, 3)
        send(helper, """{"payload":4,"reset":0}""")
        sendAll(helper, 5)
        helper.payloads() shouldContainExactly listOf("1", "2")
        helper.unload()
    }

    @Test
    fun `locked block mode waits for a reset first`() = runTest {
        val helper = start(""""throttleType":"block","blockSize":"1","locked":"yes"""")
        sendAll(helper, 1)
        send(helper, """{"payload":2,"reset":"x"}""")
        sendAll(helper, 3, 4)
        helper.payloads() shouldContainExactly listOf("3")
        helper.unload()
    }

    @Test
    fun `block size 0 blocks everything`() = runTest {
        val helper = start(""""throttleType":"block"""")
        sendAll(helper, 1)
        send(helper, """{"payload":2,"reset":true}""")
        sendAll(helper, 3)
        helper.payloads().shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `a non-numeric block size reports an error`() = runTest {
        val helper = start(""""throttleType":"block","blockSize":"1x"""")
        sendAll(helper, 1)
        helper.errorTexts() shouldContainExactly listOf("block size is not numeric")
        helper.unload()
    }

    // reset mode

    @Test
    fun `reset mode passes one message and then waits for msg reset`() = runTest {
        val helper = start(""""throttleType":"reset"""")
        sendAll(helper, 1, 2)
        send(helper, """{"payload":3,"reset":1}""")
        sendAll(helper, 4, 5)
        send(helper, """{"payload":6,"reset":false}""")
        helper.payloads() shouldContainExactly listOf("1", "4")
        helper.unload()
    }

    @Test
    fun `a reset message passes when the node is not blocked`() = runTest {
        val helper = start(""""throttleType":"reset"""")
        send(helper, """{"payload":1,"reset":true}""")
        send(helper, """{"payload":2}""")
        helper.payloads() shouldContainExactly listOf("1")
        helper.unload()
    }

    @Test
    fun `locked reset mode starts blocked`() = runTest {
        val helper = start(""""throttleType":"reset","locked":true""")
        sendAll(helper, 1)
        send(helper, """{"payload":2,"reset":true}""")
        sendAll(helper, 3, 4)
        helper.payloads() shouldContainExactly listOf("3")
        helper.unload()
    }

    // other

    @Test
    fun `an unknown throttle type reports an error per message`() = runTest {
        val helper = start(""""throttleType":"rate"""")
        sendAll(helper, 1, 2)
        helper.payloads().shouldBeEmpty()
        helper.errorTexts() shouldContainExactly listOf("unknown throttle type 'rate'", "unknown throttle type 'rate'")
        helper.unload()
    }

    @Test
    fun `a non-string throttle type is compared strictly`() = runTest {
        val helper = start(""""throttleType":7""")
        sendAll(helper, 1)
        helper.errorTexts() shouldContainExactly listOf("unknown throttle type '7'")
        helper.unload()
    }

    @Test
    fun `done is never called so complete nodes never fire`() = runTest {
        val helper = start(""""throttleType":"count","countLimit":2""")
        sendAll(helper, 1, 3)
        helper.payloads() shouldContainExactly listOf("1", "3")
        helper.received("hd").shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `state is reset by a redeploy`() = runTest {
        val helper = start(""""throttleType":"reset"""")
        sendAll(helper, 1, 2)
        helper.setFlows(
            """[{"id":"f1","type":"tab"},
            ${throttle(""""throttleType":"reset","name":"changed"""")},
            {"id":"h1","type":"helper","z":"f1"}]"""
        )
        runCurrent()
        sendAll(helper, 3, 4)
        helper.calls("n1").sends.map { (it as KgObject).json("payload") } shouldContainExactly listOf("1", "3")
        helper.unload()
    }
}
