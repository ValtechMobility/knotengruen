package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.nodes.host.host
import java.util.UUID

/** Host channel steps: sending into `host in` nodes and asserting what `host out` nodes deliver. */
class ChannelSteps {
    @Given("^the host collects channel $Q$")
    fun theHostCollectsChannel(channel: String) {
        if (channel !in world.current.collectors) world.current.collect(channel)
    }

    @Given("^two collectors of channel $Q$")
    fun twoCollectorsOfChannel(channel: String) {
        repeat(2) { world.current.collect(channel) }
    }

    @Given("^nobody collects channel $Q$")
    fun nobodyCollectsChannel(channel: String) {
        world.uncollected += channel
    }

    @When("^the host sends ([\\[{].*) on channels? (\"[^\"]*\"(?: and \"[^\"]*\")*)$")
    fun theHostSends(messages: String, channels: String) {
        val names = Regex("\"([^\"]*)\"").findAll(channels).map { it.groupValues[1] }.toList()
        // placeholders such as <server> (http request scenarios)
        names.forEach { channel -> jsonList(world.substitute(messages)).forEach { send(channel, it as KgObject) } }
    }

    @When("^the host sends payloads? (.+) on channel $Q$")
    fun theHostSendsPayloads(payloads: String, channel: String) {
        jsonList(payloads).forEach { payload -> send(channel, KgObject().also { it["payload"] = payload }) }
    }

    @When("^the host sends (\\d+) messages on channel $Q(?: at once)?$")
    fun theHostSendsMessages(count: Int, channel: String) {
        repeat(count) { i -> send(channel, KgObject().also { it["payload"] = KgNumber(i.toDouble()) }) }
    }

    @When("^the host sends a message(?: with (\\w+) (.+))? on channel $Q$")
    fun theHostSendsAMessage(property: String?, value: String?, channel: String) {
        val msg = KgObject().also { it["payload"] = KgString("m-" + UUID.randomUUID()) }
        if (property != null) msg[property] = json(world.substitute(value!!)) // e.g. a <server> URL
        world.sent = msg.deepClone() as KgObject
        send(channel, msg)
    }

    @Then("^sending on channel $Q returns (\\d+)$")
    fun sendingReturns(channel: String, count: Int) {
        assertThat(send(channel, KgObject())).isEqualTo(count)
    }

    @Then("^channel $Q receives a message with payload ((?:(?! and ).)+)(?: and topic (.+))?$")
    fun receivesAMessageWithPayload(channel: String, payload: String, topic: String?) {
        val expected = json(payload)
        val expectedTopic = topic?.let { json(it) }
        awaitMessage(channel, "payload ${show(expected)}" + (expectedTopic?.let { " and topic ${show(it)}" } ?: "")) {
            it["payload"].sameAs(expected) && (expectedTopic == null || it["topic"].sameAs(expectedTopic))
        }
    }

    @Then("^channel $Q receives a message without payload and with topic (.+)$")
    fun receivesAMessageWithoutPayload(channel: String, topic: String) {
        val expectedTopic = json(topic)
        awaitMessage(channel, "no payload and topic ${show(expectedTopic)}") {
            it["payload"] == KgUndefined && it["topic"].sameAs(expectedTopic)
        }
    }

    @Then("^channel $Q receives a message whose $Q is (.+)$")
    fun receivesAMessageWhose(channel: String, path: String, value: String) {
        val expected = json(value)
        awaitMessage(channel, "$path = ${show(expected)}") { it.at(path).sameAs(expected) }
    }

    @Then("^$Q is (.+)$")
    fun matchedMessagePropertyIs(path: String, value: String) {
        val msg = world.matched.singleOrNull() ?: throw AssertionError("no single matched message: ${world.matched}")
        assertWithMessage(show(msg)) { assertThat(show(msg.at(path))).isEqualTo(show(json(value))) }
    }

    @Then("^channel $Q receives exactly one message with payload (.+)$")
    fun receivesExactlyOneMessage(channel: String, payload: String) = receivesPayloads(channel, payload)

    @Then("^channel $Q receives (?:only the messages with )?payloads (.+)$")
    fun receivesPayloads(channel: String, payloads: String) {
        val expected = jsonList(payloads)
        world.settle()
        val got = messages(channel)
        assertWithMessage(show(got)) { assertThat(show(got.map { it["payload"] })).isEqualTo(show(expected)) }
        world.matched = got
    }

    @Then("^channel $Q received exactly (\\d+) messages?$")
    fun receivedExactly(channel: String, count: Int) {
        world.settle()
        val got = messages(channel)
        assertWithMessage(show(got)) { assertThat(got).hasSize(count) }
        world.matched = got
    }

    @Then("^channel $Q receives nothing$")
    fun receivesNothing(channel: String) {
        world.settle()
        assertWithMessage(show(messages(channel))) { assertThat(messages(channel)).isEmpty() }
    }

    @Then("^channel $Q and channel $Q each receive a message with payload (.+)$")
    fun eachReceive(a: String, b: String, payload: String) {
        val expected = json(payload)
        val first = awaitMessage(a, "payload ${show(expected)}") { it["payload"].sameAs(expected) }
        val second = awaitMessage(b, "payload ${show(expected)}") { it["payload"].sameAs(expected) }
        world.matched = listOf(first, second)
    }

    @Then("^both messages have the same $Q$")
    fun bothMessagesHaveTheSame(path: String) {
        val (a, b) = world.matched
        assertThat(a.at(path)).isNotEqualTo(KgUndefined)
        assertThat(show(a.at(path))).isEqualTo(show(b.at(path)))
    }

    @Then("^changing the message from channel $Q does not change the message from channel $Q$")
    fun changingOneDoesNotChangeTheOther(a: String, b: String) {
        val msgA = world.current.collector(a).messages.snapshot().first()
        val msgB = world.current.collector(b).messages.snapshot().first()
        val before = msgB.deepClone()
        msgA["payload"] = KgString("changed")
        msgA["extra"] = KgNumber(1.0)
        assertThat(msgA === msgB).isFalse()
        assertThat(show(msgB)).isEqualTo(show(before))
    }

    @Then("^both collectors receive a message with payload (.+)$")
    fun bothCollectorsReceive(payload: String) {
        val expected = json(payload)
        val collectors = world.current.collectors.values.flatten()
        assertThat(collectors.size).isAtLeast(2)
        collectors.forEach { collector ->
            awaitThat({ "collector of '${collector.channel}' got ${show(collector.messages.snapshot())}" }) {
                collector.messages.snapshot().any { it["payload"].sameAs(expected) }
            }
        }
    }

    @Then("^the host receives on channel $Q what it sends on channel $Q$")
    fun receivesWhatItSends(out: String, input: String) {
        val payload = KgString("echo-" + UUID.randomUUID())
        if (out !in world.current.collectors) world.current.collect(out)
        assertThat(send(input, KgObject().also { it["payload"] = payload })).isAtLeast(1)
        awaitMessage(out, "payload ${show(payload)}") { it["payload"].sameAs(payload) }
    }

    companion object {
        /** Sends [msg] on [channel] of the current runtime; returns the number of `host in` nodes reached. */
        fun send(channel: String, msg: KgObject, handle: RuntimeHandle = world.current): Int =
            world.clock.run { handle.knotengruen.host.channel(channel).send(msg) }

        fun messages(channel: String, handle: RuntimeHandle = world.current): List<KgObject> =
            handle.collector(channel).messages.snapshot()

        /** Waits for a message on [channel] matching [predicate]; it becomes the matched message. */
        fun awaitMessage(
            channel: String,
            description: String,
            handle: RuntimeHandle = world.current,
            predicate: (KgObject) -> Boolean,
        ): KgObject {
            val failure = {
                "channel '$channel' got no message with $description; got ${show(messages(channel, handle))}"
            }
            awaitThat(failure) { messages(channel, handle).any(predicate) }
            return messages(channel, handle).first(predicate).also { world.matched = listOf(it) }
        }

        fun payload(value: KgValue) = KgObject().also { it["payload"] = value }
    }
}
