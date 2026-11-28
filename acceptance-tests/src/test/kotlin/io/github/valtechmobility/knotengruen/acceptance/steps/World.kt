package io.github.valtechmobility.knotengruen.acceptance.steps

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.sequence.SequenceNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.KnotengruenConfig
import io.github.valtechmobility.knotengruen.runtime.embed.LogEvent
import io.github.valtechmobility.knotengruen.runtime.embed.NodeStatusUpdate
import io.github.valtechmobility.knotengruen.runtime.embed.RuntimeEvent
import io.github.valtechmobility.knotengruen.runtime.embed.UncaughtError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Items an observer has seen so far (thread-safe; collectors may run on other threads in real time). */
class Recorder<T> {
    private val items = CopyOnWriteArrayList<T>()

    fun add(item: T) {
        items += item
    }

    fun snapshot(): List<T> = items.toList()

    /** Forgets what was recorded so far (a precondition step's output is not part of the scenario's outcome). */
    fun clear() = items.clear()

    val size: Int get() = items.size
}

/** One collector of a host channel (`knotengruen.host.channel(name).messages`). */
class Collector(val channel: String) {
    val messages = Recorder<KgObject>()

    @Volatile
    var completed: Boolean = false
}

/**
 * A [Knotengruen] of the scenario and everything observed from it since its creation: lifecycle events, statuses,
 * debug messages, all log records (any level), uncaught errors and host channel collectors.
 */
class RuntimeHandle(val name: String, val knotengruen: Knotengruen, private val clock: Clock, val dir: String?) {
    val events = Recorder<RuntimeEvent>()
    val statuses = Recorder<NodeStatusUpdate>()
    val debug = Recorder<KgObject>()
    val logs = Recorder<LogEvent>()
    val uncaught = Recorder<UncaughtError>()
    val collectors = mutableMapOf<String, MutableList<Collector>>()
    private val scope = CoroutineScope(SupervisorJob() + clock.collectorDispatcher)

    init {
        observe(knotengruen.events, events)
        observe(knotengruen.statuses, statuses)
        observe(knotengruen.debugMessages, debug)
        observe(knotengruen.logs(LogLevel.entries.maxBy { it.level }), logs)
        observe(knotengruen.uncaughtErrors, uncaught)
    }

    private fun <T> observe(flow: Flow<T>, into: Recorder<T>) {
        // UNDISPATCHED: subscribed before this returns, so nothing the runtime does afterwards is missed
        scope.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { into.add(it) } }
    }

    /** Starts a new collector of host channel [channel]. */
    fun collect(channel: String): Collector {
        val collector = Collector(channel)
        val messages = knotengruen.host.channel(channel).messages
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            messages.collect { collector.messages.add(it) }
            collector.completed = true
        }
        collectors.getOrPut(channel) { mutableListOf() } += collector
        return collector
    }

    /** The first collector of [channel]; fails if the scenario never collected it. */
    fun collector(channel: String): Collector =
        collectors[channel]?.firstOrNull() ?: throw AssertionError("nobody collects host channel '$channel'")

    fun stopObserving() = scope.cancel()

    /** WARN and worse log records so far, for failure messages. */
    fun diagnostics(): String = logs.snapshot().filter { it.level.level <= LogLevel.WARN.level }
        .joinToString("\n", "\n-- $name log (WARN and worse):\n") {
            "${it.level} [${it.nodeType ?: "-"}:${it.nodeId ?: "-"}] ${it.message}"
        }
}

/** State of one scenario; created and closed by [Hooks]. */
class World(val tags: Set<String>) : AutoCloseable {
    val clock: Clock = if ("@real-time" in tags) RealClock() else VirtualClock()

    /** Node modules of the runtimes created from now on (the Background step). */
    val modules = mutableListOf<NodeModule>()
    var withHostNodes = false
    val nodeTypes = mutableListOf<NodeType>()
    val configurers = mutableListOf<KnotengruenConfig.() -> Unit>()

    private val handles = linkedMapOf<String, RuntimeHandle>()
    private var currentName = MAIN

    /** Flows of the scenario, deployed by "the runtime is started" (or a setFlows step). */
    var flows: KgArray? = null
    var flowsDeployed = false

    /** Host out channels the scenario does not collect on purpose. */
    val uncollected = mutableSetOf<String>()

    /** Directory for flow storage / userDir of the main runtime, if the scenario uses one. */
    var dir: String? = null

    /** The last outcome of a step that may fail ("it fails with ..."). */
    var failure: Throwable? = null
    var result: Any? = null

    /** The messages the last Then step matched ("both messages", `"error.source.type" is ...`). */
    var matched: List<KgObject> = emptyList()

    /** A copy of the last message the host sent with "the host sends a message". */
    var sent: KgObject? = null

    /** Placeholders (e.g. `<server>`) replaced in flows and step arguments. */
    val placeholders = mutableMapOf<String, String>()

    fun substitute(text: String): String = placeholders.entries.fold(text) { t, (k, v) -> t.replace(k, v) }

    private val cleanups = mutableListOf<() -> Unit>()
    private val tempDirs = mutableListOf<File>()

    val current: RuntimeHandle get() = handles[currentName] ?: create(currentName)
    val knotengruen: Knotengruen get() = current.knotengruen

    fun handle(name: String): RuntimeHandle = handles[name] ?: throw AssertionError("no runtime '$name'")

    fun hasRuntime(name: String = MAIN): Boolean = name in handles

    fun select(name: String) {
        currentName = name
    }

    /** Creates runtime [name] from the scenario configuration plus [extra]. */
    fun create(
        name: String,
        hostNodes: HostNodes? = if (withHostNodes) HostNodes() else null,
        dir: String? = this.dir,
        extra: KnotengruenConfig.() -> Unit = {},
    ): RuntimeHandle {
        check(name !in handles || handles.getValue(name).knotengruen.state.value == Knotengruen.State.CLOSED) {
            "runtime '$name' exists already"
        }
        handles[name]?.stopObserving() // a closed runtime of the same name is replaced
        val knotengruen = Knotengruen {
            dispatcher = this@World.clock.dispatcher
            (this@World.clock as? VirtualClock)?.let { clock = it.wallClock }
            nodes(*modules.toTypedArray())
            if (hostNodes != null) nodes(hostNodes)
            nodeTypes(*this@World.nodeTypes.toTypedArray())
            configurers.forEach { it() }
            extra()
        }
        val handle = RuntimeHandle(name, knotengruen, clock, dir)
        handles[name] = handle
        return handle
    }

    private fun checkConfigurable() = check(MAIN !in handles) {
        "configure the runtime before it is created (a step before this one already used it)"
    }

    /** Adds runtime configuration; fails once the main runtime exists, so late settings cannot be ignored silently. */
    fun configure(block: KnotengruenConfig.() -> Unit) {
        checkConfigurable()
        configurers += block
    }

    fun addNodeType(type: NodeType) {
        checkConfigurable()
        nodeTypes += type
    }

    fun addModule(module: NodeModule) {
        checkConfigurable()
        modules += module
    }

    /** Registers the modules named in the Background step (e.g. "common, function and host"). */
    fun useModules(names: List<String>) {
        names.forEach {
            when (it) {
                "common" -> modules += CommonNodes
                "function" -> modules += FunctionNodes
                "sequence" -> modules += SequenceNodes
                "network" -> modules += NetworkNodes
                "extra" -> modules += ExtraNodes()
                "contrib" -> modules += ContribNodes()
                "host" -> withHostNodes = true
                else -> error("unknown node module '$it'")
            }
        }
    }

    /** Collects every `host out` channel of [flows] that is not collected yet (unless [uncollected]). */
    fun collectHostOutChannels(handle: RuntimeHandle, flows: KgArray) {
        flows.items.filterIsInstance<KgObject>()
            .filter { it["type"] == KgString("host out") }
            .mapNotNull { (it["channel"] as? KgString)?.value }
            .distinct()
            .filter { it !in uncollected && it !in handle.collectors }
            .forEach { handle.collect(it) }
    }

    /** Deploys [flows] (default: the scenario's flows) on the current runtime, collecting its host out channels. */
    fun deploy(flows: KgArray = checkNotNull(this.flows) { "no flows given" }, credentials: KgObject? = null): String {
        val handle = current
        if (withHostNodes) collectHostOutChannels(handle, flows)
        val rev = clock.run { handle.knotengruen.setFlows(flows.deepClone() as KgArray, credentials) }
        flowsDeployed = true
        return rev
    }

    /** Runs [block]; stores its exception in [failure] (and its result in [result]) instead of throwing. */
    fun attempt(block: suspend CoroutineScope.() -> Any?) {
        failure = null
        result = null
        try {
            result = clock.run(block)
        } catch (e: AssertionError) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // a step that timed out (RealClock) must fail, not count as the expected failure
        } catch (e: Exception) {
            failure = e
        }
    }

    /** A new empty directory, deleted after the scenario. */
    fun tempDir(prefix: String = "knotengruen-acceptance-"): String {
        val dir = Files.createTempDirectory(prefix).toFile()
        tempDirs += dir
        return dir.absolutePath
    }

    fun onClose(cleanup: () -> Unit) {
        cleanups += cleanup
    }

    /** Lets the runtime settle so that "nothing (more) arrives" can be asserted. */
    fun settle(duration: Duration = SETTLE) = clock.advance(duration)

    override fun close() {
        val errors = mutableListOf<Throwable>()
        cleanups.asReversed().forEach { runCatching(it).exceptionOrNull()?.let(errors::add) }
        handles.values.forEach { handle ->
            runCatching { clock.run { handle.knotengruen.close() } }
            handle.stopObserving()
        }
        handles.values.forEach {
            val closed = it.knotengruen.state.value == Knotengruen.State.CLOSED
            if (!closed) errors += IllegalStateException("${it.name} not closed")
        }
        clock.close()
        tempDirs.forEach { it.deleteRecursively() }
        errors.firstOrNull()?.let { throw it }
    }

    companion object {
        const val MAIN = "main"
        val SETTLE: Duration = 2.seconds

        /** How long positive expectations may take (virtual time; real-time scenarios scale it, see [RealClock]). */
        val WITHIN: Duration = 5.seconds
    }
}

/** The world of the running scenario (scenarios run one at a time). */
object Scenarios {
    private var current: World? = null

    val world: World get() = checkNotNull(current) { "no scenario is running" }

    fun begin(world: World) {
        current = world
    }

    fun end() {
        val world = current ?: return
        try {
            world.close() // cleanups may still use the world
        } finally {
            current = null
        }
    }
}
