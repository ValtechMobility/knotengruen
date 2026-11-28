// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.host.editor

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlin.test.Test

class HostNodeSetTest {
    @Test
    fun `node set descriptor describes both node types`() {
        HostNodeSet.ID shouldBe "knotengruen-host/host"
        HostNodeSet.MODULE shouldBe "knotengruen-host"
        HostNodeSet.SET shouldBe "host"
        HostNodeSet.VERSION shouldBe HostNodes.VERSION
        listOf(HostNodeSet.HOST_IN, HostNodeSet.HOST_OUT) shouldContainExactly HostNodeSet.TYPES
        HostNodes().types.map { it.type } shouldContainExactly HostNodeSet.TYPES
        HostNodes().types.map { it.nodeSet }.toSet() shouldBe setOf(HostNodeSet.ID)
        HostNodeSet.TYPES.forEach { type ->
            HostNodeSet.HTML shouldContain """data-template-name="$type""""
            HostNodeSet.HTML shouldContain """data-help-name="$type""""
            HostNodeSet.HTML shouldContain "RED.nodes.registerType('$type'"
        }
        val messages = KgJson.parse(HostNodeSet.MESSAGES_EN_US) as KgObject
        val host = messages["host"] as KgObject
        (host["label"] as KgObject)["channel"] shouldBe KgString("Channel")
        ((host["in"] as KgObject)["paletteLabel"]) shouldBe KgString("host in")
        ((host["out"] as KgObject)["paletteLabel"]) shouldBe KgString("host out")
    }
}
