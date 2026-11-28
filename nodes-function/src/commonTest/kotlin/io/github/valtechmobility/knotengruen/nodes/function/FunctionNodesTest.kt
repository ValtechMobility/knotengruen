// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.function

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlin.test.Test

/** R-EMBED-17 / R-FUNCTION-15: the configurable form of [FunctionNodes]. */
class FunctionNodesTest {
    @Test
    fun `without the option FunctionNodes(…) is the FunctionNodes object`() {
        FunctionNodes(filterStateInContext = false) shouldBeSameInstanceAs FunctionNodes
    }

    @Test
    fun `with the option only the rbe type differs`() {
        val module = FunctionNodes(filterStateInContext = true)
        module.types.map { it.type } shouldContainExactly FunctionNodes.types.map { it.type }
        module.types.map { it.nodeSet } shouldContainExactly FunctionNodes.types.map { it.nodeSet }
        module.types.zip(FunctionNodes.types).forEach { (on, off) ->
            if (on.type == "rbe") on shouldNotBe off else on shouldBe off
        }
        module.messages shouldBe FunctionNodes.messages
    }
}
