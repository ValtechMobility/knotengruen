package io.github.valtechmobility.knotengruen.acceptance.steps

import com.google.common.truth.Truth.assertThat
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.runtime.EnvSource
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen

/** Runtime setup, flows and lifecycle steps shared by all areas. */
class RuntimeSteps {
    @Given("^a Knotengruen runtime with the (.+) node(?:s| modules)$")
    fun aRuntimeWith(modules: String) {
        world.useModules(modules.split(", ", " and ").map { it.trim() })
    }

    @Given("^(?:the )?flows:$")
    fun theFlows(flows: String) {
        world.flows = flowsOf(world.substitute(flows))
        world.flowsDeployed = false
    }

    @Given("^the runtime setting functionGlobalContext (\\{.*\\})$")
    fun functionGlobalContext(value: String) {
        val context = jsonObject(value)
        world.configure { functionGlobalContext = context }
    }

    @Given("^the runtime setting (\\w+) is (.+)$")
    fun runtimeSetting(name: String, value: String) {
        val parsed = json(value)
        world.configure { settings[name] = parsed }
    }

    @Given("^the host environment has (.+)$")
    fun hostEnvironment(assignments: String) {
        val values = Regex("(\\w+)=\"([^\"]*)\"").findAll(assignments)
            .associate { it.groupValues[1] to it.groupValues[2] }
        assertThat(values).isNotEmpty()
        world.configure { env = EnvSource.of(values) }
    }

    @Given("^a userDir in a temporary directory$")
    fun aUserDir() {
        val dir = world.dir ?: world.tempDir().also { world.dir = it }
        world.configure { userDir = dir }
    }

    @Given("^contextStorage (\\{.*\\})$")
    fun contextStorage(value: String) {
        val storage = jsonObject(value)
        world.configure { contextStorage = storage }
    }

    @Given("^a node close timeout of (\\d+) ms$")
    fun nodeCloseTimeout(ms: Int) {
        world.configure { nodeCloseTimeout = ms }
    }

    @When("^(?:the runtime is started|the host starts the runtime)$")
    fun theRuntimeIsStarted() {
        val flows = world.flows
        if (flows != null && !world.flowsDeployed) world.deploy(flows)
        world.clock.run { world.knotengruen.start() }
    }

    @When("^the runtime is not started$")
    fun theRuntimeIsNotStarted() {
        world.deploy()
        assertThat(world.knotengruen.state.value).isNotEqualTo(Knotengruen.State.STARTED)
    }

    @When("^the host closes the runtime$")
    fun theHostClosesTheRuntime() {
        world.clock.run { world.knotengruen.close() }
    }

    @When("^the runtime runs for (\\d+(?:\\.\\d+)?) seconds$")
    fun theRuntimeRunsFor(seconds: Double) {
        world.clock.advance(kotlin.time.Duration.parse("${seconds}s"))
    }

    @When("^(\\d+(?:\\.\\d+)?) (?:s|seconds?) pass(?:es)?$")
    fun timePasses(seconds: Double) = theRuntimeRunsFor(seconds)

    @Then("^state is (CREATED|STARTED|STOPPED|CLOSED)$")
    fun stateIs(state: String) {
        assertThat(world.knotengruen.state.value).isEqualTo(Knotengruen.State.valueOf(state))
    }

    @Then("^exactly one (\\w+) log record says \"(.*)\"$")
    fun exactlyOneLogRecordSays(level: String, text: String) {
        world.settle()
        val records = world.current.logs.snapshot()
        val matching = records.filter { it.level == LogLevel.valueOf(level) && it.message == text }
        assertWithMessage(records.joinToString("\n") { "${it.level} ${it.message}" }) {
            assertThat(matching).hasSize(1)
        }
    }

    @Then("^an (\\w+) log record with the flow id $Q contains $Q$")
    fun aLogRecordWithFlowIdContains(level: String, flowId: String, text: String) {
        awaitThat({ "no $level log record of flow '$flowId' containing '$text': ${world.current.logs.snapshot()}" }) {
            world.current.logs.snapshot().any {
                // a flow logs with its own id as the record's id (Node-RED Flow.log), nodes with their flow as z
                it.level == LogLevel.valueOf(level) && (it.flowId == flowId || it.nodeId == flowId) &&
                    text in it.message
            }
        }
    }

    @Then("^getFlows returns the (?:[\\w-]+ )?node $Q without credentials$")
    fun getFlowsReturnsNodeWithoutCredentials(id: String) {
        val flows = world.clock.run { world.knotengruen.getFlows() }.flows
        val node = flows.items.filterIsInstance<KgObject>().singleOrNull { it["id"].str() == id }
            ?: throw AssertionError("getFlows has no node '$id': ${show(flows)}")
        assertThat(node.containsKey("credentials")).isFalse()
        assertThat(KgJson.stringify(flows)).doesNotContain("credentials")
    }

    @Then("^it fails with (\\w+) $Q$")
    fun itFailsWithMessage(type: String, message: String) {
        assertThat(assertFailure(type).message).isEqualTo(message)
    }

    @Then("^it fails with (\\w+)$")
    fun itFailsWith(type: String) {
        assertFailure(type)
    }

    companion object {
        /** The last attempted step failed with an exception of simple class name [type]; returns it. */
        fun assertFailure(type: String): Throwable {
            val failure = world.failure ?: throw AssertionError("expected $type, but the call succeeded")
            assertWithMessage(failure.stackTraceToString()) {
                assertThat(failure::class.simpleName).isEqualTo(type)
            }
            return failure
        }

        fun flowsWithout(flows: KgArray, id: String): KgArray =
            KgArray(flows.items.filterNot { (it as KgObject)["id"].str() == id }.toMutableList())
    }
}

/** Lets scenario time pass until [condition] holds (at most [World.WITHIN]). */
fun awaitThat(description: () -> String, condition: () -> Boolean) = world.clock.awaitCondition(
    World.WITHIN,
    { description() + if (world.hasRuntime()) world.current.diagnostics() else "" },
    condition
)

/** Runs [block]; on failure the AssertionError carries [context] as well. */
fun assertWithMessage(context: String, block: () -> Unit) {
    try {
        block()
    } catch (e: AssertionError) {
        throw AssertionError("${e.message}\n-- context:\n$context", e)
    }
}
