package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.runtime.DeployType

/** Steps of the runtime-core spec (flow engine). */
class RuntimeCoreSteps {
    private val counter = LifecycleCounter()

    @Then("^no uncaught error is reported$")
    fun noUncaughtError() {
        world.settle()
        assertThat(world.current.uncaught.snapshot()).isEmpty()
    }

    @Given("^a host node type $Q that sets status (\\{.*\\}) on input$")
    fun aStatusNodeType(type: String, status: String) {
        val o = jsonObject(status)
        world.addNodeType(statusNodeType(type, NodeStatus(o["fill"].str(), o["shape"].str(), o["text"].str())))
    }

    @Then("^the statuses flow reports $Q for node $Q$")
    fun theStatusesFlowReports(text: String, id: String) {
        awaitThat({ "no status '$text' for $id: ${world.current.statuses.snapshot()}" }) {
            world.current.statuses.snapshot().any { it.nodeId == id && it.status.text == text }
        }
    }

    @Given("^a host node type $Q that counts starts and closes$")
    fun aCountingNodeType(type: String) {
        world.addNodeType(counter.nodeType(type))
    }

    @When("^the host (?:deploys the flows|calls setFlows) with a changed name of $Q as a $Q deploy$")
    fun deployWithChangedName(id: String, type: String) {
        val flows = checkNotNull(world.flows).deepClone() as KgArray
        flows.items.filterIsInstance<KgObject>().single { it["id"].str() == id }["name"] = KgString("changed")
        world.result =
            world.clock.run { world.knotengruen.setFlows(flows, type = DeployType.valueOf(type.uppercase())) }
    }

    @Then("^$Q was closed (once|twice|never) and started (once|twice)$")
    fun wasClosedAndStarted(id: String, closes: String, starts: String) {
        world.settle()
        assertThat(counter.closes(id)).isEqualTo(times(closes))
        assertThat(counter.starts(id)).isEqualTo(times(starts))
    }

    @Then("^$Q was started (once|twice) and never closed$")
    fun wasStartedAndNeverClosed(id: String, starts: String) = wasClosedAndStarted(id, "never", starts)

    private fun times(word: String) = listOf("never", "once", "twice").indexOf(word)

    @Then("^sending (\\{.*\\}) on channel $Q delivers it to channel $Q$")
    fun sendingDelivers(msg: String, input: String, out: String) {
        val sent = jsonObject(msg)
        val payload = sent["payload"]
        assertThat(ChannelSteps.send(input, sent)).isEqualTo(1)
        ChannelSteps.awaitMessage(out, "payload ${show(payload)}") { it["payload"].sameAs(payload) }
    }

    @Then("^after redeploying the same flows with credentials (\\{.*\\}) the payload is still (.+)$")
    fun afterRedeployingWithCredentials(credentials: String, payload: String) {
        val flows = checkNotNull(world.flows).deepClone() as KgArray
        flows.items.filterIsInstance<KgObject>().filter { it.containsKey("credentials") }
            .forEach { it["credentials"] = jsonObject(credentials) }
        world.deploy(flows)
        val expected = json(payload)
        val before = ChannelSteps.messages("out").size
        ChannelSteps.send("in", ChannelSteps.payload(KgString("again")))
        awaitThat({ "no second message: ${show(ChannelSteps.messages("out"))}" }) {
            ChannelSteps.messages("out").size > before
        }
        assertThat(show(ChannelSteps.messages("out").last()["payload"])).isEqualTo(show(expected))
    }
}
