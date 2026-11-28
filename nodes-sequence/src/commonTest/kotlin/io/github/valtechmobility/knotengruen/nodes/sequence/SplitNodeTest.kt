// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of the `SPLIT node` part of `test/nodes/core/sequence/17-split_spec.js`. */
class SplitNodeTest {
    private suspend fun TestScope.split(flow: String, vararg inputs: KgObject): List<String> {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow)
        inputs.forEach { helper.node("sn1").receive(it) }
        advanceUntilIdle()
        return helper.received("sn2").also { helper.unload() }
    }

    private fun payloads(messages: List<String>) = messages.map { (msgOf(it)["payload"]).toJsString() }

    @Test
    fun `should be loaded`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow("""[{"id":"splitNode1","type":"split","name":"splitNode"}]""")
        helper.node("splitNode1").name shouldBe "splitNode"
        helper.unload()
    }

    @Test
    fun `should split an array into multiple messages`() = runTest {
        split(
            """[{"id":"sn1","type":"split","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"payload":[1,2,3,4]}""")
        ) shouldBe
            (0..3).map { """{"payload":${it + 1},"parts":{"id":"ID","type":"array","count":4,"len":1,"index":$it}}""" }
    }

    @Test
    fun `should split an array on a sub-property into multiple messages`() = runTest {
        split(
            """[{"id":"sn1","type":"split","property":"foo","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"foo":[1,2,3,4]}""")
        ) shouldBe
            (0..3).map {
                """{"foo":${it + 1},"parts":{"id":"ID","property":"foo","type":"array","count":4,"len":1,"index":$it}}"""
            }
    }

    @Test
    fun `should split an array into multiple messages of a specified size`() = runTest {
        split(
            """[{"id":"sn1","type":"split","wires":[["sn2"]],"arraySplt":3,"arraySpltType":"len"},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"payload":[1,2,3,4]}""")
        ) shouldBe listOf(
            """{"payload":[1,2,3],"parts":{"id":"ID","type":"array","count":2,"len":3,"index":0}}""",
            """{"payload":[4],"parts":{"id":"ID","type":"array","count":2,"len":3,"index":1}}"""
        )
    }

    @Test
    fun `should split an object into pieces`() = runTest {
        split(
            """[{"id":"sn1","type":"split","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"topic":"foo","payload":{"a":1,"b":"2","c":true}}""")
        ) shouldBe
            listOf(
                """{"topic":"foo","payload":1,"parts":{"id":"ID","type":"object","key":"a","index":0,"count":3}}""",
                """{"topic":"foo","payload":"2","parts":{"id":"ID","type":"object","key":"b","index":1,"count":3}}""",
                """{"topic":"foo","payload":true,"parts":{"id":"ID","type":"object","key":"c","index":2,"count":3}}"""
            )
    }

    @Test
    fun `should split an object sub property into pieces`() = runTest {
        val out = split(
            """[{"id":"sn1","type":"split","property":"foo.bar","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"topic":"foo","foo":{"bar":{"a":1,"b":"2","c":true}}}""")
        )
        out shouldBe listOf(
            """{"topic":"foo","foo":{"bar":1},"parts":{"id":"ID","property":"foo.bar","type":"object","key":"a","index":0,"count":3}}""",
            """{"topic":"foo","foo":{"bar":"2"},"parts":{"id":"ID","property":"foo.bar","type":"object","key":"b","index":1,"count":3}}""",
            """{"topic":"foo","foo":{"bar":true},"parts":{"id":"ID","property":"foo.bar","type":"object","key":"c","index":2,"count":3}}"""
        )
    }

    @Test
    fun `should split an object into pieces and overwrite their topics`() = runTest {
        val out = split(
            """[{"id":"sn1","type":"split","addname":"topic","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"topic":"foo","payload":{"a":1,"b":"2","c":true}}""")
        )
        out.map { msgOf(it)["topic"].toJsString() } shouldBe listOf("a", "b", "c")
        payloads(out) shouldBe listOf("1", "2", "true")
    }

    @Test
    fun `should split a string into new-lines`() = runTest {
        val out =
            split(
                """[{"id":"sn1","type":"split","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
                msgOf("""{"payload":"Da\nve\n \nCJ"}""")
            )
        payloads(out) shouldBe listOf("Da", "ve", " ", "CJ")
        out[0] shouldBe """{"payload":"Da","parts":{"id":"ID","type":"string","ch":"\n","index":0,"count":4}}"""
    }

    @Test
    fun `should split a string on a specified char`() = runTest {
        val out =
            split(
                """[{"id":"sn1","type":"split","wires":[["sn2"]],"splt":"\n"},{"id":"sn2","type":"helper"}]""",
                msgOf("""{"payload":"1\n2\n3"}""")
            )
        out shouldBe
            (0..2).map {
                """{"payload":"${it + 1}","parts":{"id":"ID","type":"string","ch":"\n","index":$it,"count":3}}"""
            }
    }

    @Test
    fun `should split a string into lengths`() = runTest {
        val out = split(
            """[{"id":"sn1","type":"split","wires":[["sn2"]],"splt":"2","spltType":"len"},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"payload":"12345678"}""")
        )
        out shouldBe listOf("12", "34", "56", "78").mapIndexed { i, p ->
            """{"payload":"$p","parts":{"id":"ID","type":"string","ch":"","len":2,"count":4,"index":$i}}"""
        }
    }

    @Test
    fun `should split a string on a specified char in stream mode`() = runTest {
        val out = split(
            """[{"id":"sn1","type":"split","wires":[["sn2"]],"splt":"\n","stream":true},{"id":"sn2","type":"helper"}]""",
            msgOf("""{"payload":"1\n2\n3\n"}"""),
            msgOf("""{"payload":"4\n5\n6\n"}""")
        )
        out shouldBe
            (0..5).map { """{"payload":"${it + 1}","parts":{"id":"ID","type":"string","ch":"\n","index":$it}}""" }
    }

    @Test
    fun `should split a buffer into lengths`() = runTest {
        val out = split(
            """[{"id":"sn1","type":"split","wires":[["sn2"]],"splt":"2","spltType":"len"},{"id":"sn2","type":"helper"}]""",
            KgObject().also { it["payload"] = KgUtil.ensureBuffer(KgString("12345678")) }
        )
        out.map { msgOf(it)["parts"].let { p -> json(p) } } shouldBe
            (0..3).map { """{"id":"ID","type":"buffer","count":4,"len":2,"index":$it}""" }
        out.map { json(msgOf(it)["payload"]) } shouldBe listOf("12", "34", "56", "78").map { s ->
            """{"type":"Buffer","data":[${s.map { it.code }.joinToString(",")}]}"""
        }
    }

    @Test
    fun `should split a buffer on another buffer (streaming)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"sn1","type":"split","wires":[["sn2"]],"splt":"[52]","spltType":"bin","stream":true},{"id":"sn2","type":"helper"}]"""
        )
        helper.node("sn1").receive(KgObject().also { it["payload"] = KgUtil.ensureBuffer(KgString("123412")) })
        helper.node("sn1").receive(KgObject().also { it["payload"] = KgUtil.ensureBuffer(KgString("341234")) })
        advanceUntilIdle()
        val msgs = helper.helper("sn2").messages
        msgs.map { (it["payload"] as KgBuffer).toJsString() } shouldBe listOf("123", "123", "123")
        msgs.map { json(it["parts"]).replace(Regex("\"id\":\"[0-9a-f]+\""), "\"id\":\"ID\"") } shouldBe
            (0..2).map { """{"id":"ID","type":"buffer","ch":[52],"index":$it}""" }
        helper.unload()
    }

    private suspend fun TestScope.noOutput(flow: String) {
        val helper = NodeTestHelper(this)
        helper.loadFlow(flow)
        helper.node("sn1").receive(msgOf("""{"payload":"123"}"""))
        advanceTimeBy(20)
        advanceUntilIdle()
        helper.helper("sn2").messages.size shouldBe 0
        helper.errorCalls.map { it.second.message }.single().startsWith("Invalid split property: Error: ") shouldBe true
        helper.unload()
    }

    @Test
    fun `should handle invalid spltType (not an array)`() = runTest {
        noOutput(
            """[{"id":"sn1","type":"split","splt":"1","spltType":"bin","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]"""
        )
    }

    @Test
    fun `should handle invalid splt length`() = runTest {
        noOutput(
            """[{"id":"sn1","type":"split","splt":0,"spltType":"len","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]"""
        )
    }

    @Test
    fun `should handle invalid array splt length`() = runTest {
        noOutput(
            """[{"id":"sn1","type":"split","arraySplt":0,"arraySpltType":"len","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]"""
        )
    }

    @Test
    fun `should ceil count value when msg payload type is string`() = runTest {
        val out =
            split(
                """[{"id":"sn1","type":"split","splt":"2","spltType":"len","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
                msgOf("""{"payload":"123"}""")
            )
        out shouldBe listOf(
            """{"payload":"12","parts":{"id":"ID","type":"string","ch":"","len":2,"count":2,"index":0}}""",
            """{"payload":"3","parts":{"id":"ID","type":"string","ch":"","len":2,"count":2,"index":1}}"""
        )
    }

    @Test
    fun `should handle spltBufferString value of undefined`() = runTest {
        // golden: tools/reference (split bin on a string keeps the array as parts.ch)
        val out =
            split(
                """[{"id":"sn1","type":"split","wires":[["sn2"]],"splt":"[52]","spltType":"bin"},{"id":"sn2","type":"helper"}]""",
                msgOf("""{"payload":"123"}""")
            )
        out shouldBe listOf("""{"payload":"123","parts":{"id":"ID","type":"string","ch":[52],"index":0,"count":1}}""")
    }

    @Test
    fun `should ceil count value when msg payload type is Buffer`() = runTest {
        val out = split(
            """[{"id":"sn1","type":"split","splt":"2","spltType":"len","wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            KgObject().also { it["payload"] = KgUtil.ensureBuffer(KgString("123")) }
        )
        out.map { json(msgOf(it)["parts"]) } shouldBe
            (0..1).map { """{"id":"ID","type":"buffer","count":2,"len":2,"index":$it}""" }
        out.map { json(msgOf(it)["payload"]) } shouldBe
            listOf("""{"type":"Buffer","data":[49,50]}""", """{"type":"Buffer","data":[51]}""")
    }

    @Test
    fun `should set msg parts ch when node spltType is str`() = runTest {
        // The JS spec's length assertion on part 0 fails silently inside the helper; the reference output is "1", "3"
        // with the split-buffer count quirk on the last part (count = index + 1, verified against the reference).
        val out = split(
            """[{"id":"sn1","type":"split","splt":"2","spltType":"str","stream":false,"wires":[["sn2"]]},{"id":"sn2","type":"helper"}]""",
            KgObject().also { it["payload"] = KgUtil.ensureBuffer(KgString("123")) }
        )
        out.map { json(msgOf(it)["parts"]) } shouldBe listOf(
            """{"id":"ID","type":"buffer","ch":"2","count":2,"index":0}""",
            """{"id":"ID","type":"buffer","ch":"2","count":2,"index":1}"""
        )
        out.map { json(msgOf(it)["payload"]) } shouldBe
            listOf("""{"type":"Buffer","data":[49]}""", """{"type":"Buffer","data":[51]}""")
    }
}
