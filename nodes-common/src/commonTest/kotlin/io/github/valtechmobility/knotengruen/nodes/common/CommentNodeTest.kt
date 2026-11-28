// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** Port of `test/nodes/core/common/90-comment_spec.js`. */
class CommentNodeTest {
    @Test
    fun `should be loaded`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(CommentNode.type), """[{"id":"n1","type":"comment","name":"comment"}]""")
        helper.getNode("n1")!!.name shouldBe "comment"
        helper.unload()
    }
}
