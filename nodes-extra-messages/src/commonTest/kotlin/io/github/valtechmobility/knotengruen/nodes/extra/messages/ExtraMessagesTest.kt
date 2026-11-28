// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra.messages

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class ExtraMessagesTest {
    private fun text(namespace: String, path: String): KgString? {
        val catalog = ExtraMessages.catalogs.single { it.namespace == namespace }
        return path.split('.').fold(catalog.content) { node, part -> (node as KgObject)[part] } as? KgString
    }

    @Test
    fun `one catalog per node set`() {
        ExtraMessages.catalogs.map { it.namespace } shouldContainExactly listOf(
            "knotengruen-extra/datetime_switch",
            "knotengruen-extra/location_switch",
            "knotengruen-extra/start"
        )
        text("knotengruen-extra/start", "start.errors.read") shouldBe
            KgString("failed to read context flag '__key__': __error__")
        text("knotengruen-extra/datetime_switch", "datetime_switch.status.invalid-rules") shouldBe
            KgString("invalid rules")
        text("knotengruen-extra/location_switch", "location_switch.geojson.ring-too-short") shouldBe
            KgString("a ring needs at least __min__ positions")
    }
}
