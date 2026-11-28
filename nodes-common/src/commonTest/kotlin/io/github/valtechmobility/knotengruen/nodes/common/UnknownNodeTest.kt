// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/common/98-unknown_spec.js`. */
class UnknownNodeTest {
    @Test
    fun `should be loaded`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(UnknownNode.type), """[{"id":"n1","type":"unknown","name":"unknown"}]""")
        helper.getNode("n1")!!.name shouldBe "unknown"
        helper.unload()
    }
}
