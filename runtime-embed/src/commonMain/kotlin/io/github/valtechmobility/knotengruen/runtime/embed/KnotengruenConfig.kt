package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.runtime.EnvSource
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlin.coroutines.EmptyCoroutineContext

@DslMarker
internal annotation class KnotengruenDsl

/**
 * Configuration of a [Knotengruen] runtime, filled in the [Knotengruen] builder block:
 * ```
 * val knotengruen = Knotengruen {
 *     nodes(CommonNodes, FunctionNodes, SequenceNodes)   // node modules are opt-in
 *     nodeTypes(MyCustomNode.type)                       // host-specific node types
 *     userDir = "/data/node-red"
 *     storage = FileFlowStorage("/data/node-red")
 *     logger(LogLevel.WARN) { println(it.message) }
 * }
 * ```
 */
@KnotengruenDsl
public class KnotengruenConfig internal constructor() {
    /**
     * The runtime settings (Node-RED's `settings.js` values) as a JSON object. The typed properties below are
     * shortcuts for common entries; [setting] sets any other one.
     */
    public val settings: KgObject = KgObject()

    /** Sets the setting [name] to [value] (null, Boolean, Number, String, List, Map or [KgValue]). */
    public fun setting(name: String, value: Any?) {
        settings[name] = KgValue.of(value)
    }

    /** `userDir`: base directory of the `localfilesystem` context store (`<userDir>/context`). */
    public var userDir: String?
        get() = (settings["userDir"] as? KgString)?.value
        set(value) = put("userDir", value?.let { KgString(it) })

    /** `contextStorage`: context store configuration, e.g. `{"default": {"module": "localfilesystem"}}`. */
    public var contextStorage: KgObject?
        get() = settings["contextStorage"] as? KgObject
        set(value) = put("contextStorage", value)

    /** `functionGlobalContext`: initial values of the global context. */
    public var functionGlobalContext: KgObject?
        get() = settings["functionGlobalContext"] as? KgObject
        set(value) = put("functionGlobalContext", value)

    /**
     * `nodeMessageBufferMaxLength`: max. messages a node buffers; 0 = unlimited. Like Node-RED it applies to sort,
     * batch, delay and switch (sequence rules or "recreate message sequences") only: join (its limit covers only the
     * unsupported reduce mode) and split stream mode do not enforce it.
     */
    public var nodeMessageBufferMaxLength: Int? by intSetting("nodeMessageBufferMaxLength")

    /**
     * `nodeCloseTimeout`: milliseconds a node may take to close (default 15000). Like Node-RED (`|| 15000` and Node's
     * `setTimeout`): 0 or unset means 15000, negative values mean 1 ms, so close handlers always run.
     */
    public var nodeCloseTimeout: Int? by intSetting("nodeCloseTimeout")

    /** `debugMaxLength`: truncation length of debug sidebar messages (default 1000). */
    public var debugMaxLength: Int? by intSetting("debugMaxLength")

    /** Environment variables for `$(ENV)`/`env` typed inputs (Node.js `process.env`); none by default. */
    public var env: EnvSource = EnvSource.Empty

    /** Optional flow persistence; [Knotengruen.start] loads the flows from it and every deploy saves them. */
    public var storage: FlowStorage? = null

    /**
     * The dispatcher the flows run on (default `Dispatchers.Default`). `Knotengruen` always wraps it with
     * `limitedParallelism(1)`, so any dispatcher is safe: flows never run on two threads at once (DECISIONS D8), and
     * the runtime does not use other dispatchers except where documented in docs/user/embedding.md ("Threading"). Pass
     * e.g. an app-wide background dispatcher to share its threads, or a `StandardTestDispatcher` for virtual time in
     * tests.
     *
     * The dispatcher must dispatch: `Dispatchers.Unconfined` and other dispatchers that never dispatch (e.g.
     * kotlinx-coroutines-test's `UnconfinedTestDispatcher`) are rejected here with an [IllegalArgumentException]
     * (they cannot be limited to one thread). Every `MainCoroutineDispatcher` is accepted (`Main.immediate` dispatches
     * when not on the main thread) — also a test main dispatcher installed with
     * `Dispatchers.setMain(UnconfinedTestDispatcher())`, which then fails later: in tests use
     * `setMain(StandardTestDispatcher())` with `Dispatchers.Main`.
     */
    public var dispatcher: CoroutineDispatcher? = null
        set(value) {
            require(value == null || dispatches(value)) {
                "KnotengruenConfig.dispatcher: $value is not supported: Dispatchers.Unconfined and other dispatchers " +
                    "that never dispatch (e.g. UnconfinedTestDispatcher) cannot run flows on one thread; use e.g. " +
                    "Dispatchers.Default or, in tests, a StandardTestDispatcher"
            }
            field = value
        }

    /**
     * The runtime's wall clock (Node-RED's `Date.now()`, default the system clock): typed input `date`, inject
     * crontab schedules, debug timestamps and status throttling, `datetime_switch`, the `throttle` time mode, cookie
     * expiry in http request, [LogEvent.timestamp]. Timers (`delay`, intervals, timeouts) run on [dispatcher]; for
     * tests in virtual time pass a `StandardTestDispatcher` and a clock that follows its scheduler, e.g.
     * `KnotengruenClock { start + scheduler.currentTime }`, so both move together (docs/user/embedding.md "Time").
     */
    public var clock: KnotengruenClock = KnotengruenClock.System

    internal val modules = mutableListOf<NodeModule>()
    internal val extraTypes = mutableListOf<NodeType>()
    internal val loggers = mutableListOf<Pair<LogLevel, (LogEvent) -> Unit>>()

    /** Registers the node types of [modules] (e.g. `CommonNodes`, `FunctionNodes`, a `HostNodes()` bridge). */
    public fun nodes(vararg modules: NodeModule) {
        this.modules += modules
    }

    /**
     * Registers host-specific node [types] (DECISIONS D17b); a type registered later replaces one with the same name.
     */
    public fun nodeTypes(vararg types: NodeType) {
        extraTypes += types
    }

    /**
     * Adds a log handler for records up to [level] (Node-RED order: FATAL < ERROR < WARN < INFO < DEBUG < TRACE <
     * AUDIT < METRIC). It is called synchronously on the runtime dispatcher, also for records written before anyone
     * collects [Knotengruen.logs] — it must not block. An exception it throws is caught: the node or timer that logged,
     * the other loggers and the observability flows are unaffected; the first failure of each logger is reported as a
     * WARN record on [Knotengruen.logs].
     */
    public fun logger(level: LogLevel = LogLevel.INFO, handler: (LogEvent) -> Unit) {
        loggers += level to handler
    }

    /**
     * Whether [dispatcher] dispatches. `isDispatchNeeded` is false for `Dispatchers.Unconfined` and unconfined test
     * dispatchers; an immediate main dispatcher returns false only while on the main thread, so it is accepted.
     */
    private fun dispatches(dispatcher: CoroutineDispatcher): Boolean =
        dispatcher is MainCoroutineDispatcher || dispatcher.isDispatchNeeded(EmptyCoroutineContext)

    private fun put(name: String, value: KgValue?) {
        if (value == null || value == KgUndefined) settings.remove(name) else settings[name] = value
    }

    private fun intSetting(name: String) = object : kotlin.properties.ReadWriteProperty<Any?, Int?> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): Int? =
            (settings[name] as? KgNumber)?.value?.toInt()

        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Int?) =
            put(name, value?.let { KgNumber(it.toDouble()) })
    }
}
