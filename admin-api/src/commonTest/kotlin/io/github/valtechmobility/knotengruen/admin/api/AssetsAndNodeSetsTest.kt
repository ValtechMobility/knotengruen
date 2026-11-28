package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

class AssetsAndNodeSetsTest {
    private val extra = EditorNodeSet(
        module = "my-module",
        name = "things",
        version = "1.2.3",
        types = listOf("thing in", "thing out"),
        html = """<script type="text/html" data-template-name="thing in"><div></div></script>
<script type="text/javascript">RED.nodes.registerType('thing in',{category:'x'});</script>
<script type="text/html" data-help-name="thing in"><p>help in</p></script>
<script type="text/html" data-help-name="thing in" data-lang="de"><p>Hilfe</p></script>
""",
        messages = mapOf(
            "en-US" to """{"thing":{"label":"Thing","other":"Other"}}""",
            "de" to """{"thing":{"label":"Ding"}}"""
        )
    )
    private val config = testConfig.copy(extraNodeSets = listOf(extra))

    private suspend fun ServerScope.json(path: String): KgValue =
        KgJson.parse(client.get(base + path) { header("Accept", "application/json") }.bodyAsText())

    @Test
    fun directoryAssetSourceReadsAndListsButRejectsTraversal() {
        val source = DirectoryAssetSource(TestPaths.NODES)
        source.list("") shouldContain "core"
        source.list("icons") shouldContain "inject.svg"
        source.list("nope") shouldBe emptyList()
        source.list("icons/inject.svg") shouldBe emptyList()
        source.readText("package.json")!! shouldContain "@node-red/nodes"
        source.read("icons") shouldBe null
        source.read("../nodes/package.json") shouldBe null
        source.list("core/../core") shouldBe emptyList()
        source.toString() shouldContain TestPaths.NODES
    }

    @Test
    fun defaultNodeSetsIncludeTheInertTlsAndProxyConfigNodes() = withAdminServer {
        // `tls-config` and `http proxy` are registered (inert, D12): the editor needs their definitions so the
        // http request dialog can create them also with a hand-built AdminConfig (InScopeNodeSets.ALL)
        InScopeNodeSets.ALL shouldContain "node-red/tls"
        InScopeNodeSets.ALL shouldContain "node-red/httpproxy"
        val list = KgJson.stringify(json("/nodes"))
        list shouldContain """"id":"node-red/tls","name":"tls","types":["tls-config"]"""
        list shouldContain """"id":"node-red/httpproxy","name":"httpproxy","types":["http proxy"]"""
        client.get("$base/nodes").bodyAsText() shouldContain """data-template-name="tls-config""""
    }

    @Test
    fun assetPathsJoinOnlySafeSegments() {
        AssetPaths.join(listOf("a", "b.js")) shouldBe "a/b.js"
        AssetPaths.join(emptyList()) shouldBe null
        AssetPaths.join(listOf("a", "..")) shouldBe null
        AssetPaths.join(listOf("a\\b")) shouldBe null
        AssetPaths.join(listOf(".")) shouldBe null
        AssetPaths.segments("a//b") shouldBe null
    }

    @Test
    fun extraNodeSetsAreServedLikeThirdPartyModules() = withAdminServer(config) {
        val list = KgJson.stringify(json("/nodes"))
        list shouldContain
            """{"id":"my-module/things","name":"things","types":["thing in","thing out"],"enabled":true,""" +
            """"local":false,"user":false,"module":"my-module","version":"1.2.3"}"""
        KgJson.stringify(json("/nodes/my-module")) shouldBe
            """{"name":"my-module","version":"1.2.3","local":false,"user":false,"nodes":[""" +
            KgJson.stringify((json("/nodes/my-module/things") as KgObject)) + """],"plugins":[]}"""
        val html = client.get("$base/nodes") { header("Accept-Language", "de") }.bodyAsText()
        html shouldContain "<!-- --- [red-module:my-module/things] --- -->"
        html shouldContain "Hilfe"
        html shouldNotContain "help in"
        client.get("$base/nodes/my-module/things").bodyAsText() shouldContain "<p>help in</p>"
        // catalogs: per set and all non-core sets keyed by set id (the editor's namespace for them)
        KgJson.stringify(json("/nodes/my-module/things/messages?lng=de")) shouldBe
            """{"thing":{"label":"Ding","other":"Other"}}"""
        KgJson.stringify(json("/nodes/messages?lng=en-US")) shouldBe
            """{"my-module/things":{"thing":{"label":"Thing","other":"Other"}}}"""
        KgJson.stringify(json("/locales/my-module/things?lng=en-US")) shouldBe
            """{"thing":{"label":"Thing","other":"Other"}}"""
        // core module unchanged
        (json("/nodes/node-red") as KgObject)["name"].toString() shouldNotBe ""
        client.get("$base/nodes/nope").status shouldBe HttpStatusCode.NotFound
    }

    @Test
    fun nodeAdminRoutesRunThroughWithRuntime(): kotlinx.coroutines.test.TestResult {
        val calls = mutableListOf<String>()
        val runtime = object : AdminRuntime by FakeRuntime() {
            override val nodeTypes = listOf(
                NodeType(
                    "t",
                    "node-red/t",
                    adminRoutes = listOf(
                        AdminRoute("POST", "/t/{id}") { _, _ ->
                            calls += "handler"
                            AdminResponse(200)
                        }
                    )
                ) { error("not used") }
            )

            override suspend fun <T> withRuntime(block: suspend () -> T): T {
                calls += "enter"
                return block().also { calls += "exit" }
            }
        }
        return kotlinx.coroutines.test.runTest {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val server = AdminServer(runtime, testConfig)
                val port = server.start(0, "127.0.0.1")
                val client = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO)
                try {
                    client.post("http://127.0.0.1:$port/t/1").status shouldBe HttpStatusCode.OK
                } finally {
                    client.close()
                    server.stop()
                }
            }
            calls shouldBe listOf("enter", "handler", "exit")
        }
    }
}
