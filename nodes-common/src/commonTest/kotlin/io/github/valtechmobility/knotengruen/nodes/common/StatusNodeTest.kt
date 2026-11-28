// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/common/25-status_spec.js`. */
class StatusNodeTest {
    @Test
    fun `should output a message when called`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(StatusNode.type),
            """[{"id":"n1","type":"status","name":"status","wires":[["n2"]],"scope":[]},{"id":"n2","type":"helper"}]"""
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
    fun `receives status of scoped nodes but not of directly wired ones`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(StatusNode.type, StatusSetterNode.type),
            """[{"id":"t","type":"tab"},{"id":"s1","type":"status-setter","z":"t"},{"id":"s2","type":"status-setter","z":"t"},
               {"id":"n1","type":"status","z":"t","scope":["s1","s2","h"],"wires":[["h"]]},{"id":"h","type":"helper","z":"t"}]"""
        )
        helper.getNode("s1")!!.receive(msgOf("""{"payload":"a"}"""))
        val msg = helper.helperNode("h").awaitMessage()
        json(msg["status"]) shouldBe
            """{"fill":"red","shape":"dot","text":"a","source":{"id":"s1","type":"status-setter"}}"""
        helper.unload()
    }
}
