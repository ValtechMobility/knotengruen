package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.delete
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.contentType
import kotlin.test.Test

class AdminServerTest {
    private suspend fun ServerScope.json(path: String, vararg headers: Pair<String, String>): KgValue =
        KgJson.parse(client.get(base + path) { headers.forEach { (k, v) -> header(k, v) } }.bodyAsText())

    @Test
    fun servesUnderAdminRoot() = withAdminServer(testConfig.copy(adminRoot = "/red-admin/")) {
        client.get("$base/").bodyAsText() shouldContain "<title>Node-RED</title>"
        client.get("$base/settings").status shouldBe HttpStatusCode.OK
        client.get(base.removeSuffix("/red-admin") + "/settings").status shouldBe HttpStatusCode.NotFound
        // editor-api ui.ensureSlash: 301 to the root with a trailing slash, query kept; the Location is relative so a
        // reverse proxy with another public prefix (e.g. /tools/nodered -> /red-admin) still resolves it correctly
        client.get(base).let {
            it.status shouldBe HttpStatusCode.MovedPermanently
            it.headers["Location"] shouldBe "./red-admin/"
        }
        client.get("$base?a=1&b=2").headers["Location"] shouldBe "./red-admin/?a=1&b=2"
    }

    @Test
    fun servesStaticFilesAndIcons() = withAdminServer {
        client.get("$base/red/keymap.json").status shouldBe HttpStatusCode.OK
        client.get("$base/red/nope.js").status shouldBe HttpStatusCode.NotFound
        client.get("$base/red/..%2F..%2Fpackage.json").status shouldBe HttpStatusCode.NotFound
        val icon = client.get("$base/icons/node-red/inject.svg")
        icon.headers["Content-Type"]!! shouldStartWith "image/svg+xml"
        // unknown icons and modules fall back to the default node icon
        val fallback = client.get("$base/icons/other-module/missing.svg").bodyAsText()
        client.get("$base/icons/@scope/module/inject.svg").bodyAsText() shouldBe
            client.get("$base/icons/node-red/inject.svg").bodyAsText()
        fallback shouldContain "<svg"
        client.get("$base/icons/node-red/..svg").bodyAsText() shouldBe fallback
        client.get("$base/resources/node-red/x.js").status shouldBe HttpStatusCode.NotFound
    }

    @Test
    fun servesDebugViewAssets() = withAdminServer {
        client.get("$base/debug/view/view.html").bodyAsText() shouldContain "debug-utils.js"
        client.get("$base/debug/view/debug-utils.js").headers["Content-Type"]!! shouldContain "javascript"
        client.get("$base/debug/view/nope.js").status shouldBe HttpStatusCode.NotFound
    }

    @Test
    fun rejectsUnsupportedFeaturesClearly() = withAdminServer {
        for (response in listOf(
            client.post("$base/nodes"),
            client.put("$base/nodes/node-red/inject"),
            client.delete("$base/nodes/node-red"),
            client.post("$base/library/local/flows/x.json") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            },
            client.get("$base/context/global"),
            client.delete("$base/context/flow/x/y")
        )) {
            response.status shouldBe HttpStatusCode.BadRequest
            response.bodyAsText() shouldContain "\"message\":\"unsupported: "
        }
        client.get("$base/library/local/flows").bodyAsText() shouldBe "[]"
        // like Node-RED's localfilesystem library for a missing entry (conformance/admin/editor/library)
        client.get("$base/library/local/flows/x.json").let {
            it.status shouldBe HttpStatusCode.BadRequest
            it.bodyAsText() shouldBe """{"code":"unexpected_error","message":"Library Entry not found x.json"}"""
        }
    }

    @Test
    fun endpointsOfDisabledFeaturesAreNotRouted() = withAdminServer {
        // COMPATIBILITY §2 Admin API: no handler, so 404 instead of Node-RED's responses
        for (response in listOf(
            // without runtimeState.enabled Node-RED routes no POST /flows/state either (GET: FlowStateRoutesTest)
            client.post("$base/flows/state"),
            client.get("$base/diagnostics"),
            client.post("$base/auth/token"),
            client.post("$base/auth/revoke"),
            client.get("$base/projects")
        )) {
            response.status shouldBe HttpStatusCode.NotFound
            // Express' final handler page
            response.headers["Content-Type"] shouldBe "text/html; charset=utf-8"
            response.headers["Content-Security-Policy"] shouldBe "default-src 'none'"
            response.headers["X-Content-Type-Options"] shouldBe "nosniff"
            response.bodyAsText() shouldContain "<pre>Cannot ${response.request.method.value} /"
        }
        // a route of another method does not turn this into 405
        client.put("$base/settings").bodyAsText() shouldBe expressErrorPage("Cannot PUT /settings")
        client.get("$base/auth/login").bodyAsText() shouldBe "{}"
        client.get("$base/auth/login").headers["Content-Type"] shouldBe "application/json; charset=utf-8"
    }

    @Test
    fun expressErrorPageEscapesHtml() {
        expressErrorPage("Cannot GET /<a>&'\"") shouldBe "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n" +
            "<meta charset=\"utf-8\">\n<title>Error</title>\n</head>\n<body>\n" +
            "<pre>Cannot GET /&lt;a&gt;&amp;&#39;&quot;</pre>\n</body>\n</html>\n"
    }

    @Test
    fun nodeEndpoints() = withAdminServer {
        client.get("$base/nodes/other").status shouldBe HttpStatusCode.NotFound
        // core sets have no own i18n namespace (their texts are in `node-red`): `{}` like Node-RED
        KgJson.stringify(json("/nodes/node-red/inject/messages?lng=en-US")) shouldBe "{}"
        json("/locales/node-red?lng=en-US").let { (it as KgObject).containsKey("inject") shouldBe true }
        KgJson.stringify(json("/nodes/other/set/messages")) shouldBe "{}"
        // Accept-Language: highest quality wins, invalid languages fall back to en-US
        val de = client.get("$base/nodes") { header("Accept-Language", "en-US;q=0.5, de;q=0.9") }.bodyAsText()
        de shouldBe client.get("$base/nodes") { header("Accept-Language", "de") }.bodyAsText()
        client.get("$base/nodes") { header("Accept-Language", "x_y") }.bodyAsText() shouldBe
            client.get("$base/nodes").bodyAsText()
        // deferred node types are not offered
        val html = client.get("$base/nodes").bodyAsText()
        html shouldContain "data-template-name=\"inject\""
        (html.contains("data-template-name=\"function\"")) shouldBe false
        (html.contains("data-template-name=\"mqtt in\"")) shouldBe false
        // a set without help in the requested language falls back; unknown help shows like Node-RED ("null")
        client.get("$base/nodes/node-red/junction").bodyAsText() shouldContain "null"
    }

    @Test
    fun flowErrors() = withAdminServer {
        val bad = client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            contentType(ContentType.Application.Json)
            setBody("{nope")
        }
        bad.status shouldBe HttpStatusCode.BadRequest
        val missing = client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        // Node-RED's TypeError text
        missing.bodyAsText() shouldBe
            """{"code":"unexpected_error","message":"Cannot read properties of undefined (reading 'forEach')"}"""
        for ((body, message) in listOf(
            """{"flows":null}""" to "Cannot read properties of null (reading 'forEach')",
            """{"flows":"x"}""" to "config.forEach is not a function"
        )) {
            client.post("$base/flows") {
                header("Node-RED-API-Version", "v2")
                contentType(ContentType.Application.Json)
                setBody(body)
            }.bodyAsText() shouldBe """{"code":"unexpected_error","message":"$message"}"""
        }
        client.post("$base/flows") { header("Node-RED-API-Version", "v9") }.status shouldBe HttpStatusCode.BadRequest
        client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            header("Node-RED-Deployment-Type", "flows")
            contentType(ContentType.Application.Json)
            setBody("""{"flows":[]}""")
        }
            .status shouldBe HttpStatusCode.OK
        runtime.deployments.last() shouldBe DeploymentType.FLOWS
        client.post("$base/flows") { header("Node-RED-Deployment-Type", "reload") }.status shouldBe
            HttpStatusCode.NoContent
        // non-JSON bodies are ignored like express does
        client.post("$base/flow") {
            contentType(ContentType.Text.Plain)
            setBody("x")
        }.bodyAsText() shouldBe
            """{"code":"unexpected_error","message":"missing nodes property"}"""
    }

    @Test
    fun adminRoutesReceiveFormBodiesAndReturnBodies() {
        var received: KgValue = KgObject()
        val runtime = object : AdminRuntime by FakeRuntime() {
            override val nodeTypes = listOf(
                NodeType(
                    "t",
                    "node-red/t",
                    adminRoutes = listOf(
                        AdminRoute("post", "/t/{id}") { _, request ->
                            received = request.body
                            AdminResponse(200, KgString("text ${request.pathParams["id"]}"))
                        },
                        AdminRoute("GET", "/t/{id}/json") { _, _ ->
                            AdminResponse(202, KgArray(mutableListOf(KgString("a"))))
                        },
                        AdminRoute("GET", "/t/{id}/boom") { _, _ -> throw IllegalStateException("boom") },
                        AdminRoute("GET", "/t/{id}/denied") { _, _ -> throw AdminApiException(403, "denied", "no") }
                    )
                ) { error("not used") }
            )
        }
        withAdminServer(runtime = FakeRuntime()) {
            val server = AdminServer(runtime, testConfig)
            val port = server.start(0, "127.0.0.1")
            try {
                val b = "http://127.0.0.1:$port"
                client.submitForm(
                    "$b/t/42",
                    Parameters.build {
                        append("a", "1 2")
                        append("b", "")
                    }
                ).bodyAsText() shouldBe
                    "text 42"
                KgJson.stringify(received) shouldBe """{"a":"1 2","b":""}"""
                client.get("$b/t/1/json").let {
                    it.status.value shouldBe 202
                    it.bodyAsText() shouldBe """["a"]"""
                }
                client.get("$b/t/1/boom").bodyAsText() shouldBe """{"code":"unexpected_error","message":"boom"}"""
                client.get("$b/t/1/denied").let {
                    it.status.value shouldBe 403
                    it.bodyAsText() shouldBe
                        """{"code":"denied","message":"no"}"""
                }
            } finally {
                server.stop()
            }
        }
    }

    @Test
    fun missingEditorPackageGives404() =
        withAdminServer(testConfig.copy(editorClient = DirectoryAssetSource("/nonexistent/editor"))) {
            client.get("$base/").status shouldBe HttpStatusCode.NotFound
            KgJson.stringify(json("/locales/editor?lng=en-US")) shouldBe "{}"
        }
}
