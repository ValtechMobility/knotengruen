package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readBytes
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/** R-ADMIN-19: icons and static editor files of [EditorNodeSet]s. */
class EditorNodeSetAssetsTest {
    private var reads = 0

    private fun asset(contentType: String, text: String) = EditorAsset(contentType) {
        reads++
        text.encodeToByteArray()
    }

    private fun set(
        module: String,
        name: String,
        icons: Map<String, EditorAsset> = emptyMap(),
        files: Map<String, EditorAsset> = emptyMap(),
    ) = EditorNodeSet(module, name, "1.0.0", listOf("$name-type"), "", icons = icons, files = files)

    private val png = "PNG-of-a"
    private val config = testConfig.copy(
        extraNodeSets = listOf(
            set(
                "module-a",
                "one",
                icons = linkedMapOf(
                    "thing.png" to asset("image/png", png),
                    "shadowed.png" to asset("image/png", "png"),
                    "shadowed.svg" to asset("image/svg+xml", "<svg>shadowed</svg>"),
                    "notes.txt" to asset("text/plain", "not an icon")
                ),
                files = mapOf(
                    "/fsm/graph.js" to asset("application/javascript", "var graph = 1;"),
                    "resources/module-a/lib.css" to asset("text/css", "a{}"),
                    "vendor/vendor.js" to asset("application/javascript", "evil()")
                )
            ),
            // second set of the same module: icons merge (first wins), duplicate file paths keep the first
            set(
                "module-a",
                "two",
                icons = mapOf(
                    "thing.png" to asset("image/png", "second"),
                    "two.svg" to asset("image/svg+xml", "<svg>two</svg>"),
                    // only an svg of the same set hides it (one icon directory per set)
                    "shadowed.png" to asset("image/png", "png of two")
                ),
                files = mapOf("fsm/graph.js" to asset("application/javascript", "second"))
            ),
            set("module-b", "b", icons = mapOf("thing.png" to asset("image/png", "PNG-of-b"))),
            set("@scope/module-c", "c", icons = mapOf("c.svg" to asset("image/svg+xml", "<svg>c</svg>"))),
            set("module-d", "d")
        )
    )

    @Test
    fun iconListContainsTheModulesWithIconsLikeGetNodeIcons() = withAdminServer(config) {
        val icons = KgJson.stringify(KgJson.parse(client.get("$base/icons").bodyAsText()))
        // Node-RED scanIconDir: png/gif/svg only, a png/gif hidden by an svg of the same name; dirs deduplicated
        icons shouldContain
            """"module-a":["thing.png","shadowed.svg","two.svg","shadowed.png"],"module-b":["thing.png"],""" +
            """"@scope/module-c":["c.svg"]}"""
        icons shouldStartWith """{"node-red":["""
        icons.contains("module-d") shouldBe false
    }

    @Test
    fun moduleIconsAreServedPerModuleWithFallbackToCoreIcons() = withAdminServer(config) {
        val a = client.get("$base/icons/module-a/thing.png")
        a.bodyAsText() shouldBe png
        a.headers["Content-Type"]!! shouldStartWith "image/png"
        client.get("$base/icons/module-b/thing.png").bodyAsText() shouldBe "PNG-of-b"
        client.get("$base/icons/module-a/two.svg").bodyAsText() shouldBe "<svg>two</svg>"
        client.get("$base/icons/module-a/shadowed.png").bodyAsText() shouldBe "png"
        client.get("$base/icons/@scope/module-c/c.svg").bodyAsText() shouldBe "<svg>c</svg>"
        // another module's icon is not visible; Node-RED's own icons are
        val coreInject = client.get("$base/icons/node-red/inject.svg").bodyAsText()
        client.get("$base/icons/module-a/inject.svg").bodyAsText() shouldBe coreInject
        val fallback = client.get("$base/icons/node-red/missing.svg").bodyAsText()
        client.get("$base/icons/module-d/thing.png").bodyAsText() shouldBe fallback
        client.get("$base/icons/node-red/thing.png").bodyAsText() shouldBe fallback
        client.get("$base/icons/module-a/..png").bodyAsText() shouldBe fallback
    }

    @Test
    fun declaredFilesAreServedAtTheirPathWithTheirContentType() = withAdminServer(config) {
        val graph = client.get("$base/fsm/graph.js")
        graph.status shouldBe HttpStatusCode.OK
        graph.headers["Content-Type"]!! shouldStartWith "application/javascript"
        graph.bodyAsText() shouldBe "var graph = 1;"
        val css = client.get("$base/resources/module-a/lib.css")
        css.bodyAsText() shouldBe "a{}"
        css.headers["Content-Type"]!! shouldStartWith "text/css"
        client.get("$base/fsm/other.js").status shouldBe HttpStatusCode.NotFound
        client.get("$base/resources/module-a/other.css").status shouldBe HttpStatusCode.NotFound
        client.get("$base/fsm/%2E%2E/fsm/graph.js").status shouldBe HttpStatusCode.NotFound
        client.get("$base/fsm%2Fgraph.js").status shouldBe HttpStatusCode.NotFound
        // the editor's own files win over declared ones
        client.get("$base/vendor/vendor.js").bodyAsText().contains("evil()") shouldBe false
    }

    @Test
    fun textResponsesOfStaticFilesCarryExpressCharset() = withAdminServer(config) {
        // send/mime 1.x (express static, res.sendFile): text/*, application/javascript and application/json get UTF-8
        client.get("$base/fsm/graph.js").headers["Content-Type"] shouldBe "application/javascript; charset=UTF-8"
        client.get("$base/resources/module-a/lib.css").headers["Content-Type"] shouldBe "text/css; charset=UTF-8"
        client.get("$base/red/red.js").headers["Content-Type"] shouldBe "application/javascript; charset=UTF-8"
        client.get("$base/red/style.min.css").headers["Content-Type"] shouldBe "text/css; charset=UTF-8"
        client.get("$base/debug/view/debug-utils.js").headers["Content-Type"] shouldBe
            "application/javascript; charset=UTF-8"
        client.get("$base/icons/module-a/thing.png").headers["Content-Type"] shouldBe "image/png"
        client.get("$base/red/images/deploy-full.svg").headers["Content-Type"] shouldBe "image/svg+xml"
    }

    @Test
    fun declaredFilesShadowedByAdminRoutesOrEditorFilesAreReportedOncePerPath(): kotlinx.coroutines.test.TestResult {
        val runtime = FakeRuntime()
        val a = asset("application/javascript", "x")
        val shadowing = config.copy(
            extraNodeSets = config.extraNodeSets + set(
                "module-e",
                "e",
                files = linkedMapOf(
                    "/settings" to a,
                    "nodes/module-e/e" to a,
                    "icons/module-e/e.png" to a,
                    "locales/module-e" to a,
                    "debug/view/x.js" to a,
                    // POST only: not shadowed for GET
                    "inject/abc" to a,
                    "red/red.js" to a,
                    "e/own.js" to a,
                    // declared before by module-a: first declaration wins, no route collision
                    "fsm/graph.js" to a
                )
            )
        )
        // assertions inside: on JS the test result is a promise that completes after this function returns
        return withAdminServer(shadowing, runtime) {
            client.get("$base/e/own.js").bodyAsText() shouldBe "x"
            // a POST-only node admin route does not shadow GET: the declared file is served
            client.get("$base/inject/abc").bodyAsText() shouldBe "x"
            runtime.warnings.map { it.substringBefore(" of node set") } shouldBe listOf(
                "editor file /vendor/vendor.js",
                "editor file /settings",
                "editor file /nodes/module-e/e",
                "editor file /icons/module-e/e.png",
                "editor file /locales/module-e",
                "editor file /debug/view/x.js",
                "editor file /red/red.js"
            )
            runtime.warnings.last() shouldBe "editor file /red/red.js of node set module-e/e is never served: " +
                "the editor or the Admin API serves GET /red/red.js"
        }
    }

    @Test
    fun assetsAreReadOnlyWhenRequested() = withAdminServer(config) {
        reads shouldBe 0
        client.get("$base/icons").status shouldBe HttpStatusCode.OK
        reads shouldBe 0
        client.get("$base/fsm/graph.js").readBytes().size shouldBe "var graph = 1;".length
        reads shouldBe 1
    }

    @Test
    fun declaredFilesAreServedUnderTheAdminRoot() = withAdminServer(config.copy(adminRoot = "/admin")) {
        client.get("$base/fsm/graph.js").bodyAsText() shouldBe "var graph = 1;"
        client.get("$base/icons/module-a/thing.png").bodyAsText() shouldBe png
    }

    @Test
    fun invalidIconNamesAndFilePathsAreRejected() {
        val a = asset("image/png", "x")
        for (icon in listOf("", ".", "..", "a/b.png", "a\\b.png")) {
            shouldThrow<IllegalArgumentException> { set("m", "s", icons = mapOf(icon to a)) }.message!! shouldContain
                "icon"
        }
        for (path in listOf("", "/", "../x.js", "a/../b.js", "a//b.js", "./a.js", "a\\b.js", "a.js?x", "a#b", "%2e")) {
            shouldThrow<IllegalArgumentException> { set("m", "s", files = mapOf(path to a)) }.message!! shouldContain
                "file"
        }
        set("m", "s", files = mapOf("/a/b.js" to a, "c.js" to a)).files.keys shouldBe setOf("/a/b.js", "c.js")
        EditorAsset("text/plain") { byteArrayOf(1) }.bytes().toList() shouldBe listOf<Byte>(1)
        for (type in listOf("", " ", "png", "image/", "/png")) {
            shouldThrow<IllegalArgumentException> { EditorAsset(type) { byteArrayOf() } }.message!! shouldContain
                "content type"
        }
    }
}
