// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/common/25-catch_spec.js`. */
class CatchNodeTest {
    // Adapted: the spec emits a JS Error object as the message; a message carrying the error is used instead.
    @Test
    fun `should output a message when called`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(CatchNode.type),
            """[{"id":"n1","type":"catch","name":"catch","wires":[["n2"]]},{"id":"n2","type":"helper"}]"""
        )
        helper.getNode("n1")!!.name shouldBe "catch"
        helper.getNode("n1")!!.receive(msgOf("""{"error":{"message":"big error"}}"""))
        json(helper.helperNode("n2").awaitMessage()["error"]) shouldBe """{"message":"big error"}"""
        helper.unload()
    }

    @Test
    fun `receives errors of nodes in its flow`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(CatchNode.type, ErrorNode.type),
            """[{"id":"t","type":"tab"},{"id":"e","type":"error-node","z":"t","name":"E"},
               {"id":"n1","type":"catch","z":"t","wires":[["n2"]]},{"id":"n2","type":"helper","z":"t"}]"""
        )
        helper.getNode("e")!!.receive(msgOf("""{"payload":1}"""))
        val msg = helper.helperNode("n2").awaitMessage()
        msg["payload"].toString() shouldBe "1"
        json(msg["error"]) shouldBe
            """{"message":"boom","source":{"id":"e","type":"error-node","name":"E","count":1}}"""
        (msg["error"] as io.github.valtechmobility.knotengruen.core.model.KgObject)["message"] shouldBe KgString("boom")
        helper.unload()
    }
}
