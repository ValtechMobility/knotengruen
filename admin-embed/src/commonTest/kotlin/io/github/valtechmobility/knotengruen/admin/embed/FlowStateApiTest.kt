// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.AdminApiException
import io.github.valtechmobility.knotengruen.admin.api.RuntimeStateSettings
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertFailsWith

/**
 * Port of the "flow run state" cases of Node-RED's `runtime/lib/api/flows_spec.js` (getState/setState)
 * against [EmbeddedAdminRuntime] on a started [Knotengruen] (Node-RED's spy on startFlows/stopFlows becomes the
 * observable [Knotengruen.flowState]).
 */
class FlowStateApiTest {
    private fun apiTest(enabled: Boolean = true, block: suspend (EmbeddedAdminRuntime, Knotengruen) -> Unit) = runTest {
        withContext(Dispatchers.Default) {
            val knotengruen = Knotengruen { nodes(CommonNodes) }
            knotengruen.setFlows(INJECT_CHANGE_DEBUG.replace("\"change\"", "\"junction\""))
            knotengruen.start()
            val api = EmbeddedAdminRuntime(
                knotengruen,
                InMemoryAdminSettingsStore(),
                RelayEvents(),
                RuntimeStateSettings(enabled = enabled, ui = true)
            )
            try {
                block(api, knotengruen)
            } finally {
                knotengruen.close()
            }
        }
    }

    private fun KgObject.state() = (this["state"] as KgString).value

    @Test
    fun `gets flows run state`() = apiTest { api, _ ->
        api.getFlowState().state() shouldBe "start"
    }

    @Test
    fun `permits getting flows run state when setting disabled`() = apiTest(enabled = false) { api, _ ->
        api.getFlowState().state() shouldBe "start"
    }

    @Test
    fun `start flows`() = apiTest { api, knotengruen ->
        api.setFlowState("start").state() shouldBe "start"
        knotengruen.flowState.value shouldBe Knotengruen.FlowState.STARTED
    }

    @Test
    fun `stop flows`() = apiTest { api, knotengruen ->
        api.setFlowState("stop").state() shouldBe "stop"
        knotengruen.flowState.value shouldBe Knotengruen.FlowState.STOPPED
    }

    @Test
    fun `rejects starting flows when setting disabled`() = apiTest(enabled = false) { api, knotengruen ->
        knotengruen.stopFlows()
        val err = assertFailsWith<AdminApiException> { api.setFlowState("start") }
        knotengruen.flowState.value shouldBe Knotengruen.FlowState.STOPPED
        err.code shouldBe "not_allowed"
        err.status shouldBe 405
    }

    @Test
    fun `rejects stopping flows when setting disabled`() = apiTest(enabled = false) { api, knotengruen ->
        val err = assertFailsWith<AdminApiException> { api.setFlowState("stop") }
        knotengruen.flowState.value shouldBe Knotengruen.FlowState.STARTED
        err.code shouldBe "not_allowed"
        err.status shouldBe 405
    }

    @Test
    fun `rejects setting invalid flows run state`() = apiTest { api, knotengruen ->
        val err = assertFailsWith<AdminApiException> { api.setFlowState("bad-state") }
        knotengruen.flowState.value shouldBe Knotengruen.FlowState.STARTED
        err.code shouldBe "invalid_run_state"
        err.status shouldBe 400
    }
}
