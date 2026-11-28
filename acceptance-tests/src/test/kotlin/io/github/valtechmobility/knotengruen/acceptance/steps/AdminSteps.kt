package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.admin.api.DirectoryAssetSource
import io.github.valtechmobility.knotengruen.admin.embed.AdminSettingsStore
import io.github.valtechmobility.knotengruen.admin.embed.FileAdminSettingsStore
import io.github.valtechmobility.knotengruen.admin.embed.InMemoryAdminSettingsStore
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdmin
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdminConfig
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.time.Duration
import java.util.concurrent.CompletionStage
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

/**
 * Steps of the admin spec: a [KnotengruenAdmin] on a loopback port, driven like the editor with `java.net.http`
 * (Admin API requests and a `/comms` websocket). Needs `@real-time`.
 */
class AdminSteps {
    private var admin: KnotengruenAdmin? = null
    private var adminConfig: KnotengruenAdminConfig? = null
    private var base = ""
    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    private val sockets = mutableListOf<CommsClient>()
    private var comms: CommsClient? = null
    private var response: HttpResponse<String>? = null
    private var revision: String? = null
    private var lastFlows: String? = null
    private var userDir: String? = null

    private var cleanupRegistered = false

    /** Registered on first use: glue objects are created before the scenario's hooks run. */
    private fun registerCleanup() {
        if (cleanupRegistered) return
        cleanupRegistered = true
        world.onClose {
            sockets.forEach { it.close() }
            admin?.let { a -> world.clock.run { a.stop() } }
            http.shutdownNow()
        }
    }

    private fun config(adminRoot: String = "/", logsToDebugSidebar: Boolean = true, store: AdminSettingsStore? = null) =
        KnotengruenAdminConfig(
            editorClient = DirectoryAssetSource(
                RepoPaths.resolve("tools/reference/node_modules/@node-red/editor-client")
            ),
            nodes = DirectoryAssetSource(RepoPaths.resolve("tools/reference/node_modules/@node-red/nodes")),
            adminRoot = adminRoot,
            logsToDebugSidebar = logsToDebugSidebar,
            settingsStore = store ?: InMemoryAdminSettingsStore()
        )

    private fun startAdmin(config: KnotengruenAdminConfig) {
        registerCleanup()
        val knotengruen = world.knotengruen
        val a = KnotengruenAdmin(knotengruen, config)
        val port = world.clock.run {
            knotengruen.start()
            a.start(port = 0, host = "127.0.0.1")
        }
        admin = a
        adminConfig = config
        base = "http://127.0.0.1:$port" + config.adminRoot.trimEnd('/')
    }

    private fun stopAdmin() {
        admin?.let { a -> world.clock.run { a.stop() } }
        admin = null
    }

    @Given("^a KnotengruenAdmin for it (?:is )?started on a free port of 127.0.0.1(?: with adminRoot $Q)?$")
    fun anAdmin(adminRoot: String?) {
        startAdmin(config(adminRoot = adminRoot ?: "/"))
    }

    @Given("^an editor client connected to \"/comms\"$")
    fun anEditorClient() {
        comms = connect()
    }

    private fun connect(): CommsClient {
        val client = CommsClient(http, base.replace("http://", "ws://") + "/comms")
        listOf("notification/#", "status/#", "debug").forEach { client.subscribe(it) }
        sockets += client
        return client
    }

    private fun request(method: String, path: String, body: String? = null, headers: Map<String, String> = emptyMap()) {
        val builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
        headers.forEach { (k, v) -> builder.header(k, v) }
        val publisher = body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()
        if (body != null) builder.header("Content-Type", "application/json")
        builder.method(method, publisher)
        response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun postFlows(flows: String, type: String = "full", rev: String? = null) {
        lastFlows = flows
        request(
            "POST",
            "/flows",
            """{"flows":$flows${rev?.let { ",\"rev\":\"$it\"" } ?: ""}}""",
            mapOf("Node-RED-API-Version" to "v2", "Node-RED-Deployment-Type" to type)
        )
    }

    private fun body(): KgObject = json(checkNotNull(response).body()) as KgObject

    private fun status(): Int = checkNotNull(response).statusCode()

    @When("^the client posts these flows to \"/flows\" with deployment type $Q:$")
    fun postTheseFlows(type: String, flows: String) {
        revision = world.clock.run { world.knotengruen.getFlows() }.revision
        postFlows(flows, type)
    }

    @Then("^the response contains a new revision$")
    fun theResponseContainsANewRevision() {
        assertWithMessage(response?.body() ?: "") { assertThat(status()).isEqualTo(HTTP_OK) }
        val rev = body()["rev"].str()
        assertThat(rev).isNotEmpty()
        assertThat(rev).isNotEqualTo(revision)
        revision = rev
    }

    @Then("^the runtime reports the deployed flows$")
    fun theRuntimeReportsTheDeployedFlows() {
        val deployed = world.clock.run { world.knotengruen.getFlows() }
        assertThat(deployed.revision).isEqualTo(revision)
        assertThat(show(deployed.flows)).isEqualTo(show(json(checkNotNull(lastFlows))))
    }

    @Then("^\"/comms\" delivers a retained $Q with that revision$")
    fun commsDeliversRetained(topic: String) {
        val rev = KgString(checkNotNull(revision))
        checkNotNull(comms).await(topic) { (it as KgObject)["revision"] == rev }
        // retained: a client connecting afterwards gets it as well
        connect().await(topic) { (it as KgObject)["revision"] == rev }
    }

    @Given("^these flows are deployed through \"/flows\":$")
    fun theseFlowsAreDeployed(flows: String) {
        postFlows(flows)
        assertThat(status()).isEqualTo(HTTP_OK)
        revision = body()["rev"].str()
    }

    @When("^the client posts to \"(/inject/\\w+)\"$")
    fun theClientPostsTo(path: String) {
        request("POST", path)
        assertThat(status()).isEqualTo(HTTP_OK)
    }

    @Then("^\"/comms\" delivers a \"debug\" message with msg $Q$")
    fun commsDeliversDebug(msg: String) {
        checkNotNull(comms).await("debug") { (it as KgObject)["msg"] == KgString(msg) }
    }

    @Then("^\"/comms\" delivers a \"(status/\\w+)\" update with text $Q$")
    fun commsDeliversStatus(topic: String, text: String) {
        checkNotNull(comms).await(topic) { (it as KgObject)["text"] == KgString(text) }
    }

    @Given("^flows were deployed with revision \"r1\" and redeployed since$")
    fun flowsDeployedAndRedeployed() {
        postFlows(flowsWithDebugNamed("first"))
        val r1 = body()["rev"].str()
        postFlows(flowsWithDebugNamed("second"), rev = r1)
        assertThat(status()).isEqualTo(HTTP_OK)
        revision = body()["rev"].str()
        world.result = r1
    }

    private fun flowsWithDebugNamed(name: String) =
        """[{"id":"t1","type":"tab"},{"id":"d","type":"debug","z":"t1","name":"$name","x":1,"y":1,"wires":[]}]"""

    @When("^the client posts flows with rev \"r1\" and deployment type $Q$")
    fun postWithStaleRev(type: String) {
        postFlows(flowsWithDebugNamed("third"), type, world.result as String)
    }

    @Then("^the response status is (\\d+) with code $Q$")
    fun theResponseStatusWithCode(code: Int, errorCode: String) {
        assertWithMessage(response?.body() ?: "") {
            assertThat(status()).isEqualTo(code)
            assertThat(body()["code"].str()).isEqualTo(errorCode)
        }
    }

    @Then("^the running flows are unchanged$")
    fun theRunningFlowsAreUnchanged() {
        val deployed = world.clock.run { world.knotengruen.getFlows() }
        assertThat(deployed.revision).isEqualTo(revision)
        assertThat(KgJson.stringify(deployed.flows)).contains("\"second\"")
    }

    @When("^the client deploys a flow that contains a node of type $Q$")
    fun deployWithUnknownType(type: String) {
        postFlows("""[{"id":"t1","type":"tab"},{"id":"u","type":"$type","z":"t1","x":1,"y":1,"wires":[]}]""")
    }

    @Then("^the response status is (\\d+)$")
    fun theResponseStatusIs(code: Int) {
        assertWithMessage(response?.body() ?: "") { assertThat(status()).isEqualTo(code) }
    }

    @Given("^node $Q is running$")
    fun nodeIsRunning(id: String) {
        assertThat(world.clock.run { world.knotengruen.advanced.withRuntime { getNode(id) } }).isNotNull()
    }

    @Then("^the running flows are stopped$")
    fun theRunningFlowsAreStopped() {
        val running = world.clock.run { world.knotengruen.advanced.withRuntime { getNode("dbg") } }
        assertThat(running).isNull()
    }

    @Then("^\"/comms\" delivers a \"missing-types\" runtime notification naming $Q$")
    fun commsDeliversMissingTypes(type: String) {
        checkNotNull(comms).await("notification/runtime-state") {
            val data = it as KgObject
            data["error"] == KgString("missing-types") &&
                (data["types"] as? KgArray)?.items == listOf(KgString(type))
        }
    }

    @Then("^the flow storage contains the deployed flows$")
    fun theFlowStorageContainsTheDeployedFlows() {
        val stored = json(File(checkNotNull(world.dir), "flows.json").readText())
        assertThat(show(stored)).isEqualTo(show(json(checkNotNull(lastFlows))))
    }

    @When("^the client deploys these flows and presses the inject button $Q:$")
    fun deployAndPressInject(id: String, flows: String) {
        world.collectHostOutChannels(world.current, flowsOf(flows))
        postFlows(flows)
        assertThat(status()).isEqualTo(HTTP_OK)
        theClientPostsTo("/inject/$id")
    }

    @When("^the client deploys these flows with a password credential $Q:$")
    fun deployWithCredential(password: String, flows: String) {
        assertThat(flows).contains("\"password\":\"$password\"")
        world.result = password
        world.collectHostOutChannels(world.current, flowsOf(flows))
        postFlows(flows)
        assertThat(status()).isEqualTo(HTTP_OK)
    }

    @Then("^\"GET (/credentials/[\\w/]+)\" returns \"has_password\": true and no password value$")
    fun getCredentials(path: String) {
        request("GET", path)
        assertThat(status()).isEqualTo(HTTP_OK)
        assertThat(body()["has_password"]).isEqualTo(KgBool(true))
        assertThat(body().containsKey("password")).isFalse()
        assertThat(response!!.body()).doesNotContain(world.result as String)
    }

    @Then("^the runtime node sees the credential $Q$")
    fun theRuntimeNodeSeesTheCredential(value: String) {
        ChannelSteps.send("in", ChannelSteps.payload(KgNumber(1.0)))
        ChannelSteps.awaitMessage("out", "payload $value") { it["payload"] == KgString(value) }
    }

    @Given("^a host node type $Q that warns $Q on input$")
    fun aWarningNodeType(type: String, text: String) {
        world.addNodeType(
            NodeType(type, "acceptance/$type") { env ->
                object : KgNode(env) {
                    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                        warn(text)
                        done()
                    }
                }
            }
        )
    }

    @Then("^\"/comms\" delivers a \"debug\" message carrying the WARN record $Q of node $Q$")
    fun commsDeliversWarnRecord(text: String, id: String) {
        val data = checkNotNull(comms).await("debug") { (it as KgObject)["msg"] == KgString(text) } as KgObject
        assertThat(data["level"]).isEqualTo(KgNumber(LogLevel.WARN.level.toDouble()))
        assertThat(data["id"]).isEqualTo(KgString(id))
    }

    @Then("^with logsToDebugSidebar switched off no such message is delivered$")
    fun withLogsToDebugSidebarOff() {
        stopAdmin()
        startAdmin(config(logsToDebugSidebar = false))
        val client = connect()
        ChannelSteps.send("in", ChannelSteps.payload(KgNumber(2.0)))
        // the warning itself is logged (observable) but not forwarded
        awaitThat({ "no second warning logged" }) {
            world.current.logs.snapshot().count { it.level == LogLevel.WARN && it.nodeId == "w" } >= 2
        }
        assertThat(client.poll(QUIET.inWholeMilliseconds) { t, _ -> t == "debug" }).isNull()
    }

    @Given("^flows with the status nodes $Q and $Q are running before the admin is started$")
    fun flowsWithStatusNodes(keep: String, gone: String) {
        world.flows = flowsOf(
            """[
            {"id":"$keep","type":"debug","active":true,"tosidebar":false,"complete":"payload","tostatus":true,"statusType":"counter","wires":[]},
            {"id":"$gone","type":"debug","active":true,"tosidebar":false,"complete":"payload","tostatus":true,"statusType":"counter","wires":[]}
            ]"""
        )
        world.deploy()
        world.clock.run { world.knotengruen.start() }
    }

    @Given("^a later deploy removed the node $Q$")
    fun aLaterDeployRemoved(id: String) {
        world.deploy(RuntimeSteps.flowsWithout(checkNotNull(world.flows), id))
    }

    @Then("^the client receives the retained runtime-deploy and the status of node $Q$")
    fun theClientReceivesRetained(id: String) {
        val rev = world.clock.run { world.knotengruen.getFlows() }.revision
        checkNotNull(comms).await("notification/runtime-deploy") { (it as KgObject)["revision"] == KgString(rev) }
        checkNotNull(comms).await("status/$id") { true }
    }

    @Then("^no status of node $Q$")
    fun noStatusOfNode(id: String) {
        assertThat(checkNotNull(comms).poll(QUIET.inWholeMilliseconds) { t, _ -> t == "status/$id" }).isNull()
    }

    @Then("^\"GET (/\\S*)\" answers (\\d+)$")
    fun getAnswers(path: String, code: Int) {
        val root = base.substringAfter("127.0.0.1:").substringAfter('/', "")
        val port = base.substringAfter("127.0.0.1:").substringBefore('/')
        val url = "http://127.0.0.1:$port$path"
        response =
            http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertWithMessage("root '$root', ${response!!.body().take(200)}") { assertThat(status()).isEqualTo(code) }
    }

    @When("^the client sends (GET|POST|DELETE) (\\S+)$")
    fun theClientSends(method: String, path: String) {
        request(method, path, if (method == "POST") "{}" else null)
    }

    @Then("^the response status is (\\d+) with message starting $Q$")
    fun theResponseStatusWithMessage(code: Int, prefix: String) {
        assertWithMessage(response?.body() ?: "") {
            assertThat(status()).isEqualTo(code)
            assertThat(body()["message"].str()).startsWith(prefix)
        }
    }

    @Then("^the response is (\\d+) ([\\[{].*)$")
    fun theResponseIs(code: Int, expected: String) {
        assertWithMessage(response?.body() ?: "") {
            assertThat(status()).isEqualTo(code)
            assertThat(
                KgJson.stringify(json(checkNotNull(response).body()))
            ).isEqualTo(KgJson.stringify(json(expected)))
        }
    }

    @Then("^\"GET /settings\" reports the context stores (\\{.*\\})$")
    fun settingsReportTheContextStores(expected: String) {
        request("GET", "/settings")
        assertThat(KgJson.stringify(body()["context"])).isEqualTo(KgJson.stringify(json(expected)))
    }

    @Given("^a KnotengruenAdmin with a FileAdminSettingsStore in an empty userDir$")
    fun anAdminWithAFileStore() {
        val dir = world.tempDir()
        userDir = dir
        startAdmin(config(store = FileAdminSettingsStore(dir)))
    }

    @When("^the editor posts user settings (\\{.*\\}) to \"/settings/user\"$")
    fun postUserSettings(settings: String) {
        request("POST", "/settings/user", settings)
        assertThat(status()).isIn(listOf(HTTP_OK, HTTP_NO_CONTENT))
    }

    @When("^the admin is stopped and started again with a new FileAdminSettingsStore on the same userDir$")
    fun restartAdmin() {
        stopAdmin()
        startAdmin(config(store = FileAdminSettingsStore(checkNotNull(userDir))))
    }

    @Then("^\"GET /settings\" reports \"telemetryEnabled\": (true|false)$")
    fun settingsReportTelemetry(value: Boolean) {
        request("GET", "/settings")
        assertThat(body()["telemetryEnabled"]).isEqualTo(KgBool(value))
    }

    @Then("^\"GET /settings/user\" returns (\\{.*\\})$")
    fun userSettingsReturn(expected: String) {
        request("GET", "/settings/user")
        assertThat(show(body())).isEqualTo(show(json(expected)))
    }

    @Then("^the file \"<userDir>/([.\\w]+)\" is (\\{.*\\}) indented with 4 spaces$")
    fun fileIsIndented(name: String, expected: String) {
        assertThat(File(checkNotNull(userDir), name).readText()).isEqualTo(KgJson.stringify(json(expected), indent = 4))
    }

    // ---- flow run state (R-ADMIN-21) --------------------------------------------------------------------------

    @When("^the client (sends|sent) POST (\\S+) with (\\{.*\\})$")
    fun theClientPostsJson(tense: String, path: String, body: String) {
        request("POST", path, body)
        if (tense == "sent") assertWithMessage(response?.body() ?: "") { assertThat(status()).isEqualTo(HTTP_OK) }
    }

    @Then("^\"/comms\" delivers a \"runtime-state\" notification (\\{.*\\})$")
    fun commsDeliversRuntimeState(expected: String) {
        val wanted = KgJson.stringify(json(expected))
        checkNotNull(comms).await("notification/runtime-state") { KgJson.stringify(it) == wanted }
    }

    @Then("^\"GET /flows\" still returns the deployed flows$")
    fun getFlowsReturnsTheDeployedFlows() {
        request("GET", "/flows", headers = mapOf("Node-RED-API-Version" to "v2"))
        assertThat(show(body()["flows"])).isEqualTo(show(checkNotNull(world.flows)))
    }

    @Then("^\"GET /settings\" reports \"runtimeState\" (\\{.*\\})$")
    fun settingsReportRuntimeState(expected: String) {
        request("GET", "/settings")
        assertThat(KgJson.stringify(body()["runtimeState"])).isEqualTo(KgJson.stringify(json(expected)))
    }

    // ---- single-flow API and resources --------------------------------------------------------------

    @When("^the client sends PUT (\\S+) with (\\{.*\\})$")
    fun theClientPutsJson(path: String, body: String) {
        request("PUT", path, body)
    }

    @Then("^\"GET (/\\S+)\" answers (\\d+) with $Q (.+)$")
    fun getAnswersWithProperty(path: String, code: Int, property: String, value: String) {
        request("GET", path)
        assertWithMessage(response?.body()?.take(500) ?: "") {
            assertThat(status()).isEqualTo(code)
            assertThat(show(body().at(property))).isEqualTo(show(json(value)))
        }
    }

    @Then("^\"GET (/\\S+)\" answers (\\{.*\\})$")
    fun getAnswersJson(path: String, expected: String) {
        request("GET", path)
        assertWithMessage(response?.body() ?: "") {
            assertThat(status()).isEqualTo(HTTP_OK)
            assertThat(KgJson.stringify(body())).isEqualTo(KgJson.stringify(json(expected)))
        }
    }

    @When("^the admin and the runtime are restarted on the same storage directory$")
    fun restartAdminAndRuntime() {
        val config = checkNotNull(adminConfig)
        stopAdmin()
        world.clock.run { world.knotengruen.close() }
        val handle = world.create(World.MAIN)
        world.collectHostOutChannels(handle, checkNotNull(world.flows))
        startAdmin(config)
    }

    @Then("^the storage file \"([.\\w]+)\" is (\\{.*\\}) indented with 4 spaces$")
    fun storageFileIsIndented(name: String, expected: String) {
        assertThat(
            File(checkNotNull(world.dir), name).readText()
        ).isEqualTo(KgJson.stringify(json(expected), indent = 4))
    }

    private companion object {
        const val HTTP_OK = 200
        const val HTTP_NO_CONTENT = 204
        val QUIET = 1.seconds
    }
}

/** An editor `/comms` websocket: subscribes to topics and collects the `{topic, data}` messages it receives. */
class CommsClient(http: HttpClient, url: String) {
    private val received = CopyOnWriteArrayList<KgObject>()
    private val text = StringBuilder()
    private val socket: WebSocket = http.newWebSocketBuilder()
        .buildAsync(
            URI.create(url),
            object : WebSocket.Listener {
                override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
                    text.append(data)
                    if (last) {
                        val frame = text.toString()
                        text.setLength(0)
                        (KgJson.parse(frame) as KgArray).items.forEach { received += it as KgObject }
                    }
                    webSocket.request(1)
                    return null
                }
            }
        ).get(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)

    fun subscribe(topic: String) {
        socket.sendText("""{"subscribe":"$topic"}""", true).get(CONNECT_TIMEOUT_S, TimeUnit.SECONDS)
    }

    /** Waits for a message on [topic] whose data matches [predicate]; returns its data. */
    fun await(topic: String, predicate: (KgValue) -> Boolean): KgValue {
        var found: KgObject? = null
        world.clock.awaitCondition(World.WITHIN, { "no comms '$topic' matched; received ${show(received.toList())}" }) {
            found = received.firstOrNull { it["topic"] == KgString(topic) && predicate(it["data"]) }
            found != null
        }
        return checkNotNull(found)["data"]
    }

    /** The first message matching [predicate] within [ms] milliseconds, or null. */
    fun poll(ms: Long, predicate: (String, KgValue) -> Boolean): KgObject? {
        world.clock.advance(kotlin.time.Duration.parse("${ms}ms"))
        return received.firstOrNull { predicate(it["topic"].str(), it["data"]) }
    }

    fun close() {
        runCatching { socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(CONNECT_TIMEOUT_S, TimeUnit.SECONDS) }
        socket.abort()
    }

    private companion object {
        const val CONNECT_TIMEOUT_S = 10L
    }
}
