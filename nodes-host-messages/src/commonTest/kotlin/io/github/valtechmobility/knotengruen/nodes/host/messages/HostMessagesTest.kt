// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.host.messages

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class HostMessagesTest {
    @Test
    fun `the host set's catalog holds the bridge nodes' texts`() {
        HostMessages.catalogs.map { it.namespace } shouldContainExactly listOf("knotengruen-host/host")
        val errors = ((HostMessages.catalogs.single().content as KgObject)["host"] as KgObject)["errors"] as KgObject
        errors["no-channel"] shouldBe KgString("no channel configured")
        errors.keys().toList() shouldContainExactly listOf("no-channel", "no-collector", "collector-too-slow")
    }
}
