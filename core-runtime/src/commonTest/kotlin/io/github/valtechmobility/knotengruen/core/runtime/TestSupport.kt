package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.runtime.messages.CoreRuntimeMessages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** Shared state of the probe nodes of one test (like `currentNodes`/`stoppedOrder` in Flow_spec.js). */
class Probe {
    val created = mutableListOf<String>()
    val stoppedOrder = mutableListOf<String>()
    val nodes = mutableMapOf<String, ProbeNode>()
    operator fun get(id: String): ProbeNode = nodes.getValue(id)
}

enum class ProbeMode {
    /** Legacy 1-arg handler: `node.send(msg)`, never calls done (Flow_spec TestNode). */
    TEST,

    /** `node.error("test error", msg)` (TestErrorNode). */
    ERROR,

    /** `send(msg); done()` (TestDoneNode). */
    DONE,

    /** Sets `msg.handled`, records and sends (TestAsyncNode). */
    ASYNC,

    /** Throws from the input handler. */
    THROW,

    /** Calls `done("boom")`. */
    DONE_ERROR,

    /** `node.status({text:"test status"})` (Subflow_spec TestStatusNode). */
    STATUS,

    /** Sends `{payload: flow.getSetting("__KEY__"), receivedEnv}` (Subflow_spec TestEnvNode). */
    ENV,

    /** Sends `{payload: flow.getSetting("NR_NODE_NAME")}` (TestNameEnvNode). */
    NAME_ENV,

    /** Sends `{payload: flow.getSetting("NR_NODE_ID")}` (TestIDEnvNode). */
    ID_ENV,
}

class ProbeNode(env: NodeEnv, private val probe: Probe, private val mode: ProbeMode) : KgNode(env) {
    var handled = 0
    val messages = mutableListOf<KgObject>()
    var removedFlag: Boolean? = null
    private val closeDelay = config["closeDelay"].toJsNumber().takeIf { !it.isNaN() }?.toLong() ?: 0L

    val nodeEnv: NodeEnv get() = env
    val scope: CoroutineScope get() = nodeScope

    /** [KgNode.configChange] when this instance was created. */
    val createdWith: io.github.valtechmobility.knotengruen.core.model.ConfigChange = configChange

    init {
        probe.created += id
        probe.nodes[id] = this
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        handled++
        when (mode) {
            ProbeMode.TEST -> {
                messages += msg
                send(msg)
            }

            ProbeMode.ERROR -> error("test error", msg)

            ProbeMode.DONE -> {
                messages += msg
                send(msg)
                done()
            }

            ProbeMode.ASYNC -> {
                msg["handled"] = KgNumber(handled.toDouble())
                messages += msg
                send(msg)
            }

            ProbeMode.THROW -> throw IllegalStateException("thrown")

            ProbeMode.DONE_ERROR -> done("boom")

            ProbeMode.STATUS -> status(
                io.github.valtechmobility.knotengruen.core.model.NodeStatus(text = "test status")
            )

            ProbeMode.ENV -> {
                messages += msg
                val flow = (env as io.github.valtechmobility.knotengruen.core.runtime.flow.NodeInstance).flow
                val receivedEnv = KgObject()
                listOf("__KEY__", "__KEY1__", "__KEY2__", "__KEY3__", "__KEY4__").forEach {
                    receivedEnv[it] =
                        flow.getSetting(it)
                }
                send(
                    KgObject().also {
                        it["payload"] = flow.getSetting("__KEY__")
                        it["receivedEnv"] = receivedEnv
                    }
                )
            }

            ProbeMode.NAME_ENV, ProbeMode.ID_ENV -> {
                messages += msg
                val flow = (env as io.github.valtechmobility.knotengruen.core.runtime.flow.NodeInstance).flow
                val key = if (mode == ProbeMode.NAME_ENV) "NR_NODE_NAME" else "NR_NODE_ID"
                send(KgObject().also { it["payload"] = flow.getSetting(key) })
            }
        }
    }

    override suspend fun onClose(removed: Boolean) {
        if (closeDelay > 0) delay(closeDelay)
        removedFlag = removed
        probe.stoppedOrder += id
    }
}

fun probeTypes(probe: Probe): List<NodeType> = listOf(
    "test" to ProbeMode.TEST, "testError" to ProbeMode.ERROR, "testDone" to ProbeMode.DONE,
    "testAsync" to ProbeMode.ASYNC, "testThrow" to ProbeMode.THROW, "testDoneError" to ProbeMode.DONE_ERROR,
    "catch" to ProbeMode.ASYNC, "status" to ProbeMode.ASYNC, "complete" to ProbeMode.ASYNC,
    "conf" to ProbeMode.TEST, "global-config" to ProbeMode.TEST,
    "testStatus" to ProbeMode.STATUS, "testEnv" to ProbeMode.ENV, "testNameEnv" to ProbeMode.NAME_ENV,
    "testIDEnv" to ProbeMode.ID_ENV, "test1" to ProbeMode.ASYNC, "test2" to ProbeMode.ASYNC
).map { (type, mode) ->
    NodeType(type, "test/$type", credentials = mapOf("user" to CredentialDef(), "pass" to CredentialDef("password"))) {
        ProbeNode(it, probe, mode)
    }
}

fun json(text: String) = KgJson.parse(text)
fun flowOf(text: String) = KgJson.parse(text) as KgArray
fun objOf(text: String) = KgJson.parse(text) as KgObject

class RuntimeFixture(val probe: Probe, val runtime: KnotengruenRuntime) {
    val logs = mutableListOf<LogEntry>()

    init {
        runtime.log.addHandler { logs += it }
    }

    operator fun get(id: String) = probe[id]
}

/** Node-RED's en-US catalogs (D48: from core-runtime-messages, a test dependency only). */
val EN_US: I18n = I18n(CoreRuntimeMessages.catalogs)

fun TestScope.fixture(
    settings: String = "{}",
    env: Map<String, String> = emptyMap(),
    extraTypes: List<NodeType> = emptyList(),
    observer: NodeObserver? = null,
): RuntimeFixture {
    val probe = Probe()
    val registry = NodeRegistry().apply { registerAll(probeTypes(probe) + extraTypes) }
    val runtime = KnotengruenRuntime(
        registry,
        objOf(settings),
        CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
        envSource = EnvSource.of(env),
        translator = EN_US,
        observer = observer
    )
    return RuntimeFixture(probe, runtime)
}
