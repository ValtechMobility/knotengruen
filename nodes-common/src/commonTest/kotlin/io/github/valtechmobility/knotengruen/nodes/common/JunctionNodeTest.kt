// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class JunctionNodeTest {
    @Test
    fun `passes messages to all wired nodes`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(JunctionNode.type),
            """[{"id":"j","type":"junction","wires":[["h1","h2"]]},{"id":"h1","type":"helper"},{"id":"h2","type":"helper"}]"""
        )
        helper.getNode("j")!!.receive(KgObject().also { it["payload"] = KgString("x") })
        helper.helperNode("h1").awaitMessage()["payload"] shouldBe KgString("x")
        helper.helperNode("h2").awaitMessage()["payload"] shouldBe KgString("x")
        helper.unload()
    }
}
