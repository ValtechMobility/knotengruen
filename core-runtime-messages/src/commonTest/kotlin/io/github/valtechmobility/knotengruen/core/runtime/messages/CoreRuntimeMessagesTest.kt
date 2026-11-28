// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.messages

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** D48: Node-RED 5.0.8's en-US texts as data (only those the runtime emits, see CatalogKeySelectionTest). */
class CoreRuntimeMessagesTest {
    private fun text(namespace: String, path: String): KgString? {
        val catalog = CoreRuntimeMessages.catalogs.single { it.namespace == namespace }
        return path.split('.').fold(catalog.content) { node, part -> (node as KgObject)[part] } as? KgString
    }

    @Test
    fun `the node-red and runtime namespaces are provided`() {
        CoreRuntimeMessages.catalogs.map { it.namespace } shouldContainExactly listOf("node-red", "runtime")
    }

    @Test
    fun `texts are Node-RED's`() {
        text("node-red", "inject.errors.toolong") shouldBe KgString("Interval too large")
        text("node-red", "switch.errors.too-many") shouldBe KgString("too many pending messages in switch node")
        text("runtime", "nodes.flow.error-loop") shouldBe KgString("Message exceeded maximum number of catches")
    }
}
