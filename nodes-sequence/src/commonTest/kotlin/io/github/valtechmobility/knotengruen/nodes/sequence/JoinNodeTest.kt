// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of the `JOIN node` part of `test/nodes/core/sequence/17-split_spec.js` (reduce cases: see task log). */
class JoinNodeTest {
    @Test
    fun `join belongs to the split node set like in Node-RED (17-split js)`() {
        JoinNode.type.nodeSet shouldBe "node-red/split"
    }

    private fun buf(s: String) = KgUtil.ensureBuffer(KgString(s))

    /** A message from JSON with Buffer values set at the given property paths. */
    private fun msg(json: String, vararg buffers: Pair<String, String>): KgObject =
        msgOf(json).also { m -> buffers.forEach { (path, s) -> MessageProperty.set(m, path, buf(s)) } }

    private suspend fun TestScope.join(node: String, vararg inputs: KgObject): List<KgObject> {
        val helper = NodeTestHelper(this)
        helper.loadFlow("""[$node,{"id":"n2","type":"helper"}]""")
        inputs.forEach { helper.node("n1").receive(it) }
        advanceUntilIdle()
        return helper.helper("n2").messages.toList().also { helper.unload() }
    }

    private fun payloadJson(msgs: List<KgObject>) = msgs.map { json(it["payload"]) }

    @Test
    fun `should be loaded`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow("""[{"id":"joinNode1","type":"join","name":"joinNode"}]""")
        val n = helper.node("joinNode1") as JoinNode
        n.name shouldBe "joinNode"
        n.count shouldBe 0.0
        n.timer shouldBe 0.0
        n.build shouldBe "array"
        helper.unload()
    }

    private fun stringParts(vararg p: String) = p.mapIndexed { i, s ->
        msgOf("""{"payload":"$s","parts":{"id":1,"type":"string","ch":",","index":$i,"count":${p.size}}}""")
    }.toTypedArray()

    @Test
    fun `should join bits of string back together automatically`() = runTest {
        payloadJson(
            join(
                """{"id":"n1","type":"join","wires":[["n2"]],"joiner":",","build":"string","mode":"auto"}""",
                *stringParts("A", "B", "C", "D")
            )
        ) shouldBe
            listOf("\"A,B,C,D\"")
    }

    @Test
    fun `should join bits of string back together automatically with a buffer joiner`() = runTest {
        payloadJson(
            join(
                """{"id":"n1","type":"join","wires":[["n2"]],"joiner":"[44]","joinerType":"bin","build":"string","mode":"auto"}""",
                *stringParts("A", "B", "C", "D")
            )
        ) shouldBe listOf("\"A,B,C,D\"")
    }

    @Test
    fun `should join bits of buffer back together automatically`() = runTest {
        val inputs = listOf("A", "B", "C", "D").mapIndexed { i, s ->
            msg("""{"parts":{"id":1,"type":"buffer","index":$i,"count":4}}""", "payload" to s, "parts.ch" to "-")
        }
        val out =
            join(
                """{"id":"n1","type":"join","wires":[["n2"]],"joiner":",","build":"buffer","mode":"auto"}""",
                *inputs.toTypedArray()
            )
        (out.single()["payload"] as KgBuffer).toJsString() shouldBe "A-B-C-D"
    }

    @Test
    fun `should join things into an array after a count`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":3,"joiner":",","mode":"custom"}""",
            msgOf("""{"payload":1}"""),
            msgOf("""{"payload":true}"""),
            msgOf("""{"payload":{"a":1}}""")
        )
        out.map { stripped(it) } shouldBe listOf("""{"payload":[1,true,{"a":1}]}""")
    }

    @Test
    fun `should join things into an array ignoring msg parts index in manual mode`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":3,"joiner":",","mode":"custom"}""",
            msgOf("""{"payload":1,"parts":{"index":3}}"""),
            msgOf("""{"payload":true,"parts":{"index":0}}"""),
            msgOf("""{"payload":{"a":1},"parts":{"index":9}}""")
        )
        payloadJson(out) shouldBe listOf("""[1,true,{"a":1}]""")
    }

    @Test
    fun `should join things into an array after a count with a buffer join set`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":3,"joinerType":"bin","joiner":"","mode":"custom"}""",
            msgOf("""{"payload":1}"""),
            msgOf("""{"payload":true}"""),
            msgOf("""{"payload":{"a":1}}""")
        )
        payloadJson(out) shouldBe listOf("""[1,true,{"a":1}]""")
    }

    @Test
    fun `should join things into an array on a sub property in auto mode`() = runTest {
        val inputs = listOf("A", "B", "C", "D").mapIndexed { i, s ->
            msgOf(
                """{"foo":{"bar":"$s"},"parts":{"id":1,"type":"array","len":1,"index":$i,"count":4,"property":"foo.bar"}}"""
            )
        }
        val out =
            join(
                """{"id":"n1","type":"join","wires":[["n2"]],"count":3,"joiner":",","mode":"auto"}""",
                *inputs.toTypedArray()
            )
        out.map { json(it["foo"]) } shouldBe listOf("""{"bar":["A","B","C","D"]}""")
    }

    @Test
    fun `should join strings into a buffer after a count`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":2,"build":"buffer","joinerType":"bin","joiner":"","mode":"custom"}""",
            msgOf("""{"payload":"hello"}"""),
            msgOf("""{"payload":"world"}""")
        )
        val payload = out.single()["payload"] as KgBuffer
        payload.bytes.size shouldBe 10
        payload.toJsString() shouldBe "helloworld"
    }

    @Test
    fun `should join things into an object after a count`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":5,"build":"object","mode":"custom"}""",
            msgOf("""{"payload":1,"topic":"a"}"""),
            msgOf("""{"payload":"2","topic":"b"}"""),
            msgOf("""{"payload":true,"topic":"c"}"""),
            msgOf("""{"payload":{"e":5},"topic":"d"}"""),
            msgOf("""{"payload":{"e":7},"topic":"d"}"""),
            msgOf("""{"payload":{"f":6},"topic":"g"}""")
        )
        out.map { stripped(it) } shouldBe
            listOf("""{"payload":{"a":1,"b":"2","c":true,"d":{"e":7},"g":{"f":6}},"topic":"g"}""")
    }

    @Test
    fun `should merge objects`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":5,"build":"merged","mode":"custom"}""",
            msgOf("""{"payload":{"a":9},"topic":"f"}"""),
            msgOf("""{"payload":{"a":1},"topic":"a"}"""),
            msgOf("""{"payload":{"b":9},"topic":"b"}"""),
            msgOf("""{"payload":{"b":2},"topic":"b"}"""),
            msgOf("""{"payload":{"c":3},"topic":"c"}"""),
            msgOf("""{"payload":{"d":4},"topic":"d"}"""),
            msgOf("""{"payload":{"e":5},"topic":"e"}""")
        )
        out.map { stripped(it) } shouldBe listOf("""{"payload":{"a":1,"b":2,"c":3,"d":4,"e":5},"topic":"e"}""")
    }

    @Test
    fun `should merge sub property objects`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":5,"property":"foo.bar","build":"merged","mode":"custom"}""",
            msgOf("""{"foo":{"bar":{"a":9},"topic":"f"}}"""),
            msgOf("""{"foo":{"bar":{"a":1},"topic":"a"}}"""),
            msgOf("""{"foo":{"bar":{"b":9},"topic":"b"}}"""),
            msgOf("""{"foo":{"bar":{"b":2},"topic":"b"}}"""),
            msgOf("""{"foo":{"bar":{"c":3},"topic":"c"}}"""),
            msgOf("""{"foo":{"bar":{"d":4},"topic":"d"}}"""),
            msgOf("""{"foo":{"bar":{"e":5},"topic":"e"}}""")
        )
        out.map { json(it["foo"]) } shouldBe listOf("""{"bar":{"a":1,"b":2,"c":3,"d":4,"e":5},"topic":"e"}""")
    }

    @Test
    fun `should merge full msg objects`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"count":6,"build":"merged","mode":"custom","propertyType":"full","property":""}""",
            msgOf("""{"payload":1,"topic":"f"}"""),
            msgOf("""{"payload":2,"topic":"a"}"""),
            msgOf("""{"payload":3,"foo":"b"}"""),
            msgOf("""{"payload":4,"bar":"b"}"""),
            msgOf("""{"payload":5,"aha":"c"}"""),
            msgOf("""{"payload":6,"foo":"d"}"""),
            msgOf("""{"payload":7,"bingo":"e"}""")
        )
        payloadJson(out) shouldBe listOf("""{"payload":7,"topic":"a","foo":"d","bar":"b","aha":"c","bingo":"e"}""")
    }

    @Test
    fun `should accumulate a merged object`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"build":"merged","mode":"custom","accumulate":true,"count":3}""",
            msgOf("""{"payload":{"a":1},"topic":"a"}"""),
            msgOf("""{"payload":{"b":2},"topic":"b"}"""),
            msgOf("""{"payload":{"c":3},"topic":"c"}"""),
            msgOf("""{"payload":{"a":3},"topic":"d"}"""),
            msgOf("""{"payload":{"b":2},"topic":"e"}"""),
            msgOf("""{"payload":{"c":1},"topic":"f"}""")
        )
        payloadJson(out) shouldBe listOf(
            """{"a":1,"b":2,"c":3}""",
            """{"a":3,"b":2,"c":3}""",
            """{"a":3,"b":2,"c":3}""",
            """{"a":3,"b":2,"c":1}"""
        )
    }

    @Test
    fun `should be able to reset an accumulation`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"build":"merged","accumulate":true,"mode":"custom","count":3}""",
            msgOf(
                """{"payload":{"a":1},"topic":"a"}"""
            ),
            msgOf("""{"payload":{"b":2},"topic":"b"}"""), msgOf("""{"payload":{"c":3},"topic":"c"}"""),
            msgOf("""{"payload":{"d":4},"topic":"d","complete":true}"""), msgOf("""{"payload":{"e":2},"topic":"e"}"""),
            msgOf("""{"payload":{"f":1},"topic":"f","complete":true}"""), msgOf("""{"payload":{"g":2},"topic":"g"}"""),
            msgOf(
                """{"payload":{"h":1},"topic":"h"}"""
            ),
            msgOf("""{"reset":true}"""), msgOf("""{"payload":{"g":2},"topic":"g"}"""),
            msgOf("""{"payload":{"h":1},"topic":"h"}"""), msgOf("""{"payload":{"i":3},"topic":"i"}""")
        )
        payloadJson(out) shouldBe listOf(
            """{"a":1,"b":2,"c":3}""",
            """{"a":1,"b":2,"c":3,"d":4}""",
            """{"e":2,"f":1}""",
            """{"g":2,"h":1,"i":3}"""
        )
    }

    @Test
    fun `should accumulate a key value object`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"build":"object","accumulate":true,"mode":"custom","topic":"bar","key":"foo","count":4}""",
            msgOf("""{"payload":2,"foo":"b"}"""),
            msgOf("""{"payload":3,"foo":"c"}"""),
            msgOf("""{"reset":true}"""),
            msgOf("""{"payload":1,"foo":"a"}"""),
            msgOf("""{"payload":2,"foo":"b"}"""),
            msgOf("""{"payload":3,"foo":"c"}"""),
            msgOf("""{"payload":4,"foo":"d"}""")
        )
        payloadJson(out) shouldBe listOf("""{"a":1,"b":2,"c":3,"d":4}""")
    }

    @Test
    fun `should join strings with a specifed character after a timeout`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"n1","type":"join","wires":[["n2"]],"build":"string","timeout":0.05,"count":"","joiner":",","mode":"custom"},{"id":"n2","type":"helper"}]"""
        )
        listOf("a", "b", "c").forEach { helper.node("n1").receive(msgOf("""{"payload":"$it"}""")) }
        val msg = helper.helper("n2").awaitMessage()
        currentTime shouldBe 50
        msg["payload"] shouldBe KgString("a,b,c")
        helper.unload()
    }

    @Test
    fun `should allow the timeout to be restarted`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"n1","type":"join","wires":[["n2"]],"build":"string","timeout":0.5,"count":"","joiner":",","mode":"custom"},{"id":"n2","type":"helper"}]"""
        )
        helper.node("n1").receive(msgOf("""{"payload":"a"}"""))
        advanceTimeBy(400)
        helper.node("n1").receive(msgOf("""{"payload":"b","restartTimeout":true}"""))
        helper.node("n1").receive(msgOf("""{"payload":"c"}"""))
        val msg = helper.helper("n2").awaitMessage()
        msg["payload"] shouldBe KgString("a,b,c")
        currentTime shouldBe 900
        helper.unload()
    }

    @Test
    fun `should join strings with a specifed character and complete when told to`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"build":"string","timeout":5,"count":0,"joiner":"\\n","mode":"custom"}""",
            msgOf("""{"payload":"Hello"}"""),
            msgOf("""{"payload":"NodeRED"}"""),
            msgOf("""{"payload":"World"}"""),
            msgOf("""{"payload":"","complete":true}""")
        )
        out.map { stripped(it) } shouldBe listOf("""{"payload":"Hello\nNodeRED\nWorld\n"}""")
    }

    @Test
    fun `should join complete message objects into an array after a count`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"build":"array","timeout":0,"count":3,"propertyType":"full","mode":"custom"}""",
            msgOf("""{"payload":"a"}"""),
            msgOf("""{"payload":"b"}"""),
            msgOf("""{"payload":"c"}""")
        )
        val payload = out.single()["payload"] as io.github.valtechmobility.knotengruen.core.model.KgArray
        payload.items.map { (it as KgObject)["payload"] } shouldBe listOf(KgString("a"), KgString("b"), KgString("c"))
    }

    @Test
    fun `should join split things back into an array`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]]}""",
            msgOf("""{"payload":3,"parts":{"index":2,"count":4,"id":111}}"""),
            msgOf("""{"payload":2,"parts":{"index":1,"count":4,"id":111}}"""),
            msgOf("""{"payload":4,"parts":{"index":3,"count":4,"id":111}}"""),
            msgOf("""{"payload":1,"parts":{"index":0,"count":4,"id":111}}""")
        )
        out.map { stripped(it) } shouldBe listOf("""{"payload":[1,2,3,4]}""")
    }

    @Test
    fun `should join split things back into an object`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]]}""",
            msgOf("""{"payload":3,"parts":{"index":2,"count":4,"id":222,"key":"c","type":"object"}}"""),
            msgOf("""{"payload":2,"parts":{"index":1,"count":4,"id":222,"key":"b","type":"object"}}"""),
            msgOf("""{"payload":4,"parts":{"index":3,"count":4,"id":222,"key":"d","type":"object"}}"""),
            msgOf("""{"payload":1,"parts":{"index":0,"count":4,"id":222,"key":"a","type":"object"}}""")
        )
        payloadJson(out) shouldBe listOf("""{"c":3,"b":2,"d":4,"a":1}""")
    }

    @Test
    fun `should join split things, send when told complete`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"timeout":0.250}""",
            msgOf("""{"payload":3,"parts":{"index":2,"count":4,"id":444}}"""),
            msgOf("""{"payload":2,"parts":{"index":1,"count":4,"id":444}}"""),
            msgOf("""{"payload":4,"parts":{"index":3,"count":4,"id":444},"complete":true}""")
        )
        out.map { stripped(it) } shouldBe listOf("""{"payload":[null,2,3,4]}""")
    }

    @Test
    fun `should manually join things into an array, send when told complete`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"timeout":1,"mode":"custom","build":"array"}""",
            msgOf("""{"payload":1,"topic":"A"}"""),
            msgOf("""{"payload":2,"topic":"B"}"""),
            msgOf("""{"payload":3,"topic":"C"}"""),
            msgOf("""{"complete":true}""")
        )
        out.map { stripped(it) } shouldBe listOf("""{"payload":[1,2,3],"topic":"C"}""")
    }

    @Test
    fun `should manually join things into an object, send when told complete`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"timeout":1,"mode":"custom","build":"object"}""",
            msgOf("""{"payload":1,"topic":"A"}"""),
            msgOf("""{"payload":2,"topic":"B"}"""),
            msgOf("""{"payload":3,"topic":"C"}"""),
            msgOf("""{"complete":true}""")
        )
        payloadJson(out) shouldBe listOf("""{"A":1,"B":2,"C":3}""")
    }

    @Test
    fun `should join split strings back into a word`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","mode":"auto","wires":[["n2"]]}""",
            msgOf("""{"payload":"a","parts":{"type":"string","index":0,"count":4,"ch":"","id":555}}"""),
            msgOf("""{"payload":"d","parts":{"type":"string","index":3,"count":4,"ch":"","id":555}}"""),
            msgOf("""{"payload":"c","parts":{"type":"string","index":2,"count":4,"ch":"","id":555}}"""),
            msgOf("""{"payload":"b","parts":{"type":"string","index":1,"count":4,"ch":"","id":555}}""")
        )
        payloadJson(out) shouldBe listOf("\"abcd\"")
    }

    @Test
    fun `should allow chained split-split-join-join sequences`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"s1","type":"split","wires":[["s2"]]},{"id":"s2","type":"split","wires":[["j1"]]},
               {"id":"j1","type":"join","mode":"auto","wires":[["j2"]]},{"id":"j2","type":"join","mode":"auto","wires":[["n2"]]},
               {"id":"n2","type":"helper"}]"""
        )
        helper.node("s1").receive(msgOf("""{"payload":[[1,2,3],"a\nb\nc",[7,8,9]]}"""))
        advanceUntilIdle()
        helper.received() shouldBe listOf("""{"payload":[[1,2,3],"a\nb\nc",[7,8,9]]}""")
        helper.unload()
    }

    @Test
    fun `reduce mode reports unsupported jsonata`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"n1","type":"join","mode":"reduce","reduceRight":false,"reduceExp":"${'$'}A+payload","reduceInit":"0",
                "reduceInitType":"num","wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        helper.node("n1").receive(msgOf("""{"payload":3,"parts":{"index":0,"count":1,"id":222}}"""))
        advanceUntilIdle()
        helper.helper("n2").messages.size shouldBe 0
        helper.errorCalls.map { it.second.message } shouldBe listOf("Error: unsupported: jsonata")
        helper.unload()
    }

    @Test
    fun `join rejects a huge parts index (SEQ-1)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow("""[{"id":"n1","type":"join","mode":"auto","wires":[["n2"]]},{"id":"n2","type":"helper"}]""")
        helper.node("n1").receive(
            msgOf("""{"payload":1,"parts":{"id":"x","index":2000000000,"count":2,"type":"array"}}""")
        )
        helper.node("n1").receive(msgOf("""{"payload":"a","parts":{"id":"x","index":0,"count":2,"type":"array"}}"""))
        helper.node("n1").receive(msgOf("""{"payload":"b","parts":{"id":"x","index":1,"count":2,"type":"array"}}"""))
        advanceUntilIdle()
        helper.errorCalls.map { it.second.message } shouldBe listOf("Error: unsupported: sparse array index 2000000000")
        helper.received() shouldBe listOf("""{"payload":["a","b"]}""")
        helper.unload()
    }

    @Test
    fun `join rejects huge object keys and merged keys into an array group (SEQ-1)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow("""[{"id":"n1","type":"join","mode":"auto","wires":[["n2"]]},{"id":"n2","type":"helper"}]""")
        val n1 = helper.node("n1")
        n1.receive(msgOf("""{"payload":"a","parts":{"id":"x","index":0,"count":2,"type":"array"}}"""))
        n1.receive(msgOf("""{"payload":1,"parts":{"id":"x","key":"99999999","count":2,"type":"object"}}"""))
        n1.receive(msgOf("""{"payload":{"99999999":1},"parts":{"id":"x","count":2,"type":"merged"}}"""))
        n1.receive(msgOf("""{"payload":"b","parts":{"id":"x","index":1,"count":2,"type":"array"}}"""))
        advanceUntilIdle()
        helper.errorCalls.map { it.second.message } shouldBe
            List(2) { "Error: unsupported: sparse array index 99999999" }
        helper.received() shouldBe listOf("""{"payload":["a","b"]}""")
        helper.unload()
    }

    @Test
    fun `join bounds the group arrays of all groups together (SEQ-1)`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow("""[{"id":"n1","type":"join","mode":"auto","wires":[["n2"]]},{"id":"n2","type":"helper"}]""")
        val n1 = helper.node("n1")
        // 2 groups of 500 000 entries fit, a third one does not
        listOf("a", "b", "c").forEach { id ->
            n1.receive(msgOf("""{"payload":1,"parts":{"id":"$id","index":499999,"count":2,"type":"array"}}"""))
        }
        advanceUntilIdle()
        helper.errorCalls.map { it.second.message } shouldBe
            listOf("Error: unsupported: join group arrays with more than 1048576 entries in total")
        helper.unload()
    }

    @Test
    fun `should concat payload when group type is array`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"build":"array","mode":"auto"}""",
            *listOf("ab", "cd", "ef").mapIndexed { i, s ->
                msgOf("""{"payload":"$s","parts":{"id":1,"type":"array","ch":",","index":$i,"count":3,"len":2}}""")
            }.toTypedArray()
        )
        payloadJson(out) shouldBe listOf("""["ab","cd","ef"]""")
    }

    @Test
    fun `should concat payload when group type is buffer and group joinChar is undefined`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"joiner":",","build":"buffer","mode":"auto"}""",
            *listOf("A", "B", "C").mapIndexed { i, s ->
                msg("""{"parts":{"id":1,"type":"buffer","index":$i,"count":3}}""", "payload" to s)
            }.toTypedArray()
        )
        (out.single()["payload"] as KgBuffer).toJsString() shouldBe "ABC"
    }

    @Test
    fun `should concat payload when group type is string and group joinChar is not string`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"joiner":",","build":"buffer","mode":"auto"}""",
            *listOf("A", "B", "C").mapIndexed { i, s ->
                msg("""{"parts":{"id":1,"type":"string","index":$i,"count":3}}""", "payload" to s, "parts.ch" to "0")
            }.toTypedArray()
        )
        payloadJson(out) shouldBe listOf("\"A0B0C\"")
    }

    @Test
    fun `should handle msg parts property when mode is auto and parts or id are missing`() = runTest {
        val helper = NodeTestHelper(this)
        helper.loadFlow(
            """[{"id":"n1","type":"join","wires":[["n2"]],"joiner":"[44]","joinerType":"bin","build":"string","mode":"auto"},{"id":"n2","type":"helper"}]"""
        )
        helper.node("n1").receive(msgOf("""{"payload":"A","parts":{"type":"string","ch":",","index":0,"count":2}}"""))
        helper.node("n1").receive(msgOf("""{"payload":"B","parts":{"type":"string","ch":",","index":1,"count":2}}"""))
        advanceTimeBy(20)
        advanceUntilIdle()
        helper.helper("n2").messages.size shouldBe 0
        helper.calls("n1").warnings shouldBe
            List(2) { "Message missing msg.parts property - cannot join in 'auto' mode" }
        helper.unload()
    }

    @Test
    fun `should handle join an array when mode is auto and duplicate indexed parts arrive`() = runTest {
        val out = join(
            """{"id":"n1","type":"join","wires":[["n2"]],"joiner":"[44]","joinerType":"bin","build":"array","mode":"auto"}""",
            msgOf("""{"payload":"A","parts":{"id":1,"type":"array","ch":",","index":0,"count":2}}"""),
            msgOf("""{"payload":"B","parts":{"id":1,"type":"array","ch":",","index":0,"count":2}}"""),
            msgOf("""{"payload":"C","parts":{"id":1,"type":"array","ch":",","index":0,"count":2}}"""),
            msgOf("""{"payload":"D","parts":{"id":1,"type":"array","ch":",","index":1,"count":2}}""")
        )
        payloadJson(out) shouldBe listOf("""["C","D"]""")
    }

    @Test
    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    fun `should handle join an array when using msg parts and duplicate indexed parts arrive and being reset halfway`() =
        runTest {
            val out = join(
                """{"id":"n1","type":"join","wires":[["n2"]],"joiner":"[44]","joinerType":"bin","build":"array","mode":"auto"}""",
                msgOf("""{"payload":"A","parts":{"id":1,"type":"array","ch":",","index":0,"count":2}}"""),
                msgOf("""{"payload":"B","parts":{"id":1,"type":"array","ch":",","index":0,"count":2}}"""),
                msgOf("""{"reset":true}"""),
                msgOf("""{"payload":"C","parts":{"id":1,"type":"array","ch":",","index":1,"count":2}}"""),
                msgOf("""{"payload":"D","parts":{"id":1,"type":"array","ch":",","index":0,"count":2}}""")
            )
            payloadJson(out) shouldBe listOf("""["D","C"]""")
        }

    @Test
    @Suppress("ktlint:standard:max-line-length") // ported Node-RED test name / byte-exact fixture
    fun `should handle msg parts even if messages are out of order in auto mode if exactly one message has count set`() =
        runTest {
            val id = KgUtil.generateId()
            val inputs = (1..4).map { elem ->
                msgOf(
                    """{"parts":{"id":"$id","index":$elem${if (elem == 4) ",\"count\":5" else ""}},"payload":$elem}"""
                )
            } + msgOf("""{"parts":{"id":"$id","index":0},"payload":0}""")
            val out = join("""{"id":"n1","type":"join","wires":[["n2"]],"mode":"auto"}""", *inputs.toTypedArray())
            payloadJson(out) shouldBe listOf("[0,1,2,3,4]")
        }
}
