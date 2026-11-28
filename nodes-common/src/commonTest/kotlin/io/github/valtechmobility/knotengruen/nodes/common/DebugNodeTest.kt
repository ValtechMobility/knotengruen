// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.runtime.CommsMessage
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * Port of `test/nodes/core/common/21-debug_spec.js`. The spec reads the websocket; here the comms publications are
 * captured directly. Messages are injected with `receive` (the spec's `emit("input")` bypasses `_msgid`).
 * Skipped: `should publish complete message with edit` (JSONata, deferred) and `get should return the view.html`
 * (static view files are served by admin-api).
 */
class DebugNodeTest {
    private class Ctx(val helper: NodeTestHelper, val published: MutableList<CommsMessage>) {
        fun node(id: String = "n1") = helper.getNode(id)!!
        val debug get() = published.filter { it.topic == "debug" }.map { KgJson.stringify(it.data) }
    }

    private suspend fun TestScope.load(flow: String, settings: KgObject = KgObject()): Ctx {
        // the helper's runtime clock follows virtual time (status counter throttling)
        val helper = NodeTestHelper(this, settings)
        helper.load(listOf(DebugNode.type, StatusNode.type, CatchNode.type, ErrorNode.type), flow)
        val published = mutableListOf<CommsMessage>()
        helper.runtime.comms.subscribe { published += it }
        return Ctx(helper, published)
    }

    private suspend fun TestScope.publishes(flow: String, input: KgObject, expected: String) {
        val ctx = load(flow)
        ctx.node().receive(input)
        advanceUntilIdle()
        ctx.debug shouldBe listOf(expected)
        ctx.helper.unload()
    }

    private fun payload(value: KgValue) = KgObject().also { it["payload"] = value }

    private fun Ctx.consoleLogs() = helper.logs.filter {
        it.type == "debug" && it.level == LogLevel.INFO
    }.map { it.msg }

    @Test
    fun `should be loaded`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","name":"Debug","complete":"false"}]""")
        ctx.node().name shouldBe "Debug"
        (ctx.node() as DebugNode).complete shouldBe "payload"
        ctx.helper.unload()
    }

    @Test
    fun `should publish on input`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug","name":"Debug"}]""",
            msgOf("""{"payload":"test"}"""),
            """{"id":"n1","path":"global","name":"Debug","property":"payload","msg":"test","format":"string[4]"}"""
        )
    }

    @Test
    fun `should publish to console`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","console":"true"}]""")
        ctx.node().receive(msgOf("""{"payload":"test"}"""))
        advanceUntilIdle()
        ctx.debug shouldBe
            listOf("""{"id":"n1","path":"global","property":"payload","msg":"test","format":"string[4]"}""")
        ctx.consoleLogs() shouldBe listOf("test")
        val entry = ctx.helper.logs.single { it.type == "debug" }
        entry.id shouldBe "n1"
        entry.path shouldBe "global"
        ctx.helper.unload()
    }

    // Adapted: the message carries a _msgid (receive), which the JS spec avoids by emitting "input" directly.
    @Test
    fun `should publish complete message`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","complete":"true"}]""")
        ctx.node().receive(msgOf("""{"payload":"test","_msgid":"m1"}"""))
        advanceUntilIdle()
        ctx.debug shouldBe
            listOf("""{"id":"n1","path":"global","msg":"{\"payload\":\"test\",\"_msgid\":\"m1\"}","format":"Object"}""")
        ctx.helper.unload()
    }

    @Test
    fun `should publish complete message to console`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","complete":"true","console":"true"}]""")
        ctx.node().receive(msgOf("""{"payload":"test","_msgid":"m1"}"""))
        advanceUntilIdle()
        ctx.debug.size shouldBe 1
        ctx.consoleLogs() shouldBe listOf("\n{ payload: 'test', _msgid: 'm1' }")
        ctx.helper.unload()
    }

    @Test
    fun `should publish other property`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug","complete":"foo"}]""",
            msgOf("""{"payload":"test","foo":"bar"}"""),
            """{"id":"n1","path":"global","property":"foo","msg":"bar","format":"string[3]"}"""
        )
    }

    @Test
    fun `should publish multi-level properties`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug","complete":"foo.bar"}]""",
            msgOf("""{"payload":"test","foo":{"bar":"bar"}}"""),
            """{"id":"n1","path":"global","property":"foo.bar","msg":"bar","format":"string[3]"}"""
        )
    }

    @Test
    fun `should publish an Error`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug"}]""")
        ctx.node().receive(payload(KgOpaque(Exception("oops"))))
        advanceUntilIdle()
        val data = ctx.published.single().data as KgObject
        data["property"] shouldBe KgString("payload")
        data["format"] shouldBe KgString("error")
        data["path"] shouldBe KgString("global")
        val msgData = KgJson.parse((data["msg"] as KgString).value) as KgObject
        msgData["__enc__"] shouldBe KgBool(true)
        msgData["type"] shouldBe KgString("error")
        (msgData["data"] as KgObject)["name"] shouldBe KgString("Error")
        (msgData["data"] as KgObject)["message"] shouldBe KgString("oops")
        ctx.helper.unload()
    }

    @Test
    fun `should publish a boolean`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            payload(KgBool(true)),
            """{"id":"n1","path":"global","property":"payload","msg":"true","format":"boolean"}"""
        )
    }

    @Test
    fun `should publish a number`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug","console":"true"}]""",
            payload(KgNumber(7.0)),
            """{"id":"n1","path":"global","property":"payload","msg":"7","format":"number"}"""
        )
    }

    @Test
    fun `should publish a NaN`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug","console":"true"}]""",
            payload(KgNumber(Double.NaN)),
            """{"id":"n1","path":"global","property":"payload","msg":"NaN","format":"number"}"""
        )
    }

    @Test
    fun `should publish with no payload`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            KgObject(),
            """{"id":"n1","path":"global","property":"payload","msg":"(undefined)","format":"undefined"}"""
        )
    }

    @Test
    fun `should publish a null`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            payload(KgNull),
            """{"id":"n1","path":"global","property":"payload","msg":"(undefined)","format":"null"}"""
        )
    }

    @Test
    fun `should publish an object`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            msgOf("""{"payload":{"type":"foo"}}"""),
            """{"id":"n1","path":"global","property":"payload","msg":"{\"type\":\"foo\"}","format":"Object"}"""
        )
    }

    @Test
    fun `should publish an object with no-prototype-builtins`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            msgOf("""{"payload":{"type":"foo"}}"""),
            """{"id":"n1","path":"global","property":"payload","msg":"{\"type\":\"foo\"}","format":"Object"}"""
        )
    }

    @Test
    fun `should publish an object with overriden hasOwnProperty`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            msgOf("""{"payload":{"type":"foo","hasOwnProperty":null}}"""),
            """{"id":"n1","path":"global","property":"payload","msg":"{\"type\":\"foo\",\"hasOwnProperty\":null}","format":"Object"}"""
        )
    }

    @Test
    fun `should publish an array`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            msgOf("""{"payload":[0,1,2,3]}"""),
            """{"id":"n1","path":"global","property":"payload","msg":"[0,1,2,3]","format":"array[4]"}"""
        )
    }

    @Test
    fun `should publish an object with circular references`() = runTest {
        val o = msgOf("""{"name":"bar"}""")
        o["o"] = o
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            payload(o),
            """{"id":"n1","path":"global","property":"payload","msg":"{\"name\":\"bar\",\"o\":\"[Circular ~]\"}","format":"Object"}"""
        )
    }

    @Test
    fun `should publish an object to console`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","console":"true"}]""")
        ctx.node().receive(msgOf("""{"payload":{"type":"foo"}}"""))
        advanceUntilIdle()
        ctx.debug.size shouldBe 1
        ctx.consoleLogs() shouldBe listOf("\n{ type: 'foo' }")
        ctx.helper.unload()
    }

    @Test
    fun `should publish a string after a newline to console if the string contains newline`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","console":"true"}]""")
        ctx.node().receive(msgOf("""{"payload":"test\ntest"}"""))
        advanceUntilIdle()
        ctx.debug shouldBe
            listOf("""{"id":"n1","path":"global","property":"payload","msg":"test\ntest","format":"string[9]"}""")
        ctx.consoleLogs() shouldBe listOf("\ntest\ntest")
        ctx.helper.unload()
    }

    @Test
    fun `should truncate a long message`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            payload(KgString("X".repeat(1001))),
            """{"id":"n1","path":"global","property":"payload","msg":"${"X".repeat(
                1000
            )}...","format":"string[1001]"}"""
        )
    }

    @Test
    fun `should truncate a long string in the object`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug"}]""")
        ctx.node().receive(payload(KgObject().also { it["foo"] = KgString("X".repeat(1001)) }))
        advanceUntilIdle()
        val data = ctx.published.single().data as KgObject
        data["msg"] shouldBe KgString("""{"foo":"${"X".repeat(1000)}..."}""")
        data["format"] shouldBe KgString("Object")
        ctx.helper.unload()
    }

    @Test
    fun `should truncate a large array`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug"}]""")
        ctx.node().receive(payload(KgArray(MutableList(1001) { KgString("X") })))
        advanceUntilIdle()
        val data = ctx.published.single().data as KgObject
        data["msg"] shouldBe
            KgString(
                """{"__enc__":true,"type":"array","data":[${List(1000) {
                    "\"X\""
                }.joinToString(",")}],"length":1001}"""
            )
        data["format"] shouldBe KgString("array[1001]")
        ctx.helper.unload()
    }

    @Test
    fun `should truncate a large array in the object`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug"}]""")
        ctx.node().receive(payload(KgObject().also { it["foo"] = KgArray(MutableList(1001) { KgString("X") }) }))
        advanceUntilIdle()
        val data = ctx.published.single().data as KgObject
        data["msg"] shouldBe
            KgString(
                """{"foo":{"__enc__":true,"type":"array","data":[${List(1000) {
                    "\"X\""
                }.joinToString(",")}],"length":1001}}"""
            )
        data["format"] shouldBe KgString("Object")
        ctx.helper.unload()
    }

    @Test
    fun `should truncate a large buffer`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            payload(KgBuffer(ByteArray(501) { '"'.code.toByte() })),
            """{"id":"n1","path":"global","property":"payload","msg":"${"2".repeat(1000)}","format":"buffer[501]"}"""
        )
    }

    @Test
    fun `should truncate a large buffer in the object`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug"}]""")
        ctx.node().receive(payload(KgObject().also { it["foo"] = KgBuffer(ByteArray(1001) { 'X'.code.toByte() }) }))
        advanceUntilIdle()
        val data = ctx.published.single().data as KgObject
        data["msg"] shouldBe
            KgString(
                """{"foo":{"type":"Buffer","data":[${List(1000) {
                    "88"
                }.joinToString(",")}],"__enc__":true,"length":1001}}"""
            )
        ctx.helper.unload()
    }

    @Test
    fun `should convert Buffer to hex`() = runTest {
        publishes(
            """[{"id":"n1","type":"debug"}]""",
            payload(KgBuffer("HELLO".encodeToByteArray())),
            """{"id":"n1","path":"global","property":"payload","msg":"48454c4c4f","format":"buffer[5]"}"""
        )
    }

    @Test
    fun `should publish when active`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","active":false}]""")
        ctx.node().receive(msgOf("""{"payload":"message 1"}"""))
        advanceUntilIdle()
        ctx.helper.adminRequest("POST", "/debug/n1/enable").status shouldBe 200
        ctx.node().receive(msgOf("""{"payload":"message 2"}"""))
        advanceUntilIdle()
        ctx.debug shouldBe
            listOf("""{"id":"n1","path":"global","property":"payload","msg":"message 2","format":"string[9]"}""")
        ctx.helper.unload()
    }

    @Test
    fun `should not publish when inactive`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","active":true}]""")
        ctx.helper.adminRequest("POST", "/debug/n1/disable").status shouldBe 201
        ctx.node().receive(msgOf("""{"payload":"message"}"""))
        advanceUntilIdle()
        ctx.debug shouldBe emptyList()
        ctx.helper.unload()
    }

    @Test
    fun `post - should return 404 on invalid state`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","active":true}]""")
        ctx.helper.adminRequest("POST", "/debug/n1/foobar").status shouldBe 404
        ctx.helper.unload()
    }

    @Test
    fun `post - should return 404 on invalid node`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","active":true}]""")
        ctx.helper.adminRequest("POST", "/debug/n99/enable").status shouldBe 404
        ctx.helper.unload()
    }

    @Test
    fun `post - should return 400 for invalid bulk disable`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","active":true}]""")
        ctx.helper.adminRequest("POST", "/debug/disable", KgObject()).status shouldBe 400
        ctx.helper.unload()
    }

    @Test
    fun `post - should return success for bulk disable`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","active":true}]""")
        ctx.helper.adminRequest("POST", "/debug/disable", msgOf("""{"nodes":["n1"]}""")).status shouldBe 201
        (ctx.node() as DebugNode).active shouldBe false
        ctx.helper.adminRequest("POST", "/debug/enable", msgOf("""{"nodes":["n1","n9"]}""")).status shouldBe 200
        (ctx.node() as DebugNode).active shouldBe true
        ctx.helper.adminRequest("POST", "/debug/foo", msgOf("""{"nodes":["n1"]}""")).status shouldBe 404
        ctx.helper.unload()
    }

    // ---- additional cases (not in the spec) --------------------------------------------------------------------

    @Test
    fun `publishes topic, name, z and the node path in a tab`() = runTest {
        publishes(
            """[{"id":"t","type":"tab"},{"id":"n1","type":"debug","z":"t","name":"","x":1,"y":1}]""",
            msgOf("""{"payload":1,"topic":"tp"}"""),
            """{"id":"n1","z":"t","path":"t","name":"","topic":"tp","property":"payload","msg":"1","format":"number"}"""
        )
    }

    @Test
    fun `respects tosidebar and debugMaxLength`() = runTest {
        val settings = KgObject().also { it["debugMaxLength"] = KgNumber(3.0) }
        val ctx = load("""[{"id":"n1","type":"debug"},{"id":"n2","type":"debug","tosidebar":false}]""", settings)
        ctx.node().receive(msgOf("""{"payload":"abcdef"}"""))
        ctx.node("n2").receive(msgOf("""{"payload":"abcdef"}"""))
        advanceUntilIdle()
        ctx.debug shouldBe
            listOf("""{"id":"n1","path":"global","property":"payload","msg":"abc...","format":"string[6]"}""")
        ctx.helper.unload()
    }

    @Test
    fun `logs non-object values with inspect`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","console":true,"tosidebar":false}]""")
        ctx.node().receive(msgOf("""{"payload":7}"""))
        ctx.node().receive(msgOf("""{"payload":[1,"a",{"b":null}]}"""))
        advanceUntilIdle()
        ctx.consoleLogs() shouldBe listOf("7", "\n[ 1, 'a', { b: null } ]")
        ctx.helper.unload()
    }

    @Test
    fun `shows the status in auto mode`() = runTest {
        val ctx = load(
            """[{"id":"t","type":"tab"},{"id":"n1","type":"debug","z":"t","x":1,"y":1,"tostatus":true,"tosidebar":false},
               {"id":"n2","type":"debug","z":"t","x":1,"y":1,"tostatus":true,"complete":"true","statusType":"auto"}]"""
        )
        val statuses = ctx.helper.calls("n1").statuses
        statuses shouldBe mutableListOf(NodeStatus("grey", "ring"), NodeStatus("", "", ""))
        val n1 = ctx.node()
        n1.receive(msgOf("""{"payload":"hello"}"""))
        n1.receive(msgOf("""{"payload":"hello"}"""))
        n1.receive(msgOf("""{"payload":{"a":1}}"""))
        n1.receive(msgOf("""{"payload":"${"y".repeat(40)}"}"""))
        n1.receive(msgOf("""{"payload":{"fill":"green","shape":"ring","text":"custom"}}"""))
        n1.receive(msgOf("""{"error":{"message":"bad"}}"""))
        n1.receive(msgOf("""{"status":{"text":"st"}}"""))
        n1.receive(msgOf("""{"status":{"text":"own","source":{"id":"n1"}}}"""))
        ctx.node("n2").receive(msgOf("""{"payload":"whole"}"""))
        advanceUntilIdle()
        statuses.drop(2) shouldBe listOf(
            NodeStatus("grey", "dot", "hello"),
            NodeStatus("grey", "dot", "{ a: 1 }"),
            NodeStatus("grey", "dot", "y".repeat(32) + "..."),
            NodeStatus("green", "ring", "custom"),
            NodeStatus("red", "dot", "bad"),
            NodeStatus("grey", "ring", "st")
        )
        ctx.helper.calls("n2").statuses.last() shouldBe NodeStatus("grey", "dot", "whole")
        ctx.helper.unload()
        statuses.last() shouldBe NodeStatus.Clear
    }

    @Test
    fun `shows a message property as status and reports a missing error message`() = runTest {
        val ctx = load(
            """[{"id":"n1","type":"debug","tostatus":true,"statusType":"msg","statusVal":"topic","tosidebar":false},
               {"id":"n2","type":"debug","tostatus":true,"tosidebar":false}]"""
        )
        ctx.node().receive(msgOf("""{"payload":1,"topic":"tp"}"""))
        ctx.node("n2").receive(msgOf("""{"error":{}}"""))
        advanceUntilIdle()
        ctx.helper.calls("n1").statuses.last() shouldBe NodeStatus("grey", "dot", "tp")
        ctx.helper.errorCalls.map { it.second.message } shouldBe
            listOf("TypeError: Cannot read properties of undefined (reading 'length')")
        ctx.helper.unload()
    }

    @Test
    fun `counts messages in counter mode`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","tostatus":true,"statusType":"counter","tosidebar":false}]""")
        val statuses = ctx.helper.calls("n1").statuses
        statuses.last() shouldBe NodeStatus("blue", "ring", "0")
        advanceTimeBy(500)
        ctx.node().receive(msgOf("{}"))
        runCurrent()
        statuses.last() shouldBe NodeStatus("blue", "ring", "1")
        ctx.node().receive(msgOf("{}"))
        ctx.node().receive(msgOf("{}"))
        runCurrent()
        statuses.last() shouldBe NodeStatus("blue", "ring", "1")
        advanceTimeBy(201)
        statuses.last() shouldBe NodeStatus("blue", "ring", "3")
        ctx.helper.unload()
    }

    @Test
    fun `jsonata output is unsupported`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug","targetType":"jsonata","complete":"payload"}]""")
        ctx.node().receive(msgOf("""{"payload":1}"""))
        advanceUntilIdle()
        ctx.debug shouldBe emptyList()
        ctx.helper.errorCalls.map { it.second.message } shouldBe
            listOf("Error: unsupported: jsonata", "Error: unsupported: jsonata")
        ctx.helper.unload()
    }

    @Test
    fun `publishLogEvent forwards warnings and errors`() = runTest {
        val ctx = load("""[{"id":"n1","type":"debug"}]""")
        val red = ctx.helper.runtime.red
        DebugNode.publishLogEvent(red, LogLevel.INFO, "ignored")
        DebugNode.publishLogEvent(
            red,
            LogLevel.WARN,
            "careful",
            id = "x",
            type = "inject",
            name = "nm",
            z = "t",
            path = "t",
            timestamp = 5.0
        )
        DebugNode.publishLogEvent(red, LogLevel.ERROR, KgString("bad"), alias = "a")
        DebugNode.publishLogEvent(red, LogLevel.ERROR, IllegalStateException("boom"))
        ctx.debug.take(2) shouldBe listOf(
            """{"level":30,"id":"x","type":"inject","msg":"careful","timestamp":5,"z":"t","name":"nm","path":"t","format":"string[7]"}""",
            """{"level":20,"msg":"bad","_alias":"a","format":"string[3]"}"""
        )
        (ctx.published[2].data as KgObject)["format"] shouldBe KgString("error")
        ctx.helper.unload()
    }
}
