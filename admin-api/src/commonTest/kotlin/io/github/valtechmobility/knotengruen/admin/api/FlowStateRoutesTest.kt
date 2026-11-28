// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.test.Test

/**
 * `GET/POST /flows/state` and `runtimeState` in `GET /settings`. The first three cases port the
 * flow run state cases of Node-RED's `editor-api/lib/admin/flows_spec.js` 1:1.
 */
class FlowStateRoutesTest {
    private val enabled = testConfig.copy(runtimeState = RuntimeStateSettings(enabled = true, ui = true))

    private fun stubbed(
        config: AdminConfig = enabled,
        get: String = """{"started":true,"state":"started"}""",
        set: suspend (String) -> KgObject = { KgJson.parse("""{"started":false,"state":"stopped"}""") as KgObject },
        block: suspend ServerScope.(MutableList<String>) -> Unit,
    ) {
        val calls = mutableListOf<String>()
        val runtime = FakeRuntime().apply {
            flowStateGet = { KgJson.parse(get) as KgObject }
            flowStateSet = {
                calls += it
                set(it)
            }
        }
        withAdminServer(config, runtime) { block(calls) }
    }

    private suspend fun ServerScope.postState(body: String, type: ContentType = ContentType.Application.Json) =
        client.post("$base/flows/state") {
            header("Accept", "application/json")
            contentType(type)
            setBody(body)
        }

    private suspend fun HttpResponse.json(): String = norm(bodyAsText())

    private fun norm(json: String): String = KgJson.stringify(KgJson.parse(json))

    @Test
    fun `returns flows run state`() = stubbed { _ ->
        val res = client.get("$base/flows/state") {
            header("Accept", "application/json")
            header("Node-RED-Deployment-Type", "reload")
        }
        res.status shouldBe HttpStatusCode.OK
        res.json() shouldBe norm("""{"started":true,"state":"started"}""")
    }

    @Test
    fun `sets flows run state - stopped`() = stubbed { calls ->
        val res = postState("""{"state":"stop"}""")
        res.status shouldBe HttpStatusCode.OK
        res.json() shouldBe norm("""{"started":false,"state":"stopped"}""")
        calls shouldBe listOf("stop")
    }

    @Test
    fun `sets flows run state - bad value`() = stubbed(
        set = { throw AdminApiException(400, "invalid_run_state", "Cannot set runtime state. Invalid state") }
    ) { _ ->
        val res = postState("""{"state":"bad-state"}""")
        res.status shouldBe HttpStatusCode.BadRequest
        res.json() shouldBe norm("""{"code":"invalid_run_state","message":"Cannot set runtime state. Invalid state"}""")
    }

    @Test
    fun aMissingStateReachesTheRuntimeAsEmptyStringAndFormBodiesWork() = stubbed { calls ->
        postState("{}").status shouldBe HttpStatusCode.OK
        postState("""{"state":null}""").status shouldBe HttpStatusCode.OK
        postState("state=start", ContentType.Application.FormUrlEncoded).status shouldBe HttpStatusCode.OK
        calls shouldBe listOf("", "", "start")
    }

    @Test
    fun postIsOnlyRoutedWhenRuntimeStateIsEnabled() = stubbed(config = testConfig) { calls ->
        // Node-RED registers POST /flows/state only with runtimeState.enabled (Express: 404 "Cannot POST")
        postState("""{"state":"stop"}""").status shouldBe HttpStatusCode.NotFound
        calls shouldBe emptyList()
        client.get("$base/flows/state").status shouldBe HttpStatusCode.OK
    }

    @Test
    fun settingsReportRuntimeStateLikeReference() {
        suspend fun ServerScope.runtimeState() =
            KgJson.stringify((KgJson.parse(client.get("$base/settings").bodyAsText()) as KgObject)["runtimeState"])
        withAdminServer { runtimeState() shouldBe """{"enabled":false,"ui":false}""" }
        withAdminServer(enabled) { runtimeState() shouldBe """{"enabled":true,"ui":true}""" }
        withAdminServer(testConfig.copy(runtimeState = RuntimeStateSettings(enabled = true))) {
            runtimeState() shouldBe """{"enabled":true,"ui":false}"""
        }
        // no UI without the endpoint
        withAdminServer(testConfig.copy(runtimeState = RuntimeStateSettings(enabled = false, ui = true))) {
            runtimeState() shouldBe """{"enabled":false,"ui":false}"""
        }
    }

    @Test
    fun aRuntimeWithoutFlowStateSupportReportsItAsUnsupported() = withAdminServer(enabled) {
        for (res in listOf(client.get("$base/flows/state"), postState("""{"state":"stop"}"""))) {
            res.status shouldBe HttpStatusCode.BadRequest
            res.json() shouldBe norm("""{"code":"unsupported","message":"unsupported: flow run state"}""")
        }
    }
}
