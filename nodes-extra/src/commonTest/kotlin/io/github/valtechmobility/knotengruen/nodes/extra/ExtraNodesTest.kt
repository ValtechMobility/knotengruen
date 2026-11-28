// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KnotengruenBuild
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** R-EXTRA-1 (node sets), D48 (catalogs). */
class ExtraNodesTest {
    @Test
    fun versionIsTheProjectVersionFromGradleProperties() {
        val property = RepoPaths.readText("gradle.properties").lines()
            .single { it.startsWith("knotengruen.version=") }.substringAfter('=').trim()
        KnotengruenBuild.VERSION shouldBe property
        ExtraNodes.VERSION shouldBe property
    }

    @Test
    fun `ExtraNodes registers its types in their node sets`() {
        ExtraNodes().types.map { it.type to it.nodeSet } shouldContainExactly listOf(
            "start" to ExtraNodes.START_ID,
            "datetime_switch" to ExtraNodes.DATETIME_SWITCH_ID,
            "location_switch" to ExtraNodes.LOCATION_SWITCH_ID
        )
        ExtraNodes.START_ID shouldBe "knotengruen-extra/start"
    }

    @Test
    fun `the catalogs use the set ids as namespaces (D48)`() {
        ExtraNodes().messages.map { it.namespace } shouldContainExactly listOf(
            ExtraNodes.DATETIME_SWITCH_ID,
            ExtraNodes.LOCATION_SWITCH_ID,
            ExtraNodes.START_ID
        )
        val key = "${ExtraNodes.LOCATION_SWITCH_ID}:location_switch.errors.no-provider"
        I18n(ExtraNodes().messages).translate(key) shouldBe "location_switch: no location provider configured"
        I18n.keys.translate(key) shouldBe "location_switch.errors.no-provider"
    }

    @Test
    fun `ExtraNodes takes the time zone for time-based node types`() {
        ExtraNodes(KnotengruenTimeZone.UTC).timeZone shouldBe KnotengruenTimeZone.UTC
        ExtraNodes().timeZone shouldBe null
    }

    @Test
    fun `ExtraNodes takes the location provider`() {
        val provider = LocationProvider { Location(1.0, 2.0) }
        ExtraNodes(locationProvider = provider).locationProvider shouldBe provider
        ExtraNodes(KnotengruenTimeZone.UTC, provider).locationProvider shouldBe provider
        ExtraNodes().locationProvider shouldBe null
        Location(1.0, 2.0) shouldBe Location(lat = 1.0, lng = 2.0)
    }
}
