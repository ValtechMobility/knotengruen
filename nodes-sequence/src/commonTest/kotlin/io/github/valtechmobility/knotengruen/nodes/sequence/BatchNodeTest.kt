// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/sequence/19-batch_spec.js`. */
class BatchNodeTest {
    private fun flow(props: String) =
        """[{"id":"n1","type":"batch","name":"BatchNode",$props,"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""

    /** `check_data`: the received messages form the [results] sequences (payloads, shared parts.id, index, count). */
    private fun checkData(messages: List<KgObject>, results: List<List<Any?>>) {
        val expected = results.sumOf { it.size }
        (messages.size >= expected) shouldBe true
        messages.toSet().size shouldBe messages.size
        var k = 0
        for (seq in results) {
            val id = (messages[k]["parts"] as KgObject)["id"]
            seq.forEachIndexed { i, v ->
                val msg = messages[k++]
                json(msg["payload"]) shouldBe json(KgValue.of(v))
                val parts = msg["parts"] as KgObject
                parts["id"] shouldBe id
                parts["index"] shouldBe KgNumber(i.toDouble())
                parts["count"] shouldBe KgNumber(seq.size.toDouble())
            }
        }
    }

    private suspend fun TestScope.checkCount(props: String, results: List<List<Any?>>) {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(props))
        for (i in 0 until 6) helper.node("n1").receive(msgOf("""{"payload":$i,"parts":{"count":6,"index":$i}}"""))
        advanceUntilIdle()
        checkData(helper.helper("n2").messages, results)
        helper.unload()
    }

    /** `check_interval`: sends payloads 0..3 every [delayMs], then lets [runMs] of virtual time pass. */
    private suspend fun TestScope.checkInterval(props: String, results: List<List<Any?>>, delayMs: Long, runMs: Long) {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(props))
        val sender = launch {
            for (i in 0 until 4) {
                delay(delayMs)
                helper.node("n1").receive(msgOf("""{"payload":$i}"""))
            }
        }
        advanceTimeBy(runMs)
        sender.join()
        checkData(helper.helper("n2").messages, results)
        helper.unload()
    }

    private suspend fun TestScope.checkConcat(props: String, results: List<List<Any?>>, inputs: List<List<Any>>) {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(props))
        inputs.forEach { helper.node("n1").receive(concatMsg(it)) }
        advanceUntilIdle()
        checkData(helper.helper("n2").messages, results)
        helper.unload()
    }

    private fun concatMsg(d: List<Any>) =
        msgOf("""{"topic":"${d[0]}","payload":${d[1]},"parts":{"id":"${d[0]}","index":${d[2]},"count":${d[3]}}}""")

    private val countProps = """"overlap":0,"interval":10,"allowEmptySequence":false,"topics":[]"""
    private val intervalProps = """"mode":"interval","count":0,"overlap":0,"topics":[]"""
    private fun concatProps(vararg topics: String) =
        """"mode":"concat","count":0,"overlap":0,"interval":1,"allowEmptySequence":false,"topics":[${topics.joinToString(
            ","
        ) {
            """{"topic":"$it"}"""
        }}]"""

    @Test
    fun `should be loaded with defaults`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(""""x":1"""))
        helper.node("n1").name shouldBe "BatchNode"
        helper.unload()
    }

    // mode: count

    @Test
    fun `should create seq with count`() = runTest {
        checkCount(""""mode":"count","count":2,$countProps""", listOf(listOf(0, 1), listOf(2, 3), listOf(4, 5)))
    }

    @Test
    fun `should create seq with count (more sent than count)`() = runTest {
        checkCount(""""mode":"count","count":4,$countProps""", listOf(listOf(0, 1, 2, 3)))
    }

    @Test
    fun `should create seq with count and terminate early if parts honoured`() = runTest {
        checkCount(
            """"mode":"count","count":4,"honourParts":true,$countProps""",
            listOf(listOf(0, 1, 2, 3), listOf(4, 5))
        )
    }

    @Test
    fun `should create seq with count and overlap`() = runTest {
        checkCount(
            """"mode":"count","count":3,"overlap":2,"interval":10,"allowEmptySequence":false,"topics":[]""",
            listOf(listOf(0, 1, 2), listOf(1, 2, 3), listOf(2, 3, 4), listOf(3, 4, 5))
        )
    }

    private suspend fun TestScope.tooMany(props: String, inputs: List<KgObject>) {
        val settings = KgObject()
        val helper = NodeTestHelper(this, settings)
        helper.loadFlow(flow(props))
        settings["nodeMessageBufferMaxLength"] = KgNumber(2.0)
        inputs.forEach { helper.node("n1").receive(it) }
        advanceTimeBy(150)
        val evt = helper.logs.first { it.type == "batch" }
        evt.id shouldBe "n1"
        evt.msg shouldBe "batch.too-many"
        helper.unload()
    }

    @Test
    fun `should handle too many pending messages (count)`() = runTest {
        tooMany(""""mode":"count","count":5,$countProps""", (0 until 3).map { msgOf("""{"payload":$it}""") })
    }

    @Test
    fun `should handle reset (count)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            flow(""""mode":"count","count":2,"overlap":0,"interval":0,"allowEmptySequence":false,"topics":[]""")
        )
        listOf(
            """{"payload":0}""",
            """{"payload":1}""",
            """{"payload":2}""",
            """{"payload":3,"reset":true}""",
            """{"payload":4}""",
            """{"payload":5}"""
        )
            .forEach { helper.node("n1").receive(msgOf(it)) }
        advanceUntilIdle()
        checkData(helper.helper("n2").messages, listOf(listOf(0, 1), listOf(4, 5)))
        helper.unload()
    }

    // mode: interval

    @Test
    fun `should create seq with interval`() = runTest {
        checkInterval(
            """"interval":1,"allowEmptySequence":false,$intervalProps""",
            listOf(listOf(0, 1), listOf(2, 3)),
            450,
            2100
        )
    }

    @Test
    fun `should create seq with interval (in float)`() = runTest {
        checkInterval(
            """"interval":0.5,"allowEmptySequence":false,$intervalProps""",
            listOf(listOf(0, 1), listOf(2, 3)),
            225,
            1100
        )
    }

    @Test
    fun `should create seq with interval & not send empty seq`() = runTest {
        checkInterval(
            """"interval":1,"allowEmptySequence":false,$intervalProps""",
            listOf(listOf(0), listOf(1), listOf(2), listOf(3)),
            1300,
            6100
        )
    }

    @Test
    fun `should create seq with interval & send empty seq`() = runTest {
        checkInterval(
            """"interval":1,"allowEmptySequence":true,$intervalProps""",
            listOf(listOf(null), listOf(0), listOf(1), listOf(2), listOf(null), listOf(3)),
            1300,
            6100
        )
    }

    @Test
    fun `should handle too many pending messages (interval)`() = runTest {
        tooMany(
            """"interval":1,"allowEmptySequence":false,$intervalProps""",
            (0 until 3).map {
                msgOf("""{"payload":$it}""")
            }
        )
    }

    @Test
    fun `should handle reset (interval)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(""""interval":1,"allowEmptySequence":false,$intervalProps"""))
        val n1 = helper.node("n1")
        launch {
            for (i in 0 until 3) {
                delay(400)
                n1.receive(msgOf("""{"payload":$i}"""))
            }
            delay(10)
            n1.receive(msgOf("""{"payload":"3","reset":true}"""))
            for (i in 4 until 7) {
                delay(400)
                n1.receive(msgOf("""{"payload":$i}"""))
            }
        }
        advanceTimeBy(2300)
        checkData(helper.helper("n2").messages, listOf(listOf(0, 1), listOf(4, 5)))
        helper.unload()
    }

    // mode: concat

    @Test
    fun `should concat two seq (series)`() = runTest {
        checkConcat(
            concatProps("TA", "TB"),
            listOf(listOf(2, 3, 0, 1)),
            listOf(listOf("TB", 0, 0, 2), listOf("TB", 1, 1, 2), listOf("TA", 2, 0, 2), listOf("TA", 3, 1, 2))
        )
    }

    @Test
    fun `should concat two seq (mixed)`() = runTest {
        checkConcat(
            concatProps("TA", "TB"),
            listOf(listOf(2, 3, 0, 1)),
            listOf(listOf("TA", 2, 0, 2), listOf("TB", 0, 0, 2), listOf("TA", 3, 1, 2), listOf("TB", 1, 1, 2))
        )
    }

    @Test
    fun `should concat three seq`() = runTest {
        checkConcat(
            concatProps("TA", "TB", "TC"),
            listOf(listOf(2, 3, 0, 1, 4)),
            listOf(
                listOf("TC", 4, 0, 1),
                listOf("TB", 0, 0, 2),
                listOf("TB", 1, 1, 2),
                listOf("TA", 2, 0, 2),
                listOf("TA", 3, 1, 2)
            )
        )
    }

    @Test
    fun `should concat same seq`() = runTest {
        checkConcat(
            concatProps("TA", "TA"),
            listOf(listOf(9, 8, 9, 8)),
            listOf(listOf("TA", 9, 0, 2), listOf("TA", 8, 1, 2))
        )
    }

    @Test
    fun `should handle too many pending messages (concat)`() = runTest {
        tooMany(
            concatProps("TA", "TB"),
            (0 until 3).flatMap { i ->
                listOf(
                    msgOf("""{"payload":$i,"topic":"TA","parts":{"index":$i,"count":3,"id":"A"}}"""),
                    msgOf("""{"payload":$i,"topic":"TB","parts":{"index":$i,"count":3,"id":"B"}}""")
                )
            }
        )
    }

    @Test
    fun `should handle reset (concat)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(concatProps("TA", "TB")))
        listOf(listOf("TB", 0, 0, 2), listOf("TA", 1, 0, 2)).forEach { helper.node("n1").receive(concatMsg(it)) }
        helper.node("n1").receive(msgOf("""{"reset":true}"""))
        listOf(listOf("TB", 0, 0, 2), listOf("TB", 1, 1, 2), listOf("TA", 2, 0, 2), listOf("TA", 3, 1, 2))
            .forEach { helper.node("n1").receive(concatMsg(it)) }
        advanceUntilIdle()
        checkData(helper.helper("n2").messages, listOf(listOf(2, 3, 0, 1)))
        helper.unload()
    }

    // configuration errors (not in the spec)

    @Test
    fun `reports invalid count and overlap and unexpected modes`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"b1","type":"batch","mode":"count","count":2,"overlap":2,"wires":[["n2"]]},
                {"id":"b2","type":"batch","mode":"nope","wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        helper.node("b1").receive(msgOf("""{"payload":1}"""))
        helper.node("b2").receive(msgOf("""{"payload":1}"""))
        advanceUntilIdle()
        helper.helper("n2").messages.size shouldBe 0
        helper.errorCalls.map { it.first to it.second.message } shouldBe
            listOf("b1" to "batch.count.invalid", "b2" to "batch.unexpected")
        helper.unload()
    }

    @Test
    fun `concat mode rejects messages without parts and ignores other topics`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(concatProps("TA")))
        helper.node("n1").receive(msgOf("""{"topic":"TA","payload":1}"""))
        helper.node("n1").receive(msgOf("""{"topic":"TX","payload":1}"""))
        advanceUntilIdle()
        helper.errorCalls.map { it.second.message } shouldBe listOf("batch.no-parts")
        helper.unload()
    }
}
