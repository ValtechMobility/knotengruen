// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** D48: message catalogs are data, parsed once on first use; node modules have none unless they declare them. */
class MessageCatalogTest {
    @Test
    fun `a catalog parses its json once on first use`() {
        var reads = 0
        val catalog = MessageCatalog("ns/set") {
            reads++
            """{"a":{"b":"text"}}"""
        }
        reads shouldBe 0
        catalog.namespace shouldBe "ns/set"
        ((catalog.content as KgObject)["a"] as KgObject)["b"] shouldBe KgString("text")
        (catalog.content === catalog.content) shouldBe true
        reads shouldBe 1
        catalog.toString() shouldBe "MessageCatalog(ns/set)"
    }

    @Test
    fun `a node module has no catalogs by default`() {
        val module = object : NodeModule {
            override val types: List<NodeType> = emptyList()
        }
        module.messages shouldBe emptyList()
    }
}
