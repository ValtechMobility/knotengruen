@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Steps of the node specs (nodes-common, nodes-function, nodes-sequence, nodes-extra, nodes-contrib). */
class NodeSteps {
    private var lastSentAt = -1L

    private val virtual: VirtualClock
        get() = world.clock as? VirtualClock ?: error("this step needs virtual time (remove @real-time)")

    @Then("^channel $Q receives one message(?: after (\\d+) ms)?$")
    fun receivesOneMessage(channel: String, afterMs: Long?) {
        if (afterMs != null) {
            world.clock.advance((afterMs - TOLERANCE_MS).milliseconds)
            assertWithMessage("too early") { assertThat(ChannelSteps.messages(channel)).isEmpty() }
            world.clock.awaitCondition((2 * TOLERANCE_MS).milliseconds, { "no message ${afterMs}ms after start" }) {
                ChannelSteps.messages(channel).isNotEmpty()
            }
        }
        world.settle()
        assertWithMessage(show(ChannelSteps.messages(channel))) {
            assertThat(ChannelSteps.messages(channel)).hasSize(1)
        }
    }

    @Then("^channel $Q receives one message with payload (.+) and topic (.+)$")
    fun receivesOneMessageWithPayloadAndTopic(channel: String, payload: String, topic: String) {
        world.settle()
        val got = ChannelSteps.messages(channel)
        assertWithMessage(show(got)) {
            assertThat(got).hasSize(1)
            assertThat(show(got[0]["payload"])).isEqualTo(show(json(payload)))
            assertThat(show(got[0]["topic"])).isEqualTo(show(json(topic)))
        }
    }

    @Then("^channel $Q has received (\\d+) messages with increasing numeric payloads$")
    fun hasReceivedIncreasing(channel: String, count: Int) {
        val payloads = ChannelSteps.messages(channel).map { it["payload"] }
        assertWithMessage(show(payloads)) {
            assertThat(payloads).hasSize(count)
            val numbers = payloads.map { (it as KgNumber).value }
            assertThat(numbers).isInStrictOrder()
        }
    }

    @Then("^debugMessages emits a message for debug node $Q with msg (.+) and format $Q$")
    fun debugMessagesEmits(id: String, msg: String, format: String) {
        val expected = json(msg)
        awaitThat({ "no debug message of $id: ${show(world.current.debug.snapshot())}" }) {
            world.current.debug.snapshot().any { it["id"] == KgString(id) }
        }
        val debug = world.current.debug.snapshot().first { it["id"] == KgString(id) }
        // the sidebar gets objects encoded as JSON text, like Node-RED's debug node
        val shown = debug["msg"].let { if (it is KgString) json(it.value) else it }
        assertWithMessage(show(debug)) {
            assertThat(show(shown)).isEqualTo(show(expected))
            assertThat(debug["format"].str()).isEqualTo(format)
        }
    }

    @Then("^debugMessages emits nothing$")
    fun debugMessagesEmitsNothing() {
        world.settle()
        assertThat(world.current.debug.snapshot()).isEmpty()
    }

    @Then("^node $Q logs the error '(.*)'$")
    fun nodeLogsTheError(id: String, text: String) = theLogsContainAnError(text, id)

    @Then("^the logs contain an error $Q for node $Q$")
    fun theLogsContainAnError(text: String, id: String) {
        awaitThat({ "no ERROR '$text' of node $id" }) {
            world.current.logs.snapshot().any { it.level == LogLevel.ERROR && it.nodeId == id && text in it.message }
        }
    }

    @Then("^the flow context $Q of tab $Q is (.+)$")
    fun theFlowContextIs(key: String, tab: String, value: String) {
        val expected = json(value)
        awaitThat({ "flow context $key of $tab is not ${show(expected)}" }) {
            val got = world.clock.run {
                world.knotengruen.advanced.withRuntime { contextProvider.flowContext(tab, null).get(key) }
            }
            got.sameAs(expected)
        }
    }

    @Then("^channel $Q receives it after (\\d+) seconds, not before$")
    fun receivesItAfter(channel: String, seconds: Int) {
        world.clock.advance(seconds.seconds - TOLERANCE_MS.milliseconds)
        assertWithMessage("delivered too early") { assertThat(ChannelSteps.messages(channel)).isEmpty() }
        world.clock.awaitCondition((2 * TOLERANCE_MS).milliseconds, { "not delivered after $seconds s" }) {
            ChannelSteps.messages(channel).size == 1
        }
    }

    @When("^the host sends (\\d+) messages within (\\d+) ms on channel $Q$")
    fun sendsMessagesWithin(count: Int, ms: Long, channel: String) {
        repeat(count) { i ->
            ChannelSteps.send(channel, ChannelSteps.payload(KgNumber(i.toDouble())))
            world.clock.advance((ms / count).milliseconds)
        }
    }

    @Then("^channel $Q receives only the first message$")
    fun receivesOnlyTheFirst(channel: String) {
        world.settle()
        val got = ChannelSteps.messages(channel)
        assertWithMessage(show(got)) { assertThat(show(got.map { it["payload"] })).isEqualTo("[0]") }
    }

    @When("^the host sends a message every (\\d+) ms for (\\d+) s on channel $Q and then stops$")
    fun sendsEvery(intervalMs: Long, seconds: Int, channel: String) {
        val end = virtual.now + seconds * MS_PER_S
        while (virtual.now < end) {
            ChannelSteps.send(channel, ChannelSteps.payload(KgNumber(virtual.now.toDouble())))
            lastSentAt = virtual.now
            world.clock.advance(intervalMs.milliseconds)
        }
    }

    @Then("^channel $Q receives exactly one payload $Q, (\\d+) s after the last message$")
    fun receivesExactlyOnePayloadAfter(channel: String, payload: String, seconds: Int) {
        check(lastSentAt >= 0)
        val due = lastSentAt + seconds * MS_PER_S
        assertWithMessage("fired before ${due}ms: ${show(ChannelSteps.messages(channel))}") {
            assertThat(ChannelSteps.messages(channel)).isEmpty()
        }
        world.clock.advance((due - TOLERANCE_MS - virtual.now).milliseconds)
        assertWithMessage("fired too early") { assertThat(ChannelSteps.messages(channel)).isEmpty() }
        world.clock.awaitCondition((2 * TOLERANCE_MS).milliseconds, { "no '$payload' at ${due}ms" }) {
            ChannelSteps.messages(channel).isNotEmpty()
        }
        world.settle()
        assertThat(ChannelSteps.messages(channel).map { it["payload"] }).containsExactly(KgString(payload))
    }

    @Then("^channel $Q receives (\\d+) messages with payloads (.+) and parts.index (.+) and parts.count (\\d+)$")
    fun receivesParts(channel: String, count: Int, payloads: String, indexes: String, partsCount: Int) {
        world.settle()
        val got = ChannelSteps.messages(channel)
        assertWithMessage(show(got)) {
            assertThat(got).hasSize(count)
            assertThat(show(got.map { it["payload"] })).isEqualTo(show(jsonList(payloads)))
            assertThat(show(got.map { it.at("parts.index") })).isEqualTo(show(jsonList(indexes)))
            got.forEach { assertThat(show(it.at("parts.count"))).isEqualTo("$partsCount") }
        }
    }

    @Then(
        "^the runtime keeps processing messages: a complete 2-part sequence on channel $Q reaches channel $Q as (.+)$"
    )
    fun keepsProcessing(input: String, out: String, result: String) {
        val expected = json(result) as KgArray
        expected.items.forEachIndexed { i, value ->
            ChannelSteps.send(
                input,
                jsonObject("""{"parts":{"id":"y","index":$i,"count":${expected.size},"type":"array"}}""").also {
                    it["payload"] = value
                }
            )
        }
        ChannelSteps.awaitMessage(out, "payload ${show(expected)}") { it["payload"].sameAs(expected) }
    }

    @Given("^a runtime with a localfilesystem default context store$")
    fun aLocalFileSystemDefaultStore() {
        val dir = world.dir ?: world.tempDir().also { world.dir = it }
        world.configure {
            userDir = dir
            contextStorage = jsonObject("""{"default":{"module":"localfilesystem"}}""")
        }
    }

    @Given("^the flow has already fired once in this user directory$")
    fun theFlowHasFiredOnce() {
        RuntimeSteps().theRuntimeIsStarted()
        awaitThat({ "the flow did not fire" }) { ChannelSteps.messages("out").isNotEmpty() }
        world.settle()
        assertThat(ChannelSteps.messages("out")).hasSize(1)
        world.current.collector("out").messages.clear()
    }

    @When("^the host closes the runtime and starts a new runtime on the same user directory with the same flows$")
    fun closeAndStartANewRuntime() {
        world.clock.run { world.knotengruen.close() }
        world.create(World.MAIN)
        world.flowsDeployed = false
        RuntimeSteps().theRuntimeIsStarted()
    }

    @Given("^the host keeps the (filter|counter) state in node context$")
    fun keepsStateInContext(node: String) {
        // replaces the node types of the default module registered by the Background (later registration wins)
        world.addModule(
            if (node == "filter") {
                FunctionNodes(filterStateInContext = true)
            } else {
                ContribNodes(counterStateInContext = true)
            }
        )
    }

    @Then("^channel $Q receives counts (.+)$")
    fun receivesCounts(channel: String, counts: String) {
        val expected = jsonList(counts)
        world.settle()
        val got = ChannelSteps.messages(channel)
        assertWithMessage(show(got)) { assertThat(show(got.map { it["count"] })).isEqualTo(show(expected)) }
    }

    @When("^the host deploys the flows with $Q of node $Q set to $Q$")
    fun deploysWithProperty(property: String, id: String, value: String) =
        deployEdited(id) { it[property] = KgString(value) }

    @When("^the host deploys the flows with node $Q moved$")
    fun deploysWithNodeMoved(id: String) = deployEdited(id) { it["x"] = KgNumber(it["x"].toJsNumber() + MOVE) }

    /** A full deploy of the scenario's flows with node [id] edited by [edit] (the edited flows become the scenario's). */
    private fun deployEdited(id: String, edit: (KgObject) -> Unit) {
        val flows = checkNotNull(world.flows).deepClone() as KgArray
        edit(flows.items.map { it as KgObject }.single { it["id"] == KgString(id) })
        world.flows = flows
        world.deploy(flows)
    }

    @When("^then deploys the original flows again$")
    fun deploysTheOriginalFlowsAgain() {
        world.deploy()
    }

    private companion object {
        /** Virtual-time tolerance of "at" assertions (timers are exact; the steps themselves take a few ms). */
        const val TOLERANCE_MS = 10L
        const val MS_PER_S = 1000L
        const val MOVE = 40.0
    }
}
