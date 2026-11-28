// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Port of test/nodes/core/function/89-delay_spec.js (all 56 cases). The JS spec measures wall-clock times with
 * tolerance windows; here time is virtual, so the expectations are exact. Duplicate spec names get a numeric suffix.
 */
class DelayNodeTest {
    private val types = listOf(DelayNode.type)

    private fun n(v: Number): KgValue = KgNumber(v.toDouble())
    private fun s(v: String): KgValue = KgString(v)

    private suspend fun TestScope.loadedRate(rateUnits: String): DelayNode {
        val helper = NodeTestHelper(this)
        helper.load(
            types,
            """[{"id":"delayNode1","type":"delay","nbRateUnits":"1","name":"delayNode","pauseType":"delay","timeout":"5","timeoutUnits":"seconds","rate":"1","rateUnits":"$rateUnits","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false,"wires":[[]]}]"""
        )
        val node = helper.getNode("delayNode1") as DelayNode
        node.name shouldBe "delayNode"
        helper.unload()
        return node
    }

    @Test fun `should be loaded`() = runTest { loadedRate("day").rate shouldBe n(86400000) }

    @Test fun `should be able to set rate to hour`() = runTest { loadedRate("hour").rate shouldBe n(3600000) }

    @Test fun `should be able to set rate to minute`() = runTest { loadedRate("minute").rate shouldBe n(60000) }

    /** Loads a delay node with [props] wired to helperNode1 (and helperNode2 on a 2nd output). */
    private suspend fun TestScope.load(props: String, settings: KgObject = KgObject()): NodeTestHelper {
        val helper = NodeTestHelper(this, settings)
        helper.load(
            types,
            """[{"id":"delayNode1","type":"delay","name":"delayNode",$props,"wires":[["helperNode1"],["helperNode2"]]},
                {"id":"helperNode1","type":"helper","wires":[]},{"id":"helperNode2","type":"helper","wires":[]}]"""
        )
        return helper
    }

    private fun NodeTestHelper.delayNode() = getNode("delayNode1")!!

    private fun NodeTestHelper.send(json: String) = delayNode().receive(timedMsg(json))

    /** Runs [action] after [ms] virtual milliseconds (JS `setTimeout`). */
    private fun TestScope.after(ms: Number, action: () -> Unit) {
        launch {
            delay(ms.toLong())
            action()
        }
    }

    // ---- fixed delay --------------------------------------------------------------------------------------------

    /** Sends one message and returns the virtual time it took to arrive. */
    private suspend fun TestScope.genericDelayTest(timeout: Number, unit: String): Long {
        val helper =
            load(
                """"pauseType":"delay","timeout":$timeout,"timeoutUnits":"$unit","rate":"1","rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":"delayMe"}""")
        advanceTimeBy(1000)
        arrivals.size shouldBe 1
        helper.unload()
        return arrivals[0].time
    }

    @Test fun `delays the message in seconds`() = runTest { genericDelayTest(0.5, "seconds") shouldBe 500 }

    @Test fun `delays the message in milliseconds`() = runTest { genericDelayTest(500, "milliseconds") shouldBe 500 }

    @Test fun `delays the message in minutes`() = runTest { genericDelayTest(0.00833, "minutes") shouldBe 500 }

    @Test fun `delays the message in hours`() = runTest { genericDelayTest(0.0001388, "hours") shouldBe 500 }

    @Test fun `delays the message in days`() = runTest { genericDelayTest(0.000005787, "days") shouldBe 500 }

    // ---- rate limit (queue) -------------------------------------------------------------------------------------

    /** Sends `possibleMaxMessageCount + 1` messages at once and returns the arrivals within [runtimeMs]. */
    private suspend fun TestScope.genericRateLimitSECONDSTest(
        limit: Int,
        nbUnit: Int,
        runtimeMs: Long,
        rateValue: Int?,
        settings: KgObject = KgObject(),
    ): List<Arrival> {
        val helper = load(
            """"nbRateUnits":$nbUnit,"pauseType":"rate","timeout":5,"timeoutUnits":"seconds","rate":$limit,"rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false""",
            settings
        )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        val possibleMaxMessageCount = ceil(limit * (runtimeMs / 1000.0) + limit).toInt()
        for (i in 0..possibleMaxMessageCount) helper.send("""{"payload":$i,"rate":$rateValue}""")
        advanceTimeBy(runtimeMs)
        val result = arrivals.toList()
        helper.unload()
        assertTrue(result.size < possibleMaxMessageCount)
        result.forEachIndexed { j, a -> a.payload shouldBe n(j) }
        return result
    }

    @Test
    fun `limits the message rate to 1 per second`() = runTest {
        genericRateLimitSECONDSTest(1, 1, 1500, null).map { it.time } shouldBe listOf(0L, 1000L)
    }

    @Test
    fun `limits the message rate to 1 per 2 seconds`() = runTest {
        genericRateLimitSECONDSTest(1, 2, 3000, null).map { it.time } shouldBe listOf(0L, 2000L)
    }

    @Test
    fun `limits the message rate to 2 per seconds, 2 seconds`() = runTest {
        genericRateLimitSECONDSTest(2, 1, 2100, null).map { it.time } shouldBe listOf(0L, 500L, 1000L, 1500L, 2000L)
    }

    @Test
    fun `limits the message rate using msg_rate`() = runTest {
        val settings = KgObject().also { it["nodeMessageBufferMaxLength"] = n(3) }
        genericRateLimitSECONDSTest(1, 1, 1500, 2000, settings).map { it.time } shouldBe listOf(0L, 1000L)
    }

    // ---- rate limit (drop) --------------------------------------------------------------------------------------

    /**
     * Port of `dropRateLimitSECONDSTest`. As in the JS spec, the delayed sends capture the loop variable by reference,
     * so all of them carry `possibleMaxMessageCount + 1` and the last one `possibleMaxMessageCount + 2`.
     * Returns the payloads received on the first and second output.
     */
    private suspend fun TestScope.dropRateLimitSECONDSTest(
        limit: Int,
        nbUnit: Int,
        runtimeMs: Long,
        rateValue: Int?,
        sendIntermediate: Boolean = false,
        settings: KgObject = KgObject(),
    ): Pair<List<Int>, List<Int>> {
        val outputs = if (sendIntermediate) 2 else 1
        val helper = load(
            """"pauseType":"rate","timeout":5,"nbRateUnits":$nbUnit,"timeoutUnits":"seconds","rate":$limit,"rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":true,"outputs":$outputs""",
            settings
        )
        val first = recordArrivals(helper.helperNode("helperNode1"))
        val second = recordArrivals(helper.helperNode("helperNode2"))
        val rate = 1000.0 / limit + 10
        val possibleMaxMessageCount = ceil(limit * (runtimeMs / 1000.0) + limit).toInt()
        helper.send("""{"payload":0,"rate":$rateValue}""")
        var i = possibleMaxMessageCount + 1
        for (k in 1..possibleMaxMessageCount) {
            after(2 * ((rate * k) / possibleMaxMessageCount)) {
                helper.send("""{"payload":$i}""")
            }
        }
        after(runtimeMs - 300) { helper.send("""{"payload":${++i}}""") }
        advanceTimeBy(runtimeMs)
        val result = first.map { it.payload.toJsNumber().toInt() } to second.map { it.payload.toJsNumber().toInt() }
        helper.unload()
        val received = result.first
        assertTrue(received.size < possibleMaxMessageCount + 1)
        assertTrue(received.size > 2)
        received[0] shouldBe 0
        assertTrue(received.zipWithNext().any { (a, b) -> b - a > 1 })
        if (sendIntermediate) assertTrue(result.second.isNotEmpty()) else result.second.size shouldBe 0
        return result
    }

    @Test
    fun `limits the message rate to 1 per second, 4 seconds, with drop`() = runTest {
        dropRateLimitSECONDSTest(1, 1, 4000, null).first shouldBe listOf(0, 6, 7)
    }

    @Test
    fun `limits the message rate to 1 per 2 seconds, 4 seconds, with drop`() = runTest {
        dropRateLimitSECONDSTest(1, 2, 4500, null).first shouldBe listOf(0, 7, 8)
    }

    @Test
    fun `limits the message rate to 2 per second, 5 seconds, with drop`() = runTest {
        dropRateLimitSECONDSTest(2, 1, 5000, null).first shouldBe listOf(0, 13, 13, 14)
    }

    @Test
    fun `limits the message rate to 2 per second, 5 seconds, with drop, 2nd output`() = runTest {
        dropRateLimitSECONDSTest(2, 1, 5000, null, sendIntermediate = true) shouldBe
            (listOf(0, 13, 13, 14) to List(10) { 13 })
    }

    @Test
    fun `limits the message rate with drop using msg_rate`() = runTest {
        val settings = KgObject().also { it["nodeMessageBufferMaxLength"] = n(3) }
        dropRateLimitSECONDSTest(2, 1, 5000, 1000, settings = settings).first shouldBe listOf(0, 13, 13, 14)
    }

    // ---- variable and random delay ------------------------------------------------------------------------------

    private suspend fun TestScope.variableDelayTest(from: String, to: String, unit: String, delay: Int?): Long {
        val helper =
            load(
                """"pauseType":"delayv","timeout":0.5,"timeoutUnits":"seconds","rate":"1","rateUnits":"second","randomFirst":"$from","randomLast":"$to","randomUnits":"$unit","drop":false"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":"delayMe","delay":$delay}""")
        advanceTimeBy(1000)
        arrivals.size shouldBe 1
        helper.unload()
        val time = arrivals[0].time
        assertTrue(time >= from.toLong() && time <= to.toLong(), "$time not in $from..$to")
        return time
    }

    @Test
    fun `variable delay set by msg_delay the message in milliseconds`() = runTest {
        variableDelayTest("200", "300", "milliseconds", 250) shouldBe 250
    }

    @Test
    fun `variable delay is the default if msg_delay not specified`() = runTest {
        variableDelayTest("450", "550", "milliseconds", null) shouldBe 500
    }

    /** Node.js runs `setTimeout(fn, 0)` after 1 ms. */
    @Test
    fun `variable delay is zero if msg_delay is zero`() = runTest {
        variableDelayTest("0", "20", "milliseconds", 0) shouldBe
            1
    }

    @Test
    fun `variable delay is zero if msg_delay is negative`() = runTest {
        variableDelayTest("0", "20", "milliseconds", -250) shouldBe 1
    }

    private suspend fun TestScope.randomDelayTest(from: String, to: String, unit: String, fromMs: Long, toMs: Long) {
        val helper =
            load(
                """"pauseType":"random","timeout":5,"timeoutUnits":"seconds","rate":"1","rateUnits":"second","randomFirst":$from,"randomLast":$to,"randomUnits":"$unit","drop":false"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":"delayMe"}""")
        advanceTimeBy(toMs + 1)
        arrivals.size shouldBe 1
        helper.unload()
        assertTrue(arrivals[0].time in fromMs..toMs, "${arrivals[0].time} not in $fromMs..$toMs")
    }

    @Test fun `randomly delays the message in seconds`() = runTest {
        randomDelayTest("0.4", "0.8", "seconds", 400, 800)
    }

    @Test fun `randomly delays the message in milliseconds`() = runTest {
        randomDelayTest("\"400\"", "\"800\"", "milliseconds", 400, 800)
    }

    @Test fun `randomly delays the message in minutes`() = runTest {
        randomDelayTest("0.0066", "0.0133", "minutes", 396, 798)
    }

    @Test fun `delays the message in hours 2`() = runTest {
        randomDelayTest("0.000111111", "0.000222222", "hours", 399, 800)
    }

    @Test fun `delays the message in days 2`() = runTest {
        randomDelayTest("0.0000046296", "0.0000092593", "days", 399, 801)
    }

    // ---- queue / timed ------------------------------------------------------------------------------------------

    private fun Arrival.summary() = "${msg["topic"].let {
        (it as? KgString)?.value
    }}:${payload.toJsNumber().toInt()}@$time"

    @Test
    fun `handles delay queue`() = runTest {
        val helper =
            load(
                """"nbRateUnits":"1","pauseType":"queue","timeout":1,"timeoutUnits":"seconds","rate":4,"rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        after(275) {
            helper.send("""{"payload":1}""")
            helper.send("""{"payload":1,"topic":"A"}""")
            helper.send("""{"payload":1,"topic":"B"}""")
            helper.send("""{"payload":2,"topic":"A"}""")
            helper.send("""{"payload":3,"topic":"A"}""")
            helper.send("""{"payload":2}""")
            helper.send("""{"payload":4,"topic":"A"}""")
        }
        advanceTimeBy(1500)
        arrivals.map { it.summary() } shouldBe listOf("_none_:2@500", "A:4@750", "B:1@1000")
        helper.unload()
    }

    @Test
    fun `handles timed queue`() = runTest {
        val helper =
            load(
                """"pauseType":"timed","timeout":1,"timeoutUnits":"seconds","rate":2,"rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":1}""")
        helper.send("""{"payload":1,"topic":"A"}""")
        helper.send("""{"payload":1,"topic":"B"}""")
        helper.send("""{"payload":2,"topic":"A"}""")
        helper.send("""{"payload":3,"topic":"A"}""")
        helper.send("""{"payload":2}""")
        helper.send("""{"payload":4,"topic":"A"}""")
        advanceTimeBy(1500)
        arrivals.map { it.summary() } shouldBe listOf("_none_:2@500", "A:4@500", "B:1@500")
        helper.unload()
    }

    // ---- flush / reset ------------------------------------------------------------------------------------------

    private val delay1s = """"pauseType":"delay","timeout":1,"timeoutUnits":"seconds","rate":2,"rateUnits":"second"""" +
        ""","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""
    private val rate2 = """"pauseType":"rate","timeout":1,"timeoutUnits":"seconds","rate":2,"rateUnits":"second","r""" +
        """andomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""
    private val rate1 = """"pauseType":"rate","timeout":1,"timeoutUnits":"seconds","rate":1,"rateUnits":"second","r""" +
        """andomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""

    /** Sends the messages one after another (the spec's chain of `setImmediate`s). */
    private fun NodeTestHelper.sendAll(vararg json: String) = json.forEach { send(it) }

    @Test
    fun `can flush delay queue`() = runTest {
        val helper = load(delay1s)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"flush":true}"""
        )
        advanceTimeBy(2000)
        arrivals.map { it.summary() } shouldBe listOf("foo:1@0", "bar:1@0", "bar:1@0", "bar:1@0", "bar:1@0")
        helper.unload()
    }

    @Test
    fun `can part flush delay queue`() = runTest {
        val helper = load(delay1s)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"boo"}""",
            """{"payload":1,"topic":"boo"}""",
            """{"flush":2}"""
        )
        after(200) { helper.send("""{"flush":1}""") }
        after(400) { helper.send("""{"flush":4}""") }
        advanceTimeBy(2000)
        arrivals.map { it.summary() } shouldBe listOf("foo:1@0", "foo:1@0", "bar:1@200", "boo:1@400", "boo:1@400")
        helper.unload()
    }

    @Test
    fun `can reset delay queue`() = runTest {
        val helper = load(delay1s)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"reset":true}"""
        )
        advanceTimeBy(2000)
        arrivals.size shouldBe 0
        helper.unload()
    }

    @Test
    fun `can flush rate limit queue`() = runTest {
        val helper = load(rate2)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"flush":true}"""
        )
        advanceTimeBy(100)
        arrivals.map { it.summary() } shouldBe listOf("foo:1@0", "bar:1@0", "bar:1@0", "bar:1@0", "bar:1@0")
        helper.unload()
    }

    @Test
    fun `can part flush rate limit queue`() = runTest {
        val helper = load(rate2)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"boo"}""",
            """{"flush":2}"""
        )
        after(200) { helper.send("""{"flush":1}""") }
        after(400) { helper.send("""{"flush":4}""") }
        advanceTimeBy(450)
        arrivals.map { it.summary() } shouldBe listOf("foo:1@0", "foo:1@0", "foo:1@0", "bar:1@200", "boo:1@400")
        helper.unload()
    }

    @Test
    fun `can part flush and reset rate limit queue`() = runTest {
        val helper =
            load(
                """"pauseType":"rate","timeout":1,"timeoutUnits":"seconds","rate":1,"rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false,"allowrate":false,"outputs":1"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":1,"topic":"foo"}""")
        after(10) { helper.send("""{"payload":2,"topic":"far"}""") }
        after(20) { helper.send("""{"payload":3,"topic":"boo"}""") }
        after(30) { helper.send("""{"payload":4,"topic":"bar"}""") }
        after(200) { helper.send("""{"flush":2,"reset":true}""") }
        after(300) { helper.send("""{"payload":5,"topic":"fob"}""") }
        after(400) { helper.send("""{"flush":1,"reset":true}""") }
        advanceTimeBy(3000)
        // "bar" is dropped by the first reset; the spec only checks foo and fob.
        arrivals.map { it.summary() } shouldBe listOf("foo:1@0", "far:2@200", "boo:3@200", "fob:5@400")
        helper.unload()
    }

    @Test
    fun `can full flush and reset rate limit queue`() = runTest {
        val helper =
            load(
                """"pauseType":"rate","timeout":1,"timeoutUnits":"seconds","rate":1,"rateUnits":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false,"allowrate":false,"outputs":1"""
            )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":1,"topic":"foo"}""")
        after(10) { helper.send("""{"payload":2,"topic":"far"}""") }
        after(20) { helper.send("""{"payload":3,"topic":"boo"}""") }
        after(30) { helper.send("""{"payload":4,"topic":"bar"}""") }
        after(200) { helper.send("""{"payload":5,"topic":"last","flush":true,"reset":true}""") }
        after(300) { helper.send("""{"payload":6,"topic":"fob"}""") }
        after(400) { helper.send("""{"flush":1,"reset":true}""") }
        advanceTimeBy(3000)
        arrivals.map { it.summary() } shouldBe
            listOf("foo:1@0", "far:2@200", "boo:3@200", "bar:4@200", "last:5@200", "fob:6@400")
        arrivals[4].msg.containsKey("reset") shouldBe false
        helper.unload()
    }

    @Test
    fun `can part push to front of rate limit queue`() = runTest {
        val helper = load(rate1)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"aoo"}""",
            """{"payload":1,"topic":"boo"}""",
            """{"payload":1,"topic":"coo","toFront":true}""",
            """{"payload":1,"topic":"doo","toFront":true,"flush":1}""",
            """{"payload":1,"topic":"eoo","toFront":true}""",
            """{"flush":1}"""
        )
        after(200) { helper.send("""{"flush":1}""") }
        after(400) { helper.send("""{"flush":4}""") }
        advanceTimeBy(450)
        arrivals.map { it.summary() } shouldBe listOf("aoo:1@0", "doo:1@0", "eoo:1@0", "coo:1@200", "boo:1@400")
        helper.unload()
    }

    @Test
    fun `can reset rate limit queue`() = runTest {
        val helper = load(rate2)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1,"topic":"foo"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"payload":1,"topic":"bar"}""",
            """{"reset":true}"""
        )
        advanceTimeBy(2000)
        arrivals.map { it.summary() } shouldBe listOf("foo:1@0")
        helper.unload()
    }

    // ---- burst --------------------------------------------------------------------------------------------------

    private val burst3 = """"pauseType":"burst","timeout":1,"timeoutUnits":"seconds","rate":3,"nbRateUnits":1,"rate""" +
        """Units":"second","randomFirst":"1","randomLast":"5","randomUnits":"seconds","drop":false"""

    @Test
    fun `can handle a burst in burst mode`() = runTest {
        val helper = load(burst3)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1}""",
            """{"payload":2}""",
            """{"payload":3}""",
            """{"payload":4}""",
            """{"payload":5}"""
        )
        advanceTimeBy(700)
        arrivals.map { it.payload } shouldBe listOf(n(1), n(2), n(3))
        helper.unload()
    }

    @Test
    fun `can reset a burst in burst mode`() = runTest {
        val helper = load(burst3)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1}""",
            """{"payload":2}""",
            """{"payload":3}""",
            """{"payload":4}""",
            """{"payload":5}""",
            """{"reset":true}""",
            """{"payload":6}"""
        )
        advanceTimeBy(700)
        arrivals.map { it.payload } shouldBe listOf(n(1), n(2), n(3), n(6))
        helper.unload()
    }

    @Test
    fun `sending a msg with reset to empty queue doesnt send anything`() = runTest {
        val helper = load(rate2)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.send("""{"payload":1,"topic":"foo","reset":true}""")
        advanceTimeBy(250)
        arrivals.size shouldBe 0
        helper.unload()
    }

    // ---- messaging API ------------------------------------------------------------------------------------------

    /**
     * Port of `mapiDoneTestHelper`: complete events (done) of the delay node, as payload@time. Unlike the spec
     * (which stops after the expected number), this returns all of them, so Node-RED's repeated `done` calls for
     * flush/reset messages show up.
     */
    private suspend fun TestScope.mapiDone(
        pauseType: String,
        drop: Boolean,
        vararg msgs: String,
        runMs: Long = 2500,
    ): List<String> {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(DelayNode.type, ForwardingNodes.complete),
            """[{"id":"delayNode1","type":"delay","name":"delayNode","pauseType":"$pauseType","timeout":"1","timeoutUnits":"seconds",
                 "rate":"1","nbRateUnits":"1","rateUnits":"second","randomFirst":"950","randomLast":"1050","randomUnits":"milliseconds",
                 "drop":$drop,"wires":[[]]},
                {"id":"completeNode1","type":"complete","scope":["delayNode1"],"uncaught":false,"wires":[["helperNode1"]]},
                {"id":"helperNode1","type":"helper","wires":[[]]}]"""
        )
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        msgs.forEach { helper.send(it) }
        advanceTimeBy(runMs)
        val result = arrivals.map { "${it.payload.toJsNumber().toInt()}@${it.time}" }
        helper.unload()
        return result
    }

    @Test
    fun `calls done when queued message is emitted (type - delay)`() = runTest {
        mapiDone("delay", false, """{"payload":1}""") shouldBe listOf("1@1000")
    }

    @Test
    fun `calls done when queued message is emitted (type - delayv)`() = runTest {
        mapiDone("delayv", false, """{"payload":1,"delay":1000}""") shouldBe listOf("1@1000")
    }

    @Test
    fun `calls done when queued message is emitted (type - delay) 2`() = runTest {
        val result = mapiDone("random", false, """{"payload":1}""")
        result.size shouldBe 1
        assertTrue(result[0].substringAfter("@").toLong() in 950..1050)
    }

    @Test
    fun `calls done when queued message is cleared (type - delay)`() = runTest {
        mapiDone("delay", false, """{"payload":1}""", """{"payload":2,"reset":true}""") shouldBe listOf("1@0", "2@0")
    }

    @Test
    fun `calls done when queued message is cleared (type - delayv)`() = runTest {
        mapiDone("delayv", false, """{"payload":1,"delay":1000}""", """{"payload":2,"reset":true}""") shouldBe
            listOf("1@0", "2@0")
    }

    @Test
    fun `calls done when queued message is cleared (type - random)`() = runTest {
        mapiDone("random", false, """{"payload":1}""", """{"payload":2,"reset":true}""") shouldBe listOf("1@0", "2@0")
    }

    @Test
    fun `calls done when queued message is flushed (type - delay)`() = runTest {
        mapiDone("delay", false, """{"payload":1}""", """{"payload":2,"flush":true}""") shouldBe
            listOf("1@0", "2@0", "2@0")
    }

    @Test
    fun `calls done when queued message is flushed (type - delayv)`() = runTest {
        mapiDone("delayv", false, """{"payload":1,"delay":1000}""", """{"payload":2,"flush":true}""") shouldBe
            listOf("1@0", "2@0", "2@0")
    }

    @Test
    fun `calls done when queued message is flushed (type - random)`() = runTest {
        mapiDone("random", false, """{"payload":1}""", """{"payload":2,"flush":true}""") shouldBe
            listOf("1@0", "2@0", "2@0")
    }

    @Test
    fun `calls done when rated message is emitted (drop - false)`() = runTest {
        mapiDone("rate", false, """{"payload":1}""", """{"payload":2}""") shouldBe listOf("1@0", "2@1000")
    }

    @Test
    fun `calls done when rated message is emitted (drop - true)`() = runTest {
        mapiDone("rate", true, """{"payload":1}""", """{"payload":2}""") shouldBe listOf("1@0", "2@0")
    }

    @Test
    fun `calls done when rated message is flushed`() = runTest {
        mapiDone("rate", false, """{"payload":1}""", """{"payload":2}""", """{"payload":3,"flush":true}""") shouldBe
            listOf("1@0", "2@0", "3@0", "3@0")
    }

    @Test
    fun `calls done when queued messages are sent (queue)`() = runTest {
        mapiDone("queue", false, """{"payload":1,"topic":"A"}""", """{"payload":2,"topic":"B"}""") shouldBe
            listOf("1@1000", "2@2000")
    }

    @Test
    fun `calls done when queued messages are sent (timed)`() = runTest {
        mapiDone("timed", false, """{"payload":1,"topic":"a"}""", """{"payload":2,"topic":"b"}""") shouldBe
            listOf("1@1000", "2@1000")
    }

    @Test
    fun `calls done when queue is reset (queue-timed)`() = runTest {
        mapiDone("timed", false, """{"payload":1,"topic":"a"}""", """{"payload":2,"reset":true}""") shouldBe
            listOf("1@0", "2@0", "2@0")
    }

    @Test
    fun `calls done when queue is flushed (queue-timed)`() = runTest {
        mapiDone("timed", false, """{"payload":1,"topic":"a"}""", """{"payload":2,"flush":true}""") shouldBe
            listOf("1@0", "2@0", "2@0")
    }

    // ---- additional cases (not in the JS spec) ------------------------------------------------------------------

    @Test
    fun `rate limit queue reports too many pending messages and drops the queue`() = runTest {
        val settings = KgObject().also { it["nodeMessageBufferMaxLength"] = n(2) }
        val helper = load(rate1, settings)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1}""",
            """{"payload":2}""",
            """{"payload":3}""",
            """{"payload":4}""",
            """{"payload":5}"""
        )
        advanceTimeBy(3500)
        arrivals.map { "${it.payload.toJsNumber().toInt()}@${it.time}" } shouldBe listOf("1@0", "5@1000")
        helper.calls("delayNode1").errors.map { it.message to it.msg?.get("payload") } shouldBe
            listOf("delay.errors.too-many" to n(4))
        helper.unload()
    }

    @Test
    fun `burst mode recovers after the period and reports status`() = runTest {
        val helper = load(""""pauseType":"burst","rate":2,"nbRateUnits":1,"rateUnits":"second","outputs":2""")
        val first = recordArrivals(helper.helperNode("helperNode1"))
        val second = recordArrivals(helper.helperNode("helperNode2"))
        helper.sendAll("""{"payload":1}""", """{"payload":2}""", """{"payload":3}""")
        after(1000) { helper.send("""{"payload":4}""") }
        advanceTimeBy(1500)
        first.map { "${it.payload.toJsNumber().toInt()}@${it.time}" } shouldBe listOf("1@0", "2@0", "4@1000")
        second.map { it.payload } shouldBe listOf(n(3))
        helper.calls("delayNode1").statuses.map { "${it.fill}/${it.shape}" } shouldBe
            listOf("green/ring", "red/dot", "green/ring")
        helper.unload()
    }

    @Test
    fun `rate limit with drop restarts after reset`() = runTest {
        val helper = load(""""pauseType":"rate","rate":1,"nbRateUnits":1,"rateUnits":"second","drop":true""")
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll(
            """{"payload":1}""",
            """{"payload":2}""",
            """{"reset":true}""",
            """{"payload":3}""",
            """{"payload":4}"""
        )
        advanceTimeBy(100)
        arrivals.map { it.payload } shouldBe listOf(n(1), n(3))
        helper.unload()
    }

    @Test
    fun `rate limit flush of an empty queue stops the interval`() = runTest {
        val helper = load(rate1)
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll("""{"payload":1}""", """{"flush":true}""")
        after(100) { helper.send("""{"payload":2}""") }
        advanceTimeBy(500)
        arrivals.map { "${it.payload.toJsNumber().toInt()}@${it.time}" } shouldBe listOf("1@0", "2@100")
        helper.unload()
    }

    @Test
    fun `topic queue switches to the rate limit tick when msg_rate changes it`() = runTest {
        val helper = load(""""pauseType":"queue","rate":1,"nbRateUnits":1,"rateUnits":"second","allowrate":true""")
        val arrivals = recordArrivals(helper.helperNode("helperNode1"))
        helper.sendAll("""{"payload":1,"topic":"a"}""", """{"payload":2,"topic":"b","rate":100}""")
        advanceTimeBy(1500)
        // the rate-limit tick stops itself once the queue is empty and is never restarted (Node-RED quirk)
        helper.send("""{"payload":3,"topic":"c"}""")
        advanceTimeBy(1500)
        arrivals.map { "${it.payload.toJsNumber().toInt()}@${it.time}" } shouldBe listOf("1@100", "2@200")
        helper.unload()
    }
}
