// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/sequence/18-sort_spec.js` (JSONata key cases: see task log). */
class SortNodeTest {
    private fun flow(order: String, asNum: Boolean, extra: String) =
        """[{"id":"n1","type":"sort","order":"$order","as_num":$asNum,$extra"wires":[["n2"]]},{"id":"n2","type":"helper"}]"""

    private fun strings(vararg s: String) = KgArray(s.map { KgString(it) as KgValue }.toMutableList())

    /** `check_sort0`: sorts the array in msg.[target]. */
    private suspend fun TestScope.checkSort0(
        order: String,
        asNum: Boolean,
        target: String,
        dataIn: List<String>,
        dataOut: List<String>,
    ) {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            flow(order, asNum, """"target":"$target","targetType":"msg","msgKey":"","msgKeyType":"elem",""")
        )
        helper.node("n1").receive(KgObject().also { it[target] = strings(*dataIn.toTypedArray()) })
        advanceUntilIdle()
        json(helper.helper("n2").messages.single()[target]) shouldBe json(strings(*dataOut.toTypedArray()))
        helper.unload()
    }

    /** `check_sort1`: sorts a message sequence by msg.[key]. */
    private suspend fun TestScope.checkSort1(
        order: String,
        asNum: Boolean,
        key: String,
        dataIn: List<String>,
        dataOut: List<String>,
    ) {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow(order, asNum, """"targetType":"seq","seqKey":"$key","seqKeyType":"msg","""))
        dataIn.forEachIndexed { i, v ->
            helper.node("n1").receive(
                KgObject().also {
                    it["parts"] = msgOf("""{"id":"X","index":$i,"count":${dataIn.size}}""")
                    it[key] = KgString(v)
                }
            )
        }
        advanceUntilIdle()
        val out = helper.helper("n2").messages
        out.map { (it[key] as KgString).value } shouldBe dataOut
        out.map { json(it["parts"]) } shouldBe
            dataOut.indices.map { """{"id":"X","index":$it,"count":${dataOut.size}}""" }
        helper.unload()
    }

    private val dataIn = listOf("200", "4", "30", "1000")
    private val lexAsc = listOf("1000", "200", "30", "4")
    private val numAsc = listOf("4", "30", "200", "1000")

    @Test
    fun `should be loaded`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"n1","type":"sort","order":"ascending","as_num":false,"name":"SortNode","wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        helper.node("n1").name shouldBe "SortNode"
        helper.unload()
    }

    @Test fun `should sort payload (elem, not number, ascending)`() = runTest {
        checkSort0("ascending", false, "payload", dataIn, lexAsc)
    }

    @Test fun `should sort msg prop (elem, not number, ascending)`() = runTest {
        checkSort0("ascending", false, "data", dataIn, lexAsc)
    }

    @Test fun `should sort message group-payload (not number, ascending)`() = runTest {
        checkSort1("ascending", false, "payload", dataIn, lexAsc)
    }

    @Test fun `should sort message group-prop (not number, ascending)`() = runTest {
        checkSort1("ascending", false, "data", dataIn, lexAsc)
    }

    @Test fun `should sort payload (elem, not number, descending)`() = runTest {
        checkSort0("descending", false, "payload", dataIn, lexAsc.reversed())
    }

    @Test fun `should sort msg prop (elem, not number, descending)`() = runTest {
        checkSort0("descending", false, "data", dataIn, lexAsc.reversed())
    }

    @Test fun `should sort message group-payload (not number, descending)`() = runTest {
        checkSort1("descending", false, "payload", dataIn, lexAsc.reversed())
    }

    @Test fun `should sort message group-prop (not number, descending)`() = runTest {
        checkSort1("descending", false, "data", dataIn, lexAsc.reversed())
    }

    @Test fun `should sort payload (elem, number, ascending)`() = runTest {
        checkSort0("ascending", true, "payload", dataIn, numAsc)
    }

    @Test fun `should sort msg prop (elem, number, ascending)`() = runTest {
        checkSort0("ascending", true, "data", dataIn, numAsc)
    }

    @Test fun `should sort message group-payload (number, ascending)`() = runTest {
        checkSort1("ascending", true, "payload", dataIn, numAsc)
    }

    @Test fun `should sort message group-prop (number, ascending)`() = runTest {
        checkSort1("ascending", true, "data", dataIn, numAsc)
    }

    @Test fun `should sort payload (elem, number, descending)`() = runTest {
        checkSort0("descending", true, "payload", dataIn, numAsc.reversed())
    }

    @Test fun `should sort msg prop (elem, number, descending)`() = runTest {
        checkSort0("descending", true, "data", dataIn, numAsc.reversed())
    }

    @Test fun `should sort message group-payload (number, descending)`() = runTest {
        checkSort1("descending", true, "payload", dataIn, numAsc.reversed())
    }

    @Test fun `should sort message group-prop (number, descending)`() = runTest {
        checkSort1("descending", true, "data", dataIn, numAsc.reversed())
    }

    @Test
    fun `sorting by a JSONata key reports unsupported jsonata`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            flow(
                "ascending",
                false,
                """"target":"data","targetType":"msg","msgKey":"${'$'}substring(${'$'},1)","msgKeyType":"jsonata","""
            )
        )
        helper.node("n1").receive(msgOf("""{"data":["C200","A4"]}"""))
        advanceUntilIdle()
        helper.helper("n2").messages.size shouldBe 0
        helper.errorCalls.map { it.second.message } shouldBe listOf("Error: unsupported: jsonata")
        helper.unload()
    }

    @Test
    fun `should handle too many pending messages`() = runTest {
        val settings = KgObject()
        val helper = NodeTestHelper(this, settings)
        helper.loadFlow(
            flow("ascending", false, """"target":"payload","targetType":"seq","seqKey":"payload","seqKeyType":"msg",""")
        )
        settings["nodeMessageBufferMaxLength"] = KgNumber(2.0)
        for (i in 0 until 4) {
            helper.node(
                "n1"
            ).receive(msgOf("""{"payload":"V$i","parts":{"id":"X","index":$i,"count":4}}"""))
        }
        advanceTimeBy(150)
        val evt = helper.logs.first { it.type == "sort" }
        evt.id shouldBe "n1"
        evt.msg shouldBe "sort.too-many"
        helper.unload()
    }

    @Test
    fun `should clear pending messages on close`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            flow("ascending", false, """"target":"payload","targetType":"seq","seqKey":"payload","seqKeyType":"msg",""")
        )
        helper.node("n1").receive(msgOf("""{"payload":0,"parts":{"id":"X","index":0,"count":2}}"""))
        advanceTimeBy(150)
        helper.runtime.stop()
        val evt = helper.logs.first { it.type == "sort" }
        evt.id shouldBe "n1"
        evt.msg shouldBe "sort.clear"
        helper.unload()
    }

    @Test
    fun `sorts undefined elements last and keeps non-arrays unsent`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow("ascending", true, """"target":"payload","targetType":"msg","""))
        helper.node("n1").receive(
            KgObject().also {
                it["payload"] =
                    KgArray(mutableListOf(KgNumber(3.0), KgUndefined, KgNumber(1.0)))
            }
        )
        helper.node("n1").receive(msgOf("""{"payload":"not an array"}"""))
        advanceUntilIdle()
        helper.received() shouldBe listOf("""{"payload":[1,3,null]}""")
        helper.unload()
    }

    @Test
    fun `jsSort matches V8 for inconsistent comparators and sorts long arrays stably`() {
        // NaN keys compare as "less" both ways; V8 output for [3, NaN, 1, 2] ascending (as number)
        SortNode.jsSort(listOf(3.0, Double.NaN, 1.0, 2.0)) { a, b ->
            if (a == b) {
                0
            } else if (a > b) {
                1
            } else {
                -1
            }
        }
            .map { if (it.isNaN()) "NaN" else it.toInt().toString() } shouldBe listOf("1", "2", "NaN", "3")
        val long = (0 until 100).map { (it * 37) % 100 to it }
        SortNode.jsSort(long) { a, b -> (a.first / 10).compareTo(b.first / 10) } shouldBe
            long.sortedBy { it.first / 10 }
    }
}
