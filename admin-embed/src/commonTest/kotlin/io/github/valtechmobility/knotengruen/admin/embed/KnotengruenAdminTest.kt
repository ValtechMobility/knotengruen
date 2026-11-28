@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KnotengruenBuild
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.editor.ContribNodeSet
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.editor.MapTiles
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.milliseconds

class KnotengruenAdminTest {
    private val allNodes: io.github.valtechmobility.knotengruen.runtime.embed.KnotengruenConfig.() -> Unit = {
        nodes(CommonNodes, FunctionNodes, HostNodes())
        nodeTypes(SecretNode.type)
    }

    private fun rev(body: String) = str((json(body) as KgObject)["rev"])

    @Test
    fun deployViaHttpRunsTheFlowsAndTheInjectButtonReachesTheDebugSidebar() = adminTest(allNodes) {
        val comms = comms("notification/#", "status/#")
        val response = postFlows(INJECT_CHANGE_DEBUG)
        response.status shouldBe HttpStatusCode.OK
        val rev = rev(response.bodyAsText())
        rev shouldBe knotengruen.getFlows().revision
        comms.await { t, d -> t == "notification/runtime-deploy" && (d as KgObject)["revision"] == KgString(rev) }
        comms.await { t, d -> t == "notification/runtime-state" && (d as KgObject)["state"] == KgString("start") }

        client.post("$base/inject/inj").status shouldBe HttpStatusCode.OK
        val debug = comms.await { t, _ -> t == "debug" }["data"] as KgObject
        debug["id"] shouldBe KgString("dbg")
        debug["msg"] shouldBe KgString("world")
        debug["format"] shouldBe KgString("string[5]")
        val status = comms.await { t, d -> t == "status/dbg" && (d as KgObject)["text"] == KgString("world") }
        (status["data"] as KgObject)["fill"] shouldBe KgString("grey")
        client.post("$base/inject/nope").status shouldBe HttpStatusCode.NotFound

        // debug toggle (node admin route) runs on the runtime too
        client.post("$base/debug/dbg/disable").status shouldBe HttpStatusCode.Created
        client.post("$base/inject/inj").status shouldBe HttpStatusCode.OK
        comms.poll(300.milliseconds) { t, _ -> t == "debug" } shouldBe null

        // modified-nodes deploy with the editor's rev check
        val changed = INJECT_CHANGE_DEBUG.replace("\"world\"", "\"again\"")
        postFlows(changed, type = "nodes", rev = "stale").status shouldBe HttpStatusCode.Conflict
        val rev2 = rev(postFlows(changed, type = "nodes", rev = rev).bodyAsText())
        comms.await { t, d -> t == "notification/runtime-deploy" && (d as KgObject)["revision"] == KgString(rev2) }
        // unchanged nodes keep running (the debug node stays disabled until enabled again)
        client.post("$base/debug/dbg/enable").status shouldBe HttpStatusCode.OK
        client.post("$base/inject/inj").status shouldBe HttpStatusCode.OK
        (comms.await { t, _ -> t == "debug" }["data"] as KgObject)["msg"] shouldBe KgString("again")

        val flows = json(client.get("$base/flows") { header("Node-RED-API-Version", "v2") }.bodyAsText()) as KgObject
        flows["rev"] shouldBe KgString(rev2)
        (flows["flows"] as KgArray).size shouldBe 4
    }

    @Test
    fun retainedNotificationsAreReplayedWhenTheAdminStartsAfterTheFlows() = runTest {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val knotengruen = Knotengruen(allNodes)
            val rev = knotengruen.setFlows(INJECT_CHANGE_DEBUG)
            knotengruen.start()
            val admin = KnotengruenAdmin(knotengruen, testAdminConfig)
            val port = admin.start(0, "127.0.0.1")
            admin.start(0, "127.0.0.1") shouldBe port
            val client = io.ktor.client.HttpClient(io.ktor.client.engine.cio.CIO) {
                install(io.ktor.client.plugins.websocket.WebSockets)
            }
            val scope = AdminScope(knotengruen, admin, "http://127.0.0.1:$port", client, this)
            try {
                val comms = scope.comms("notification/#", "status/#")
                comms.await { t, d ->
                    t == "notification/runtime-deploy" && (d as KgObject)["revision"] == KgString(rev)
                }
                comms.await { t, d ->
                    t == "notification/runtime-state" && (d as KgObject)["state"] == KgString("start")
                }
            } finally {
                scope.closers.forEach { it() }
                client.close()
                admin.stop()
                admin.stop()
                knotengruen.close()
            }
            // stopping after close is fine, starting is not
            admin.stop()
            assertFailsWith<IllegalStateException> { admin.start(0, "127.0.0.1") }
        }
    }

    @Test
    fun retainedStatusesOfRemovedNodesAreNotReplayed() = adminTest(allNodes) {
        val counter = INJECT_CHANGE_DEBUG.replace("\"statusType\":\"auto\"", "\"statusType\":\"counter\"")
        val rev = rev(postFlows(counter).bodyAsText())
        comms("status/#").await { t, _ -> t == "status/dbg" }
        val withoutDebug = (json(counter) as KgArray).items.filter { (it as KgObject)["id"] != KgString("dbg") }
        postFlows(KgJson.stringify(KgArray(withoutDebug.toMutableList())), rev = rev).status shouldBe HttpStatusCode.OK
        val late = comms("status/#", "notification/#")
        late.await { t, _ -> t == "notification/runtime-deploy" }
        late.poll(300.milliseconds) { t, _ -> t == "status/dbg" } shouldBe null
    }

    @Test
    fun editorDeploysWithMissingTypesAreStoredAndWait() = adminTest(allNodes) {
        val comms = comms("notification/#")
        val flows = """[{"id":"t1","type":"tab"},{"id":"m","type":"mqtt in","z":"t1","wires":[]}]"""
        val response = postFlows(flows)
        response.status shouldBe HttpStatusCode.OK
        val state = comms.await { t, d ->
            t == "notification/runtime-state" &&
                (d as KgObject)["error"] == KgString("missing-types")
        }
        ((state["data"] as KgObject)["types"] as KgArray).items shouldContainExactly listOf(KgString("mqtt in"))
        knotengruen.getFlows().revision shouldBe rev(response.bodyAsText())
        knotengruen.getFlows().flows.size shouldBe 2
    }

    @Test
    fun credentialsAreStoredInTheRuntimeAndMaskedForTheEditor() = adminTest(allNodes) {
        val flows = """[{"id":"t1","type":"tab"},
            {"id":"s","type":"secret","z":"t1","wires":[],"credentials":{"user":"me","password":"pw"}}]"""
        val rev = rev(postFlows(flows).bodyAsText())
        client.get("$base/flows").bodyAsText() shouldContain "\"id\":\"s\""
        (client.get("$base/flows").bodyAsText().contains("credentials")) shouldBe false
        client.get("$base/credentials/secret/s").bodyAsText() shouldBe """{"user":"me","has_password":true}"""
        client.get("$base/credentials/secret/none").bodyAsText() shouldBe "{}"
        // the editor sends __PWRD__ for unchanged passwords
        postFlows(flows.replace("\"pw\"", "\"__PWRD__\"").replace("\"me\"", "\"you\""), rev = rev).status shouldBe
            HttpStatusCode.OK
        val stored = knotengruen.advanced.withRuntime { credentials.get("s") }!!
        KgJson.stringify(stored) shouldBe """{"user":"you","password":"pw"}"""
    }

    @Test
    fun declaredEditorFilesShadowedByAdminRoutesAreLoggedOnceAtStartup(): kotlinx.coroutines.test.TestResult {
        val warnings = mutableListOf<String>()
        val file = io.github.valtechmobility.knotengruen.admin.api.EditorAsset("application/javascript") {
            "x".encodeToByteArray()
        }
        val set = io.github.valtechmobility.knotengruen.admin.api.EditorNodeSet(
            "acme-mod",
            "s",
            "1.0.0",
            listOf("acme-type"),
            "",
            files = mapOf("/flows" to file, "acme/own.js" to file)
        )
        return adminTest(
            // the logger runs on the runtime dispatcher; start() returns after the warnings were logged there
            { logger(LogLevel.WARN) { warnings += it.message } },
            testAdminConfig.copy(extraNodeSets = listOf(set, set))
        ) {
            client.get("$base/acme/own.js").bodyAsText() shouldBe "x"
            warnings.filter { it.startsWith("editor file") } shouldContainExactly listOf(
                "editor file /flows of node set acme-mod/s is never served: the editor or the Admin API serves " +
                    "GET /flows"
            )
        }
    }

    @Test
    fun warningsAndErrorsAreForwardedToTheDebugSidebar() = adminTest(allNodes) {
        val comms = comms()
        postFlows("""[{"id":"t1","type":"tab"},{"id":"s","type":"secret","name":"sec","z":"t1","wires":[]}]""")
        knotengruen.advanced.withRuntime { getNode("s")!!.receive(KgObject().also { it["payload"] = KgString("x") }) }
        val data = comms.await { t, _ -> t == "debug" }["data"] as KgObject
        data["level"] shouldBe KgNumber(LogLevel.WARN.level.toDouble())
        data["id"] shouldBe KgString("s")
        data["type"] shouldBe KgString("secret")
        data["name"] shouldBe KgString("sec")
        data["z"] shouldBe KgString("t1")
        data["msg"] shouldBe KgString("careful: x")
        // INFO records are not forwarded
        knotengruen.advanced.withRuntime { log.log(LogLevel.INFO, "info") }
        comms.poll(200.milliseconds) { t, _ -> t == "debug" } shouldBe null
    }

    @Test
    fun logsAreNotForwardedWithoutTheDebugNode() = adminTest({ nodeTypes(SecretNode.type) }) {
        val comms = comms()
        postFlows("""[{"id":"t1","type":"tab"},{"id":"s","type":"secret","z":"t1","wires":[]}]""")
        knotengruen.advanced.withRuntime { getNode("s")!!.receive(KgObject()) }
        comms.poll(300.milliseconds) { t, _ -> t == "debug" } shouldBe null
        val sets = (json(client.get("$base/nodes") { header("Accept", "application/json") }.bodyAsText()) as KgArray)
            .items.map { str((it as KgObject)["id"]) }
        sets shouldBe emptyList()
    }

    @Test
    fun logForwardingCanBeSwitchedOff() = adminTest(allNodes, testAdminConfig.copy(logsToDebugSidebar = false)) {
        val comms = comms()
        postFlows("""[{"id":"t1","type":"tab"},{"id":"s","type":"secret","z":"t1","wires":[]}]""")
        knotengruen.advanced.withRuntime { getNode("s")!!.receive(KgObject()) }
        comms.poll(300.milliseconds) { t, _ -> t == "debug" } shouldBe null
    }

    @Test
    fun thePaletteOffersTheRegisteredNodeSetsAndTheHostBridge() = adminTest(allNodes) {
        val sets = (json(client.get("$base/nodes") { header("Accept", "application/json") }.bodyAsText()) as KgArray)
            .items.map { str((it as KgObject)["id"]) }
        sets shouldContain "node-red/inject"
        sets shouldContain "node-red/change"
        sets shouldContain "knotengruen-host/host"
        val host = (
            json(
                client.get("$base/nodes/knotengruen-host/host") { header("Accept", "application/json") }
                    .bodyAsText()
            ) as KgObject
            )
        str(host["version"]) shouldBe KnotengruenBuild.VERSION
        sets shouldNotContain "node-red/httprequest"
        sets shouldNotContain "node-red/split"
        client.get("$base/nodes").bodyAsText() shouldContain "data-template-name=\"host in\""
        client.get("$base/nodes/messages?lng=en-US").bodyAsText() shouldContain "\"knotengruen-host/host\":{\"host\""
    }

    @Test
    fun thePaletteOffersTheExtraNodeSetsWhenExtraNodesAreRegistered() = adminTest({
        nodes(CommonNodes, ExtraNodes())
    }) {
        val sets = (json(client.get("$base/nodes") { header("Accept", "application/json") }.bodyAsText()) as KgArray)
            .items.map { it as KgObject }
        val start = sets.single { str(it["id"]) == "knotengruen-extra/start" }
        str(start["module"]) shouldBe "knotengruen-extra"
        // Own node sets report the project version (gradle.properties `knotengruen.version`)
        str(start["version"]) shouldBe KnotengruenBuild.VERSION
        (start["types"] as KgArray).items.map { str(it) } shouldContainExactly listOf("start")
        client.get("$base/nodes").bodyAsText() shouldContain "data-template-name=\"start\""
        val dts = sets.single { str(it["id"]) == "knotengruen-extra/datetime_switch" }
        (dts["types"] as KgArray).items.map { str(it) } shouldContainExactly listOf("datetime_switch")
        client.get("$base/nodes").bodyAsText() shouldContain "data-template-name=\"datetime_switch\""
        val catalog = client.get("$base/locales/knotengruen-extra/datetime_switch?lng=en-US").bodyAsText()
        catalog shouldContain "\"paletteLabel\":\"Datetime Switch\""
        val lsw = sets.single { str(it["id"]) == "knotengruen-extra/location_switch" }
        (lsw["types"] as KgArray).items.map { str(it) } shouldContainExactly listOf("location_switch")
        client.get("$base/locales/knotengruen-extra/location_switch?lng=en-US").bodyAsText() shouldContain
            "\"paletteLabel\":\"Location Switch\""
        // Leaflet and leaflet-geoman are served as editor files of the set (R-EXTRA-17, R-ADMIN-19)
        val leaflet = client.get("$base/resources/knotengruen-extra/leaflet/leaflet.js")
        leaflet.status shouldBe HttpStatusCode.OK
        leaflet.headers["Content-Type"]!! shouldContain "application/javascript"
        leaflet.bodyAsText() shouldContain "Leaflet 1.9.4"
        val geoman = client.get("$base/resources/knotengruen-extra/leaflet-geoman/leaflet-geoman.min.js")
        geoman.status shouldBe HttpStatusCode.OK
        client.get("$base/resources/knotengruen-extra/leaflet/images/layers.png").headers["Content-Type"] shouldBe
            "image/png"
        // default tile server (R-EXTRA-18)
        client.get("$base/resources/knotengruen-extra/location_switch/map-tiles.json").bodyAsText() shouldContain
            "\"url\":\"https://tile.openstreetmap.org/{z}/{x}/{y}.png\""
    }

    @Test
    fun theLocationSwitchEditorMapUsesTheConfiguredTileServer() = adminTest(
        { nodes(CommonNodes, ExtraNodes()) },
        testAdminConfig.copy(
            locationSwitchMapTiles = MapTiles("https://tiles.example.com/{z}/{x}/{y}.png", "&copy; Example", 16)
        )
    ) {
        val tiles = client.get("$base/resources/knotengruen-extra/location_switch/map-tiles.json")
        tiles.status shouldBe HttpStatusCode.OK
        tiles.headers["Content-Type"]!! shouldContain "application/json"
        val body = json(tiles.bodyAsText()) as KgObject
        str(body["url"]) shouldBe "https://tiles.example.com/{z}/{x}/{y}.png"
        str(body["attribution"]) shouldBe "&copy; Example"
    }

    @Test
    fun theExtraNodeSetsAreNotOfferedWithoutExtraNodes() = adminTest(allNodes) {
        val sets = (json(client.get("$base/nodes") { header("Accept", "application/json") }.bodyAsText()) as KgArray)
            .items.map { str((it as KgObject)["id"]) }
        sets shouldNotContain "knotengruen-extra/start"
        sets shouldNotContain "knotengruen-extra/datetime_switch"
    }

    @Test
    fun thePaletteOffersTheContribPackageSetsWithTheirIconsWhenContribNodesAreRegistered() = adminTest({
        nodes(CommonNodes, ContribNodes())
    }) {
        val sets = (json(client.get("$base/nodes") { header("Accept", "application/json") }.bodyAsText()) as KgArray)
            .items.map { it as KgObject }
        for ((module, version, type) in listOf(
            Triple("node-red-contrib-throttle", "0.1.7", "throttle"),
            Triple("node-red-contrib-counter", "0.1.6", "counter")
        )) {
            val set = sets.single { str(it["id"]) == "$module/$type" }
            str(set["module"]) shouldBe module
            str(set["version"]) shouldBe version
            (set["types"] as KgArray).items.map { str(it) } shouldContainExactly listOf(type)
            client.get("$base/nodes").bodyAsText() shouldContain "data-template-name=\"$type\""
            val icon = client.get("$base/icons/$module/$type.png")
            icon.status shouldBe HttpStatusCode.OK
            icon.headers["Content-Type"] shouldBe "image/png"
            icon.readBytes().toList() shouldBe ContribNodeSet.ALL.single { it.module == module }
                .icons.getValue("$type.png").bytes().toList()
            client.get("$base/icons").bodyAsText() shouldContain "\"$module\":[\"$type.png\"]"
        }
    }

    @Test
    fun theContribPackageSetsAreNotOfferedWithoutContribNodes() = adminTest(allNodes) {
        val sets = (json(client.get("$base/nodes") { header("Accept", "application/json") }.bodyAsText()) as KgArray)
            .items.map { str((it as KgObject)["id"]) }
        sets shouldNotContain "node-red-contrib-throttle/throttle"
        sets shouldNotContain "node-red-contrib-counter/counter"
    }

    @Test
    fun hostBridgeNodesDeployedFromTheEditorReachTheHost() = adminTest(allNodes) {
        val received = scope.async { knotengruen.host.channel("out").messages.first() }
        kotlinx.coroutines.delay(100)
        postFlows(
            """[{"id":"t1","type":"tab"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hi",
            "payloadType":"str","wires":[["ho"]]},{"id":"ho","type":"host out","z":"t1","channel":"out","wires":[]}]"""
        )
        client.post("$base/inject/inj").status shouldBe HttpStatusCode.OK
        received.await()["payload"] shouldBe KgString("hi")
    }

    @Test
    fun settingsAndUserSettingsComeFromTheRuntimeAndTheStore() = adminTest({
        nodes(CommonNodes)
        contextStorage =
            KgJson.parse(
                """{"default":"file","memoryOnly":{"module":"memory"},"file":{"module":"memory"}}"""
            ) as KgObject
    }) {
        val settings = json(client.get("$base/settings").bodyAsText()) as KgObject
        KgJson.stringify(settings["context"]) shouldBe """{"default":"file","stores":["memoryOnly","file"]}"""
        settings.containsKey("telemetryEnabled") shouldBe false
        client.post("$base/settings/user") {
            contentType(ContentType.Application.Json)
            setBody("""{"telemetryEnabled":false,"editor":{"view":{"grid":true}}}""")
        }.status shouldBe HttpStatusCode.NoContent
        client.get("$base/settings/user").bodyAsText() shouldBe """{"editor":{"view":{"grid":true}}}"""
        (json(client.get("$base/settings").bodyAsText()) as KgObject)["telemetryEnabled"] shouldBe
            io.github.valtechmobility.knotengruen.core.model.KgBool(false)
        admin.adminConfig.nodeSets shouldContain "node-red/debug"
    }

    @Test
    fun reloadRestartsTheFlowsFromTheStorage(): kotlinx.coroutines.test.TestResult {
        val storage = object : FlowStorage {
            var flows = json(INJECT_CHANGE_DEBUG) as KgArray
            override suspend fun getFlows() = flows
            override suspend fun saveFlows(flows: KgArray) {
                this.flows = flows
            }
            override suspend fun getCredentials() = KgObject()
            override suspend fun saveCredentials(credentials: KgObject) {}
        }
        return adminTest({
            allNodes()
            this.storage = storage
        }) {
            val comms = comms()
            client.post("$base/flows") { header("Node-RED-Deployment-Type", "reload") }.status shouldBe
                HttpStatusCode.NoContent
            comms.await { t, d -> t == "notification/runtime-state" && (d as KgObject)["state"] == KgString("start") }
        }
    }

    @Test
    fun reloadWithoutStorageRedeploysTheFlows() = adminTest(allNodes) {
        run {
            postFlows(INJECT_CHANGE_DEBUG)
            val comms = comms()
            val response = client.post("$base/flows") {
                header("Node-RED-Deployment-Type", "reload")
                header("Node-RED-API-Version", "v2")
            }
            rev(response.bodyAsText()) shouldBe knotengruen.getFlows().revision
            comms.await { t, d -> t == "notification/runtime-state" && (d as KgObject)["state"] == KgString("start") }
        }
    }

    @Test
    fun theAdminRootPrefixesAllRoutes() = adminTest(allNodes, testAdminConfig.copy(adminRoot = "/admin/")) {
        client.get("$base/").bodyAsText() shouldContain "<title>Node-RED</title>"
        client.get("$base/settings").status shouldBe HttpStatusCode.OK
    }

    @Test
    fun sizeLimitsAndAllowedHostsReachTheAdminServer() = adminTest(
        allNodes,
        adminConfig = testAdminConfig.copy(apiMaxLength = 100, commsQueueLimit = 7, allowedHosts = listOf("car.local"))
    ) {
        admin.adminConfig.commsQueueLimit shouldBe 7
        client.post("$base/flows") {
            contentType(ContentType.Application.Json)
            setBody("""{"flows":[{"id":"t1","type":"tab","label":"${"x".repeat(200)}"}]}""")
        }.status shouldBe HttpStatusCode.PayloadTooLarge
        client.get("$base/settings") { header("Host", "car.local:1880") }.status shouldBe HttpStatusCode.OK
        client.get("$base/settings") { header("Host", "evil.example") }.status shouldBe HttpStatusCode.Forbidden
    }
}

class UnitsTest {
    @Test
    fun relayEventsDeliversToMatchingListenersUntilCancelled() {
        val relay = RelayEvents()
        val got = mutableListOf<String>()
        val a = relay.on("a") { got += "a:" + (it as KgString).value }
        relay.on("b") { got += "b" }
        relay.emit("a", KgString("1"))
        a.cancel()
        a.cancel()
        relay.emit("a", KgString("2"))
        relay.emit("b", KgString("3"))
        got shouldBe listOf("a:1", "b")
    }

    @Test
    fun inMemorySettingsStoreKeepsCopies() = runTest {
        val initial = KgObject().also { it["a"] = KgNumber(1.0) }
        val store = InMemoryAdminSettingsStore(initial, telemetryEnabled = true)
        initial["a"] = KgNumber(2.0)
        KgJson.stringify(store.getUserSettings()) shouldBe """{"a":1}"""
        store.getUserSettings()["a"] = KgNumber(3.0)
        KgJson.stringify(store.getUserSettings()) shouldBe """{"a":1}"""
        store.getTelemetryEnabled() shouldBe true
        store.setTelemetryEnabled(false)
        store.getTelemetryEnabled() shouldBe false
    }
}
