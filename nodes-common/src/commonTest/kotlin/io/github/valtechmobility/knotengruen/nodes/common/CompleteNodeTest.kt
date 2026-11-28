// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/common/24-complete_spec.js`. */
class CompleteNodeTest {
    @Test
    fun `should output a message when called`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(CompleteNode.type),
            """[{"id":"n1","type":"complete","name":"status","wires":[["n2"]],"scope":[]},{"id":"n2","type":"helper"}]"""
        )
        val n1 = helper.getNode("n1")!!
        n1.name shouldBe "status"
        n1.receive(msgOf("""{"text":"Oh dear","source":{"id":"12345","type":"testnode","name":"fred"}}"""))
        val msg = helper.helperNode("n2").awaitMessage()
        msg.remove("_msgid")
        json(msg) shouldBe """{"text":"Oh dear","source":{"id":"12345","type":"testnode","name":"fred"}}"""
        helper.unload()
    }

    @Test
    fun `receives completion of scoped nodes`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(CompleteNode.type, JunctionNode.type),
            """[{"id":"t","type":"tab"},{"id":"j","type":"junction","z":"t","wires":[]},
               {"id":"n1","type":"complete","z":"t","scope":["j"],"wires":[["h"]]},{"id":"h","type":"helper","z":"t"}]"""
        )
        helper.getNode("j")!!.receive(msgOf("""{"payload":"a"}"""))
        val msg = helper.helperNode("h").awaitMessage()
        msg["payload"].toString() shouldBe "KgString(value=a)"
        json(msg["complete"]) shouldBe """{"source":{"id":"j","type":"junction"}}"""
        helper.unload()
    }
}
