package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.LocationProvider
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Steps of the nodes-extra spec that are not shared with other areas (datetime_switch, location_switch). */
class ExtraSteps {
    /** Calls of the location provider of this scenario (the steps object lives for one scenario). */
    private var locationCalls = 0

    @Given("^the local time is (\\S+)$")
    fun theLocalTimeIs(time: String) {
        val now = LocalDateTime.parse(time).toInstant(ZoneOffset.UTC).toEpochMilli()
        // the runtime clock reads `now` (and follows virtual time from there); runtimes are created later
        when (val clock = world.clock) {
            is VirtualClock -> clock.setWallClock(now)
            else -> world.configure { this.clock = KnotengruenClock { now } }
        }
        // replaces the node types of a default ExtraNodes() registered by the Background (later registration wins)
        world.addModule(ExtraNodes(KnotengruenTimeZone.UTC))
    }

    @Given("^the location provider reports no location$")
    fun theLocationProviderReportsNoLocation() {
        world.addModule(
            ExtraNodes(
                locationProvider = LocationProvider {
                    locationCalls++
                    null
                }
            )
        )
    }

    @Given("^the location provider throws $Q$")
    fun theLocationProviderThrows(message: String) {
        world.addModule(
            ExtraNodes(
                locationProvider = LocationProvider {
                    locationCalls++
                    throw IllegalStateException(message)
                }
            )
        )
    }

    @Then("^the location provider was asked (\\d+) times?$")
    fun theLocationProviderWasAsked(times: Int) {
        world.settle()
        assertThat(locationCalls).isEqualTo(times)
    }

    @Then("^channel $Q receives the message unchanged$")
    fun receivesTheMessageUnchanged(channel: String) {
        val sent = checkNotNull(world.sent) { "no message sent" }
        val got = ChannelSteps.awaitMessage(channel, "the sent message") { it["payload"].sameAs(sent["payload"]) }
        got.remove("_msgid") // added by the runtime
        assertThat(show(got)).isEqualTo(show(sent))
    }

    @Then("^channels (\"[^\"]*\"(?: and \"[^\"]*\")+) receive nothing$")
    fun channelsReceiveNothing(channels: String) {
        world.settle()
        Regex("\"([^\"]*)\"").findAll(channels).forEach {
            val name = it.groupValues[1]
            assertWithMessage(name) { assertThat(ChannelSteps.messages(name)).isEmpty() }
        }
    }

    @Then("^only channel $Q receives the message$")
    fun onlyChannelReceives(channel: String) {
        receivesTheMessageUnchanged(channel)
        world.settle()
        world.current.collectors.forEach { (name, collectors) ->
            val expected = if (name == channel) 1 else 0
            assertWithMessage(name) { assertThat(collectors.first().messages.size).isEqualTo(expected) }
        }
    }
}
