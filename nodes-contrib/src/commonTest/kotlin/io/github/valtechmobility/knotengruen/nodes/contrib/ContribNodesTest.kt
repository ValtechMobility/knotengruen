// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class ContribNodesTest {
    @Test
    fun `the counter state is in memory by default and in node context with counterStateInContext`() {
        ContribNodes().counterStateInContext shouldBe false
        val module = ContribNodes(counterStateInContext = true)
        module.counterStateInContext shouldBe true
        module.types.map { it.type } shouldContainExactly ContribNodes().types.map { it.type }
        module.types.map { it.nodeSet } shouldContainExactly ContribNodes().types.map { it.nodeSet }
        ContribNodes(counterStateInContext = false).types.last() shouldBe CounterNode.type
    }

    @Test
    fun `node sets are the packages' and their catalogs use the set ids as namespaces (D48)`() {
        ContribNodes().types.map { it.nodeSet } shouldContainExactly listOf(
            ContribNodes.THROTTLE_ID,
            ContribNodes.COUNTER_ID
        )
        ContribNodes().messages.map { it.namespace } shouldContainExactly listOf(
            "node-red-contrib-counter/counter",
            "node-red-contrib-throttle/throttle"
        )
        val i18n = I18n(ContribNodes().messages)
        i18n.translate("${ContribNodes.THROTTLE_ID}:throttle.errors.unknown-type", mapOf("type" to "x")) shouldBe
            "unknown throttle type 'x'"
        I18n.keys.translate("${ContribNodes.THROTTLE_ID}:throttle.errors.unknown-type") shouldBe
            "throttle.errors.unknown-type"
    }
}
