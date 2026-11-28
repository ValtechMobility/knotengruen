@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.LogEvent
import io.github.valtechmobility.knotengruen.runtime.embed.RuntimeEvent
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Steps of the embedding-api spec: the `Knotengruen` lifecycle, storage, observability and credentials. */
class EmbeddingSteps {
    private var eventsMark = 0
    private var storedFlows: String? = null
    private val loggerRecords = CopyOnWriteArrayList<LogEvent>()
    private var slowClose: SlowClose? = null
    private var ticksAtClose = -1
    private val isolated = mutableListOf<String>()

    private fun events() = world.current.events.snapshot().drop(eventsMark)

    /**
     * What a host's own test does (R-EMBED-19): the runtime on a `StandardTestDispatcher` and
     * `KnotengruenConfig.clock` bound to the same scheduler (`scheduler.asKnotengruenClock(start)`). The World does the
     * same for every virtual-time scenario; this step makes it explicit.
     */
    @Given("^the runtime runs on a StandardTestDispatcher with a clock bound to its scheduler$")
    fun virtualTimeRuntime() {
        val virtual = world.clock as? VirtualClock ?: error("this step needs virtual time (remove @real-time)")
        world.configure {
            dispatcher = virtual.dispatcher
            clock = virtual.wallClock // read when the runtime is created, after "the local time is"
        }
    }

    @Given("^the host collects (debugMessages|events)$")
    fun theHostCollects(@Suppress("UNUSED_PARAMETER") what: String) {
        // every runtime handle observes all flows from its creation; from here on its events count
        eventsMark = world.current.events.size
    }

    @When("^the host calls setFlows and then start$")
    fun setFlowsAndStart() {
        world.deploy()
        world.clock.run { world.knotengruen.start() }
    }

    @Then("^debugMessages receives an object whose $Q is (.+)$")
    fun debugMessagesReceive(path: String, value: String) {
        val expected = json(value)
        awaitThat({ "no debug message with $path ${show(expected)}: ${show(world.current.debug.snapshot())}" }) {
            world.current.debug.snapshot().any { it.at(path).sameAs(expected) }
        }
    }

    @Given("^a host node type $Q with credential $Q that sends it as payload$")
    fun aCredentialEchoType(type: String, credential: String) {
        world.addNodeType(credentialEchoType(type, credential))
    }

    @When("^the host calls setFlows$")
    fun theHostCallsSetFlows() {
        world.result = world.deploy()
    }

    @Then("^the returned revision is $Q$")
    fun theReturnedRevisionIs(revision: String) {
        assertThat(world.result).isEqualTo(revision)
    }

    @Then("^getFlows returns that revision and the flows without the $Q object$")
    fun getFlowsReturnsThatRevision(property: String) {
        val deployed = world.clock.run { world.knotengruen.getFlows() }
        assertThat(deployed.revision).isEqualTo(world.result)
        val expected = checkNotNull(world.flows).deepClone() as KgArray
        expected.items.forEach { (it as KgObject).remove(property) }
        assertThat(KgJson.stringify(deployed.flows)).isEqualTo(KgJson.stringify(expected))
    }

    @Given("^the runtime has a FileFlowStorage in a temporary directory$")
    fun aFileFlowStorage() {
        val dir = world.dir ?: world.tempDir().also { world.dir = it }
        world.configure { storage = FileFlowStorage(dir) }
    }

    @Given("^the runtime has a FileFlowStorage in a temporary directory whose stored flows use the unknown type $Q$")
    fun aFileFlowStorageWithUnknownType(type: String) {
        aFileFlowStorage()
        File(world.dir, "flows.json").writeText(
            """[{"id":"t1","type":"tab"},{"id":"m","type":"$type","z":"t1","x":10,"y":10,"wires":[]}]"""
        )
    }

    @When("^the host calls setFlows with flows using node types $Q and $Q$")
    fun setFlowsWithUnknownTypes(type1: String, type2: String) {
        storedFlows = File(world.dir, "flows.json").readText()
        val flows = flowsOf(
            """[{"id":"n1","type":"$type1","wires":[]},{"id":"n2","type":"$type2","wires":[]}]"""
        )
        world.attempt { world.knotengruen.setFlows(flows) }
    }

    @Then("^it fails with MissingTypesException listing $Q and $Q$")
    fun itFailsWithMissingTypes(type1: String, type2: String) {
        val e = RuntimeSteps.assertFailure("MissingTypesException") as MissingTypesException
        assertThat(e.types).containsExactly(type1, type2)
    }

    @Then("^events receives MissingTypes (\\[.*\\])$")
    fun eventsReceivesMissingTypes(types: String) {
        val expected = (json(types) as KgArray).items.map { it.str() }
        assertThat(events()).contains(RuntimeEvent.MissingTypes(expected))
    }

    @Then("^the stored flows are unchanged$")
    fun theStoredFlowsAreUnchanged() {
        assertThat(File(world.dir, "flows.json").readText()).isEqualTo(storedFlows)
    }

    @When("^a new runtime with the same storage directory is started without setFlows$")
    fun aNewRuntimeWithTheSameStorage() {
        val handle = world.create(World.MAIN)
        world.collectHostOutChannels(handle, checkNotNull(world.flows))
        world.clock.run { handle.knotengruen.start() }
    }

    @Then("^sending (\\{.*\\}) on channel $Q delivers a message with payload (.+) to channel $Q$")
    fun sendingDeliversPayload(msg: String, input: String, payload: String, out: String) {
        val expected = json(payload)
        assertThat(ChannelSteps.send(input, jsonObject(msg))).isEqualTo(1)
        ChannelSteps.awaitMessage(out, "payload ${show(expected)}") { it["payload"].sameAs(expected) }
    }

    @Then("^$Q and $Q exist and the credentials file is plain JSON$")
    fun filesExist(flowsFile: String, credentialsFile: String) {
        assertThat(File(world.dir, flowsFile).isFile).isTrue()
        val credentials = json(File(world.dir, credentialsFile).readText()) as KgObject
        assertThat(credentials.containsKey("\$")).isFalse() // not encrypted
        assertThat(show(credentials["echo"])).isEqualTo("""{"token":"t0p"}""")
    }

    @When("^another process writes these flows into the storage and the host calls reload:$")
    fun anotherProcessWritesFlows(flows: String) {
        File(world.dir, "flows.json").writeText(flows)
        storedFlows = flows
        world.result = world.clock.run { world.knotengruen.reload() }
    }

    @Then("^getFlows returns the revision of these flows$")
    fun getFlowsReturnsTheRevisionOfTheseFlows() {
        val expected = sha256(KgJson.stringify(json(checkNotNull(storedFlows))))
        assertThat(world.result).isEqualTo(expected)
        assertThat(world.clock.run { world.knotengruen.getFlows() }.revision).isEqualTo(expected)
    }

    @Then("^reload on a runtime without storage fails with IllegalStateException mentioning $Q$")
    fun reloadWithoutStorage(text: String) {
        val bare = Knotengruen { dispatcher = world.clock.dispatcher }
        try {
            world.attempt { bare.reload() }
            assertThat(RuntimeSteps.assertFailure("IllegalStateException").message).contains(text)
        } finally {
            world.clock.run { bare.close() }
        }
    }

    @Then("^events receives FlowsStopped, FlowsStarted and Deployed with the new revision, in this order$")
    fun eventsInOrder() {
        val rev = world.result as String
        world.settle()
        assertThat(events())
            .containsExactly(RuntimeEvent.FlowsStopped, RuntimeEvent.FlowsStarted, RuntimeEvent.Deployed(rev))
            .inOrder()
    }

    @When("^the host calls start twice, stop twice and start again$")
    fun startStopStart() {
        world.clock.run {
            world.knotengruen.start()
            world.knotengruen.start()
            world.knotengruen.stop()
            world.knotengruen.stop()
            world.knotengruen.start()
        }
    }

    @Then("^events receives ((?:FlowsStarted|FlowsStopped)(?:, (?:FlowsStarted|FlowsStopped))*)$")
    fun eventsReceives(names: String) {
        world.settle()
        assertThat(events().map { it.toString() }).containsExactlyElementsIn(names.split(", ")).inOrder()
    }

    @When("^the host calls close twice$")
    fun closeTwice() {
        world.clock.run {
            world.knotengruen.close()
            world.knotengruen.close()
        }
    }

    @Then("^start, setFlows, getFlows, reload and advanced.withRuntime fail with IllegalStateException$")
    fun callsFailAfterClose() {
        val knotengruen = world.knotengruen
        val calls: List<Pair<String, suspend () -> Any?>> = listOf(
            "start" to { knotengruen.start() },
            "setFlows" to { knotengruen.setFlows("[]") },
            "getFlows" to { knotengruen.getFlows() },
            "reload" to { knotengruen.reload() },
            "advanced.withRuntime" to { knotengruen.advanced.withRuntime { } }
        )
        calls.forEach { (name, call) ->
            world.attempt { call() }
            assertWithMessage(name) { RuntimeSteps.assertFailure("IllegalStateException") }
        }
    }

    @Then("^uncaughtErrors receives an error for node $Q with message $Q and the sent msg$")
    fun uncaughtErrorFor(id: String, message: String) {
        awaitThat({ "no uncaught error of $id: ${world.current.uncaught.snapshot()}" }) {
            world.current.uncaught.snapshot().any { it.nodeId == id && it.message == message }
        }
        val error = world.current.uncaught.snapshot().first { it.nodeId == id && it.message == message }
        assertThat(show(checkNotNull(error.msg)["payload"])).isEqualTo("1")
        assertThat(error.msg!!["_msgid"]).isInstanceOf(KgString::class.java)
    }

    @Then("^logs\\(ERROR\\) receives a record for node $Q$")
    fun logsErrorForNode(id: String) {
        assertThat(world.current.logs.snapshot().filter { it.level == LogLevel.ERROR }.map { it.nodeId }).contains(id)
    }

    @Given("^a logger registered for level (\\w+)$")
    fun aLoggerFor(level: String) {
        world.configure { logger(LogLevel.valueOf(level)) { loggerRecords += it } }
    }

    @Given("^a logger that throws for every record$")
    fun aThrowingLogger() {
        world.configure { logger(LogLevel.TRACE) { error("logger broken") } }
    }

    @Given("^a host node type $Q that logs $Q at INFO, $Q at WARN and $Q at ERROR on input$")
    fun aChattyNodeType(type: String, info: String, warn: String, error: String) {
        world.addNodeType(
            NodeType(type, "acceptance/$type") { env ->
                object : KgNode(env) {
                    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                        log(info)
                        warn(warn)
                        error(error, msg)
                        done()
                    }
                }
            }
        )
    }

    @When("^a node logs at INFO, WARN and ERROR$")
    fun aNodeLogs() {
        ChannelSteps.send("in", ChannelSteps.payload(KgString("log")))
    }

    @Then("^the logger receives the WARN and ERROR records only$")
    fun theLoggerReceivesWarnAndError() {
        awaitThat({ "logger got ${loggerRecords.map { "${it.level} ${it.message}" }}" }) {
            loggerRecords.count { it.nodeId == "n" } >= 2
        }
        world.settle()
        assertThat(loggerRecords.filter { it.nodeId == "n" }.map { "${it.level} ${it.message}" })
            .containsExactly("WARN w", "ERROR e").inOrder()
        assertThat(loggerRecords.map { it.level }.filter { it.level > LogLevel.WARN.level }).isEmpty()
    }

    @Then("^logs\\(INFO\\) receives all three$")
    fun logsInfoReceivesAllThree() {
        val records = world.current.logs.snapshot().filter { it.nodeId == "n" && it.level.level <= LogLevel.INFO.level }
        assertThat(records.map { "${it.level} ${it.message}" }).containsExactly("INFO i", "WARN w", "ERROR e").inOrder()
    }

    @Given("^two Knotengruen runtimes $Q and $Q with identical flows, node ids, link names and channel names$")
    fun twoRuntimes(a: String, b: String) {
        isolated += listOf(a, b)
        world.addNodeType(
            NodeType("isolation probe", "acceptance/probe") { env ->
                object : KgNode(env) {
                    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                        val value = msg["payload"]
                        context.global.set("k", value)
                        status(NodeStatus(text = value.toJsString()))
                        warn("probe " + value.toJsString())
                        send(msg)
                        done()
                    }
                }
            }
        )
        world.flows = flowsOf(
            """[
            {"id":"hin","type":"host in","channel":"in","wires":[["p"]]},
            {"id":"p","type":"isolation probe","wires":[["lo"]]},
            {"id":"lo","type":"link out","name":"to-out","mode":"link","links":["li"],"wires":[]},
            {"id":"li","type":"link in","name":"to-out","links":["lo"],"wires":[["out","dbg"]]},
            {"id":"out","type":"host out","channel":"out","wires":[]},
            {"id":"dbg","type":"debug","active":true,"tosidebar":true,"complete":"payload","wires":[]}
            ]"""
        )
    }

    @Given("^each has its own HostNodes, FileFlowStorage directory and userDir with localfilesystem context$")
    fun eachHasItsOwnDirectories() {
        isolated.forEach { name ->
            val dir = world.tempDir("knotengruen-$name-")
            val handle = world.create(name, hostNodes = HostNodes(), dir = dir) {
                userDir = dir
                contextStorage = jsonObject("""{"default":{"module":"localfilesystem"}}""")
                storage = FileFlowStorage(dir)
            }
            world.collectHostOutChannels(handle, checkNotNull(world.flows))
            world.clock.run {
                handle.knotengruen.setFlows(checkNotNull(world.flows).deepClone() as KgArray)
                handle.knotengruen.start()
            }
        }
    }

    @When("^the host sends different payloads on channel $Q of each runtime$")
    fun sendDifferentPayloads(channel: String) {
        isolated.forEach { name ->
            ChannelSteps.send(channel, ChannelSteps.payload(KgString("payload-$name")), world.handle(name))
        }
    }

    @Then("^each runtime's channel $Q receives only its own payload$")
    fun eachReceivesOnlyItsOwn(channel: String) {
        isolated.forEach { name ->
            ChannelSteps.awaitMessage(channel, "own payload", world.handle(name)) { true }
        }
        world.settle()
        isolated.forEach { name ->
            val payloads = ChannelSteps.messages(channel, world.handle(name)).map { it["payload"].str() }
            assertThat(payloads).containsExactly("payload-$name")
        }
    }

    @Then("^each runtime's statuses, debugMessages and logs carry only its own events$")
    fun eachObservesOnlyItsOwn() {
        isolated.forEach { name ->
            val handle = world.handle(name)
            val own = "payload-$name"
            assertThat(handle.statuses.snapshot().filter { it.nodeId == "p" }.map { it.status.text })
                .containsExactly(own)
            assertThat(handle.debug.snapshot().map { it["msg"].toJsString() }).containsExactly(own)
            assertThat(handle.logs.snapshot().filter { it.message.startsWith("probe") }.map { it.message })
                .containsExactly("probe $own")
        }
    }

    @Then("^context and storage files are written only to each runtime's own directories$")
    fun filesOnlyInOwnDirectories() {
        isolated.forEach { name -> world.clock.run { world.handle(name).knotengruen.close() } }
        isolated.forEach { name ->
            val dir = checkNotNull(world.handle(name).dir)
            val others = isolated - name
            val global = File(dir, "context/global/global.json").readText()
            assertThat(global).contains("payload-$name")
            others.forEach { assertThat(global).doesNotContain("payload-$it") }
            assertThat(File(dir, "flows.json").isFile).isTrue()
        }
    }

    @When("^the host calls advanced.setFlowsAllowingMissingTypes with flows using an unknown type:$")
    fun setFlowsAllowingMissingTypes(flows: String) {
        val parsed = flowsOf(flows)
        storedFlows = flows
        world.collectHostOutChannels(world.current, parsed)
        world.clock.run { world.knotengruen.advanced.setFlowsAllowingMissingTypes(parsed) }
    }

    @Then("^the flows are stored, a Deployed and a MissingTypes event are emitted$")
    fun theFlowsAreStored() {
        val stored = json(File(world.dir, "flows.json").readText())
        assertThat(show(stored)).isEqualTo(show(json(checkNotNull(storedFlows))))
        world.settle()
        assertThat(events().filterIsInstance<RuntimeEvent.Deployed>()).hasSize(1)
        assertThat(events()).contains(RuntimeEvent.MissingTypes(listOf("not-installed")))
    }

    @Then("^no node of those flows runs$")
    fun noNodeRuns() {
        world.settle()
        assertThat(ChannelSteps.messages("out")).isEmpty()
        assertThat(world.current.statuses.snapshot()).isEmpty()
    }

    @Then("^a later reload of the stored flows fails with MissingTypesException$")
    fun aLaterReloadFails() {
        world.attempt { world.knotengruen.reload() }
        RuntimeSteps.assertFailure("MissingTypesException")
    }

    @Given("^a host node type $Q that ticks every second and whose onClose never finishes$")
    fun aNeverClosingNodeType(type: String) {
        val slow = SlowClose(null)
        slowClose = slow
        world.addNodeType(slow.nodeType(type))
    }

    @When("^the host starts close and cancels it while the node is closing$")
    fun startCloseAndCancel() {
        val slow = checkNotNull(slowClose)
        world.settle(3.seconds)
        assertThat(slow.ticks.get()).isAtLeast(2)
        val knotengruen = world.knotengruen
        // the host's own scope, not a child of the step: cancelling it is what a host close timeout does
        val hostScope = CoroutineScope(SupervisorJob() + world.clock.dispatcher)
        val closing = hostScope.launch { knotengruen.close() }
        world.clock.run { slow.closing.await() }
        closing.cancel()
        hostScope.cancel()
    }

    @Then("^state becomes CLOSED within the node close timeout$")
    fun stateBecomesClosed() {
        world.clock.awaitCondition(2000.milliseconds + CLOSE_SLACK, { "state is ${world.knotengruen.state.value}" }) {
            world.knotengruen.state.value == Knotengruen.State.CLOSED
        }
        ticksAtClose = checkNotNull(slowClose).ticks.get()
    }

    @Then("^the node's timer does not fire any more$")
    fun theTimerDoesNotFire() {
        world.settle(5.seconds)
        assertThat(checkNotNull(slowClose).ticks.get()).isEqualTo(ticksAtClose)
    }

    @Given("^stopping the flows throws an exception $Q$")
    fun stoppingThrows(message: String) {
        world.clock.run { world.knotengruen.advanced.withRuntime { events.on("flows:stopped") { error(message) } } }
    }

    @When("^the host calls close$")
    fun theHostCallsClose() = world.attempt { world.knotengruen.close() }

    @Then("^state is CLOSED and start fails with IllegalStateException$")
    fun closedAndStartFails() {
        assertThat(world.knotengruen.state.value).isEqualTo(Knotengruen.State.CLOSED)
        world.attempt { world.knotengruen.start() }
        RuntimeSteps.assertFailure("IllegalStateException")
    }

    @When("^the host calls start$")
    fun theHostCallsStart() = world.attempt { world.knotengruen.start() }

    @Then("^state is not STARTED$")
    fun stateIsNotStarted() {
        assertThat(world.knotengruen.state.value).isNotEqualTo(Knotengruen.State.STARTED)
    }

    @When("^the host calls setFlows with valid flows:$")
    fun setFlowsWithValidFlows(flows: String) {
        world.flows = flowsOf(flows)
        world.deploy()
    }

    @Then("^uncaughtErrors receives the error $Q$")
    fun uncaughtErrorsReceives(message: String) {
        awaitThat({
            "no uncaught error '$message'"
        }) { world.current.uncaught.snapshot().any { it.message == message } }
    }

    @Then("^logs\\(WARN\\) receives one record saying the logger failed$")
    fun loggerFailedRecord() {
        world.settle()
        val failed = world.current.logs.snapshot()
            .filter { it.level == LogLevel.WARN && it.message.startsWith("KnotengruenConfig.logger #1 failed") }
        assertThat(failed).hasSize(1)
    }

    @Then("^stop and close succeed$")
    fun stopAndCloseSucceed() {
        world.clock.run {
            world.knotengruen.stop()
            world.knotengruen.close()
        }
        assertThat(world.knotengruen.state.value).isEqualTo(Knotengruen.State.CLOSED)
    }

    @Given("^the host deployed them with credentials (\\{.*\\}) and started the runtime$")
    fun deployedWithCredentials(credentials: String) {
        world.deploy(credentials = jsonObject(credentials))
        world.clock.run { world.knotengruen.start() }
    }

    @When("^the host calls setFlows with the same flows and credentials (\\{.*\\})$")
    fun setFlowsWithCredentials(credentials: String) {
        world.deploy(credentials = jsonObject(credentials))
    }

    @Then("^node $Q has credentials (\\{.*\\}) and node $Q keeps (\\{.*\\})$")
    fun nodesHaveCredentials(a: String, credA: String, b: String, credB: String) {
        listOf(a to credA, b to credB).forEach { (id, creds) ->
            val token = jsonObject(creds)["token"]
            ChannelSteps.send("in-$id", ChannelSteps.payload(KgNumber(0.0)))
            ChannelSteps.awaitMessage(id, "payload ${show(token)}") { it["payload"].sameAs(token) }
        }
    }

    @When("^the host calls setFlows with flows without node $Q$")
    fun setFlowsWithoutNode(id: String) {
        world.deploy(RuntimeSteps.flowsWithout(checkNotNull(world.flows), id))
    }

    @Then("^the credentials of $Q are removed$")
    fun theCredentialsAreRemoved(id: String) {
        assertThat(world.clock.run { world.knotengruen.advanced.withRuntime { credentials.get(id) } }).isNull()
        assertThat(world.clock.run { world.knotengruen.advanced.withRuntime { credentials.get("a") } }).isNotNull()
    }

    private companion object {
        val CLOSE_SLACK = 500.milliseconds

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    // ---- flow run state (R-EMBED-16) ---------------------------------------------------------------------------

    @When("^the host calls (stopFlows|startFlows)$")
    fun theHostCallsFlowState(call: String) {
        world.clock.run { if (call == "stopFlows") world.knotengruen.stopFlows() else world.knotengruen.startFlows() }
    }

    @Then("^flowState is (STARTED|STOPPED) and state is (CREATED|STARTED|STOPPED|CLOSED)$")
    fun flowStateIs(flowState: String, state: String) {
        assertThat(world.knotengruen.flowState.value).isEqualTo(Knotengruen.FlowState.valueOf(flowState))
        assertThat(world.knotengruen.state.value).isEqualTo(Knotengruen.State.valueOf(state))
    }
}
