// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test

/**
 * Port of the `messaging API` describe blocks of the split/join, sort and batch specs: `done` must be called
 * (observed through complete/catch nodes) at the expected (virtual) times.
 */
class MessagingApiTest {
    private class Timing(val msg: KgObject, val delay: Long, val avr: Long, val variance: Long)

    private fun t(json: String, delay: Long, avr: Long, variance: Long = 100, buffer: String? = null) = Timing(
        msgOf(json).also { m ->
            buffer?.let { MessageProperty.set(m, "payload", KgUtil.ensureBuffer(KgString(it))) }
        },
        delay,
        avr,
        variance
    )

    /** Loads [node] (id `x`) with complete/catch nodes scoped to it, sends the timed messages and checks arrival times. */
    private suspend fun TestScope.check(node: String, maxLength: Int, timings: List<Timing>, key: String = "seq") {
        val settings = KgObject()
        val helper = NodeTestHelper(this, settings)
        helper.loadFlow(
            """[$node,
               {"id":"completeNode1","type":"complete","scope":["x"],"uncaught":false,"wires":[["helperNode1"]]},
               {"id":"catchNode1","type":"catch","scope":["x"],"uncaught":false,"wires":[["helperNode1"]]},
               {"id":"helperNode1","type":"helper","wires":[[]]}]"""
        )
        settings["nodeMessageBufferMaxLength"] = KgNumber(maxLength.toDouble())
        val start = currentTime
        val arrivals = mutableListOf<Pair<Long, KgObject>>()
        helper.helper("helperNode1").onMessage { arrivals += (currentTime - start) to it }
        timings.forEach { tm ->
            launch {
                delay(tm.delay)
                helper.node("x").receive(tm.msg)
            }
        }
        advanceTimeBy(timings.maxOf { it.avr } + 300)
        (arrivals.size >= timings.size) shouldBe true
        arrivals.take(timings.size).forEach { (time, msg) ->
            msg.containsKey("payload") shouldBe true
            val tm = timings[MessageProperty.get(msg, key).toJsNumber().toInt()]
            (abs(time - tm.avr) <= tm.variance) shouldBe true
        }
        helper.unload()
    }

    private fun split(splt: String, spltType: String, stream: Boolean) =
        """{"id":"x","type":"split","splt":$splt,"spltType":"$spltType","stream":$stream,"wires":[[]]}"""

    @Test
    fun `split - should call done() when message is sent (string)`() = runTest {
        check(split("2", "len", false), 2, listOf(t("""{"seq":0,"payload":"12345"}""", 0, 0)))
    }

    @Test
    fun `split - should call done() when message is sent (array)`() = runTest {
        check(split("2", "len", false), 2, listOf(t("""{"seq":0,"payload":[0,1,2,3,4]}""", 0, 0)))
    }

    @Test
    fun `split - should call done() when message is sent (object)`() = runTest {
        check(split("2", "len", false), 2, listOf(t("""{"seq":0,"payload":{"a":1,"b":2}}""", 0, 0)))
    }

    @Test
    fun `split - should call done() when consolidated message is emitted (string, len)`() = runTest {
        check(
            split("5", "len", true),
            2,
            listOf(
                t("""{"seq":0,"payload":"12"}""", 0, 500),
                t("""{"seq":1,"payload":"34"}""", 200, 500),
                t("""{"seq":2,"payload":"5"}""", 500, 500)
            )
        )
    }

    private fun bufferTimings() = listOf(
        t("""{"seq":0}""", 0, 500, buffer = "12"),
        t("""{"seq":1}""", 200, 500, buffer = "34"),
        t("""{"seq":2}""", 500, 500, buffer = "5")
    )

    @Test
    fun `split - should call done() when consolidated message is emitted (Buffer, len)`() = runTest {
        check(split("5", "len", true), 2, bufferTimings())
    }

    @Test
    fun `split - should call done() when consolidated message is emitted (Buffer, str)`() = runTest {
        check(split("\"5\"", "str", true), 2, bufferTimings())
    }

    @Test
    fun `split - should call done() when consolidated message is emitted (Buffer, bin)`() = runTest {
        check(split("\"[53]\"", "bin", true), 2, bufferTimings())
    }

    @Test
    fun `join - should call done() when all messages are joined`() = runTest {
        check(
            """{"mode":"auto","timeout":1,"id":"x","type":"join","wires":[[]]}""",
            3,
            listOf(
                t("""{"seq":0,"payload":"A","parts":{"id":1,"type":"string","ch":",","index":0,"count":3}}""", 0, 500),
                t(
                    """{"seq":1,"payload":"B","parts":{"id":1,"type":"string","ch":",","index":1,"count":3}}""",
                    200,
                    500
                ),
                t(
                    """{"seq":2,"payload":"C","parts":{"id":1,"type":"string","ch":",","index":2,"count":3}}""",
                    500,
                    500
                )
            )
        )
    }

    @Test
    fun `join - should call done() when the node is reset`() = runTest {
        check(
            """{"mode":"auto","timeout":1,"id":"x","type":"join","wires":[[]]}""",
            3,
            listOf(
                t("""{"seq":0,"payload":"A","parts":{"id":1,"type":"string","ch":",","index":0,"count":3}}""", 0, 500),
                t(
                    """{"seq":1,"payload":"B","parts":{"id":1,"type":"string","ch":",","index":1,"count":3}}""",
                    200,
                    500
                ),
                t("""{"seq":2,"payload":"dummy","reset":true,"parts":{"id":1}}""", 500, 500)
            )
        )
    }

    @Test
    fun `join - should call done() when timed out`() = runTest {
        check(
            """{"mode":"custom","joiner":",","build":"string","timeout":0.5,"id":"x","type":"join","wires":[[]]}""",
            3,
            listOf(t("""{"seq":0,"payload":"A"}""", 0, 500), t("""{"seq":1,"payload":"B"}""", 200, 500))
        )
    }

    private val sortNode = { targetType: String ->
        """{"id":"x","type":"sort","order":"ascending","as_num":false,"target":"payload","targetType":"$targetType","seqKey":"payload","seqKeyType":"msg","wires":[[]]}"""
    }

    @Test
    fun `sort - should call done() when message is sent (payload)`() = runTest {
        check(sortNode("msg"), 2, listOf(t("""{"seq":0,"payload":[1,3,2]}""", 0, 0)))
    }

    @Test
    fun `sort - should call done() when message is sent (sequence)`() = runTest {
        check(
            sortNode("seq"),
            2,
            listOf(
                t("""{"seq":0,"payload":3,"parts":{"id":"A","index":0,"count":2}}""", 0, 500),
                t("""{"seq":1,"payload":2,"parts":{"id":"A","index":1,"count":2}}""", 500, 500)
            )
        )
    }

    @Test
    fun `sort - should call done() regardless of buffer overflow (same group)`() = runTest {
        check(
            sortNode("seq"),
            2,
            listOf(
                t("""{"seq":0,"payload":1,"parts":{"id":"A","index":0,"count":3}}""", 0, 1000),
                t("""{"seq":1,"payload":3,"parts":{"id":"A","index":1,"count":3}}""", 500, 1000),
                t("""{"seq":2,"payload":2,"parts":{"id":"A","index":2,"count":3}}""", 1000, 1000)
            )
        )
    }

    @Test
    fun `sort - should call done() regardless of buffer overflow (different group)`() = runTest {
        check(
            sortNode("seq"),
            2,
            listOf(
                t("""{"seq":0,"payload":1,"parts":{"id":"A","index":0,"count":2}}""", 0, 1000),
                t("""{"seq":1,"payload":3,"parts":{"id":"B","index":0,"count":2}}""", 500, 1200),
                t("""{"seq":2,"payload":5,"parts":{"id":"C","index":0,"count":2}}""", 1000, 1500),
                t("""{"seq":3,"payload":2,"parts":{"id":"B","index":1,"count":2}}""", 1200, 1200),
                t("""{"seq":4,"payload":4,"parts":{"id":"C","index":1,"count":2}}""", 1500, 1500)
            )
        )
    }

    private fun batch(mode: String, count: Int, overlap: Int, interval: Int) =
        """{"id":"x","type":"batch","name":"BatchNode","mode":"$mode","count":$count,"overlap":$overlap,"interval":$interval,
            "allowEmptySequence":false,"topics":[{"topic":"TA"}],"wires":[[]]}"""

    @Test
    fun `batch - should call done() when message is sent (mode - count)`() = runTest {
        check(
            batch("count", 2, 0, 2),
            2,
            listOf(t("""{"payload":0}""", 0, 0), t("""{"payload":1}""", 0, 0)),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() when reset (mode - count)`() = runTest {
        check(
            batch("count", 2, 0, 2),
            2,
            listOf(t("""{"payload":0}""", 0, 200), t("""{"payload":1,"reset":true}""", 200, 200)),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() regardless of buffer overflow (mode - count)`() = runTest {
        check(
            batch("count", 10, 0, 2),
            2,
            listOf(t("""{"payload":0}""", 0, 500), t("""{"payload":1}""", 100, 500), t("""{"payload":2}""", 500, 500)),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() when message is sent (mode - interval)`() = runTest {
        check(
            batch("interval", 2, 0, 2),
            2,
            listOf(t("""{"payload":0}""", 0, 2000), t("""{"payload":1}""", 500, 2000)),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() when reset (mode - interval)`() = runTest {
        check(
            batch("interval", 2, 0, 2),
            2,
            listOf(t("""{"payload":0}""", 0, 200), t("""{"payload":1,"reset":true}""", 200, 200)),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() regardless of buffer overflow (mode - interval)`() = runTest {
        check(
            batch("interval", 2, 0, 2),
            2,
            listOf(t("""{"payload":0}""", 0, 500), t("""{"payload":1}""", 100, 500), t("""{"payload":2}""", 500, 500)),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() when message is sent (mode - concat)`() = runTest {
        check(
            batch("concat", 2, 0, 2),
            2,
            listOf(
                t("""{"topic":"TA","payload":0,"parts":{"id":"TA","index":0,"count":2}}""", 0, 1000),
                t("""{"topic":"TA","payload":1,"parts":{"id":"TA","index":1,"count":2}}""", 1000, 1000)
            ),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() when reset (mode - concat)`() = runTest {
        check(
            batch("concat", 2, 0, 2),
            2,
            listOf(
                t("""{"topic":"TA","payload":0,"parts":{"id":"TA","index":0,"count":2}}""", 0, 1000),
                t("""{"payload":1,"reset":true}""", 1000, 1000)
            ),
            key = "payload"
        )
    }

    @Test
    fun `batch - should call done() regardless of buffer overflow (mode - concat)`() = runTest {
        check(
            batch("concat", 2, 0, 2),
            2,
            listOf(
                t("""{"topic":"TA","payload":0,"parts":{"id":"TA","index":0,"count":3}}""", 0, 1000),
                t("""{"topic":"TA","payload":0,"parts":{"id":"TA","index":1,"count":3}}""", 500, 1000),
                t("""{"topic":"TA","payload":0,"parts":{"id":"TA","index":2,"count":3}}""", 1000, 1000)
            ),
            key = "payload"
        )
    }
}
