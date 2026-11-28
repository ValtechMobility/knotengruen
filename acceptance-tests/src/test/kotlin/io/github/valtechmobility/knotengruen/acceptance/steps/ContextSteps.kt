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
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import java.io.File

/**
 * Context steps. Reading node/global context from the host needs the runtime internals (`contextProvider`,
 * `@InternalKnotengruenApi`): the embedding API has no context accessor.
 */
class ContextSteps {
    @Given("^a host node type $Q that writes msg.payload to its node context and to the global context key of its id$")
    fun aWriterNodeType(type: String) {
        world.addNodeType(
            NodeType(type, "acceptance/$type") { env ->
                object : KgNode(env) {
                    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                        context.set(KEY, msg["payload"])
                        context.global.set(id, msg["payload"])
                        done()
                    }
                }
            }
        )
    }

    @Given("^a host node type $Q that writes msg.payload to its flow context$")
    fun aFlowWriterNodeType(type: String) {
        world.addNodeType(
            NodeType(type, "acceptance/$type") { env ->
                object : KgNode(env) {
                    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                        context.flow.set(KEY, msg["payload"])
                        done()
                    }
                }
            }
        )
    }

    @Given("^a host node type $Q that sets flow keys $Q and $Q of store $Q to payload and topic with one call$")
    fun aMultiKeyNodeType(type: String, key1: String, key2: String, store: String) {
        world.addNodeType(
            NodeType(type, "acceptance/$type") { env ->
                object : KgNode(env) {
                    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                        val keys = listOf(key1, key2)
                        context.flow.set(keys, listOf(msg["payload"], msg["topic"]), store)
                        msg["payload"] = KgArray(context.flow.get(keys, store).toMutableList())
                        send(msg)
                        done()
                    }
                }
            }
        )
    }

    @Then("^the node context of $Q holds (.+)$")
    fun theNodeContextHolds(id: String, value: String) {
        val expected = json(value)
        var got: KgValue = KgUndefined
        awaitThat({ "node context of '$id' is ${show(got)}, expected ${show(expected)}" }) {
            got = nodeContext(id)[KEY] ?: KgUndefined
            got.sameAs(expected)
        }
    }

    @Then("^the node context of $Q is empty$")
    fun theNodeContextIsEmpty(id: String) {
        assertThat(show(KgObject().also { o -> nodeContext(id).forEach { (k, v) -> o[k] = v } })).isEqualTo("{}")
    }

    @Then("^the global context holds (\\{.*\\})$")
    fun theGlobalContextHolds(value: String) {
        val expected = jsonObject(value)
        val global = globalContext()
        expected.entries().forEach { (k, v) -> assertThat(show(global[k] ?: KgUndefined)).isEqualTo(show(v)) }
    }

    @When("^the host deploys the flows without node $Q$")
    fun deployWithoutNode(id: String) {
        world.deploy(RuntimeSteps.flowsWithout(checkNotNull(world.flows), id))
    }

    @When("^a new runtime with the same userDir and flows is started$")
    fun aNewRuntimeWithTheSameUserDir() {
        world.create(World.MAIN)
        world.flowsDeployed = false
        RuntimeSteps().theRuntimeIsStarted()
    }

    @Then("^the file $Q in the userDir contains (\\{.*\\}) indented with 4 spaces$")
    fun theFileContainsIndented(path: String, value: String) {
        assertThat(userDirFile(path).readText()).isEqualTo(KgJson.stringify(json(value), indent = 4))
    }

    @Then("^the file $Q in the userDir contains key $Q and not key $Q$")
    fun theFileContainsKey(path: String, present: String, absent: String) {
        val content = json(userDirFile(path).readText()) as KgObject
        assertThat(content.keys()).contains(present)
        assertThat(content.keys()).doesNotContain(absent)
    }

    @Then("^the userDir has files below $Q$")
    fun theUserDirHasFilesBelow(path: String) {
        assertThat(filesBelow(path)).isNotEmpty()
    }

    @When("^the host calls clearContext$")
    fun theHostCallsClearContext() = world.attempt { world.knotengruen.clearContext() }

    @When("^the host stops the runtime and calls clearContext$")
    fun stopAndClearContext() {
        world.clock.run { world.knotengruen.stop() }
        world.clock.run { world.knotengruen.clearContext() }
    }

    @Then("^no context files remain below $Q in the userDir$")
    fun noContextFilesRemain(path: String) {
        assertThat(filesBelow(path)).isEmpty()
    }

    @Then("^after start the global context holds only (\\{.*\\})$")
    fun afterStartTheGlobalContextHoldsOnly(value: String) {
        world.clock.run { world.knotengruen.start() }
        val global = globalContext()
        assertThat(show(KgObject().also { o -> global.forEach { (k, v) -> o[k] = v } })).isEqualTo(show(json(value)))
    }

    private fun userDirFile(path: String) = File(checkNotNull(world.dir) { "no userDir" }, path)

    private fun filesBelow(path: String) = userDirFile(path).walkTopDown().filter { it.isFile }.map { it.path }.toList()

    companion object {
        const val KEY = "v"

        /** Node context of node [id] on tab `t1` (all keys of the default store). */
        fun nodeContext(id: String, flowId: String = "t1"): Map<String, KgValue> = world.clock.run {
            world.knotengruen.advanced.withRuntime {
                val ctx = contextProvider.nodeContext(id, flowId)
                ctx.keys().associateWith { ctx.get(it) }
            }
        }

        fun globalContext(): Map<String, KgValue> = world.clock.run {
            world.knotengruen.advanced.withRuntime {
                val global = contextProvider.nodeContext("acceptance-reader", "t1").global
                global.keys().associateWith { global.get(it) }
            }
        }
    }
}
