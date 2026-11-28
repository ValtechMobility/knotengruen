package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/** Steps of the host-integration spec: host node types, services and the HostNodes lifecycle. */
class HostSteps {
    private var services = mutableMapOf<String, Double>()
    private var sharedHostNodes: HostNodes? = null
    private var slowClose: SlowClose? = null
    private var deployFinishedAt = -1
    private var sendFinishedAt = -1
    private var sendResult = -1

    @Given("^a host service that returns (\\d+) for $Q$")
    fun aHostService(value: Double, signal: String) {
        services[signal] = value
    }

    @Given("^a host node type \"vehicle signal\" whose factory passes that service to the node$")
    fun vehicleSignalType() {
        val values = services.toMap()
        world.addNodeType(vehicleSignalType { signal -> values[signal] ?: error("unknown signal $signal") })
    }

    @Given("^a host config node type $Q with credential $Q$")
    fun aHostConfigNodeType(type: String, credential: String) {
        world.addNodeType(AssetServerNode.type(type, credential))
    }

    @Given("^a host node type $Q that looks up its $Q config node with red.getNode and sends its url and token$")
    fun anAssetNodeType(type: String, property: String) {
        world.addNodeType(assetNodeType(type, property))
    }

    @Given("^a host node type $Q that calls done with the error $Q$")
    fun aFailingNodeType(type: String, error: String) {
        world.addNodeType(failingNodeType(type, error))
    }

    @Given("^the host registers node type $Q returning $Q and then node type $Q returning $Q$")
    fun theHostRegistersTwice(type1: String, value1: String, type2: String, value2: String) {
        world.addNodeType(constantNodeType(type1, KgString(value1)))
        world.addNodeType(constantNodeType(type2, KgString(value2)))
    }

    @Given("^one HostNodes instance registered with two Knotengruen runtimes $Q and $Q$")
    fun oneHostNodesForTwoRuntimes(first: String, second: String) {
        val shared = HostNodes()
        world.create(first, hostNodes = shared)
        world.create(second, hostNodes = shared)
    }

    @When("^the host uses the host bridge of runtime $Q$")
    fun theHostUsesTheBridge(name: String) {
        world.handle(name).knotengruen.host.channel("x")
    }

    @Then("^using the host bridge of runtime $Q fails with an IllegalStateException mentioning $Q$")
    fun usingTheBridgeFails(name: String, text: String) {
        val e = runCatching { world.handle(name).knotengruen.host.channel("x") }.exceptionOrNull()
        assertThat(e).isInstanceOf(IllegalStateException::class.java)
        assertThat(e!!.message).contains(text)
    }

    @Given("^a host node type $Q whose close takes (\\d+) s$")
    fun aSlowCloseNodeType(type: String, seconds: Int) {
        val slow = SlowClose(seconds.seconds)
        slowClose = slow
        world.addNodeType(slow.nodeType(type))
    }

    @When("^the host redeploys the flows and sends (\\{.*\\}) on channel $Q while the deploy is closing nodes$")
    fun redeployAndSendWhileClosing(msg: String, channel: String) {
        val slow = checkNotNull(slowClose)
        val flows = checkNotNull(world.flows)
        val order = AtomicInteger()
        val knotengruen = world.knotengruen
        world.clock.run {
            coroutineScope {
                val deploy = async {
                    knotengruen.setFlows(flows.deepClone() as KgArray)
                    deployFinishedAt = order.incrementAndGet()
                }
                slow.closing.await()
                val sent = async {
                    sendResult = knotengruen.host.channel(channel).send(jsonObject(msg))
                    sendFinishedAt = order.incrementAndGet()
                }
                deploy.await()
                sent.await()
            }
        }
    }

    @Then("^send returns (\\d+) after the deploy has finished$")
    fun sendReturnsAfterTheDeploy(count: Int) {
        assertThat(sendResult).isEqualTo(count)
        assertThat(deployFinishedAt).isGreaterThan(0)
        assertThat(sendFinishedAt).isGreaterThan(deployFinishedAt)
    }

    @Given("^one HostNodes instance registered with runtime $Q, which is started with these flows$")
    fun oneHostNodesWithRuntime(name: String) {
        val shared = HostNodes().also { sharedHostNodes = it }
        startNamed(name, shared)
    }

    private fun startNamed(name: String, hostNodes: HostNodes) {
        val handle = world.create(name, hostNodes = hostNodes)
        val flows = checkNotNull(world.flows)
        world.collectHostOutChannels(handle, flows)
        world.clock.run {
            handle.knotengruen.setFlows(flows.deepClone() as KgArray)
            handle.knotengruen.start()
        }
    }

    @Given("^the host collects channel $Q of runtime $Q$")
    fun theHostCollectsChannelOf(channel: String, name: String) {
        val handle = world.handle(name)
        if (channel !in handle.collectors) handle.collect(channel)
    }

    @When("^runtime $Q is closed$")
    fun runtimeIsClosed(name: String) {
        world.clock.run { world.handle(name).knotengruen.close() }
    }

    @Then("^the collector of channel $Q of runtime $Q completes$")
    fun theCollectorCompletes(channel: String, name: String) {
        val collector = world.handle(name).collector(channel)
        awaitThat({ "the collector of '$channel' of runtime '$name' did not complete" }) { collector.completed }
    }

    @When("^a new runtime $Q is created with the same HostNodes instance and the same flows$")
    fun aNewRuntimeWithTheSameHostNodes(name: String) {
        startNamed(name, checkNotNull(sharedHostNodes))
    }

    @Then("^sending on channel $Q of runtime $Q reaches channel $Q of runtime $Q$")
    fun sendingReaches(input: String, from: String, out: String, to: String) {
        val payload = KgString("to-$to")
        val count = ChannelSteps.send(input, ChannelSteps.payload(payload), world.handle(from))
        assertThat(count).isEqualTo(1)
        ChannelSteps.awaitMessage(out, "payload ${show(payload)}", world.handle(to)) { it["payload"] == payload }
    }

    @Given("^a runtime created with nodes\\(HostNodes\\(\\), HostNodes\\(\\)\\)$")
    fun aRuntimeWithTwoHostNodes() {
        world.create(World.MAIN, hostNodes = null) { nodes(HostNodes(), HostNodes()) }
    }

    @Then("^using knotengruen.host fails with an IllegalStateException mentioning $Q$")
    fun usingKnotengruenHostFails(text: String) {
        val e = runCatching { world.knotengruen.host }.exceptionOrNull()
        assertThat(e).isInstanceOf(IllegalStateException::class.java)
        assertThat(e!!.message).contains(text)
        assertThat(world.knotengruen.state.value).isEqualTo(Knotengruen.State.CREATED)
    }
}
