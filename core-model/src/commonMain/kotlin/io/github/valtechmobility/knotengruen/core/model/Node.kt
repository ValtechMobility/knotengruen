// detekt: Node-RED's numeric log levels; numbers and control flow mirror the upstream code
@file:Suppress("MagicNumber")

package io.github.valtechmobility.knotengruen.core.model

import kotlinx.coroutines.CoroutineScope

/**
 * Base class of every node implementation, mirroring Node-RED's `Node`
 * (see docs/project/node-red-runtime-reference.md §2).
 *
 * Threading: the runtime invokes all node callbacks on a single-threaded dispatcher (like the Node.js event loop),
 * so implementations need no synchronisation. Each delivered message runs in its own coroutine; suspending in
 * [onInput] does not block delivery of further messages.
 */
public abstract class KgNode(protected val env: NodeEnv) {
    public val config: NodeConfig get() = env.config
    public val id: String get() = config.id
    public val type: String get() = config.type
    public val z: String? get() = config.z
    public val g: String? get() = config.g
    public val name: String? get() = config.name
    public val red: Red get() = env.red

    /**
     * Node-RED's `node.name` as the runtime reports it: `source.name` of `msg.status`, `msg.error` and
     * `msg.complete`, and the `NR_NODE_NAME` env var (Knotengruen extension). Default like Node-RED's base
     * `Node`: the configured `name` if it is truthy, else undefined. Node types whose Node-RED constructor assigns
     * `this.name = n.name` (debug, delay, template, http proxy) override it with `config["name"]`, so an empty name
     * stays `""`.
     * Must not depend on state initialised by the subclass: the runtime may read it while the node is constructed.
     */
    public open val nodeName: KgValue get() = config["name"].takeIf { it.isTruthy() } ?: KgUndefined

    /**
     * Handles an input message (Node-RED `on("input", (msg, send, done) => …)`).
     * Call [done] exactly once when finished (with an error to route it to catch nodes instead of complete nodes).
     * Nodes that are legacy 1-arg handlers in Node-RED (switch, rbe) must not call [done], to stay faithful.
     * A thrown exception is reported like `node.error(err, msg)`.
     */
    public open suspend fun onInput(msg: KgObject, send: Send, done: Done) {}

    /** Called when the node is stopped; [removed] is true if the node was deleted/disabled by the deploy. */
    public open suspend fun onClose(removed: Boolean) {}

    /**
     * Sends messages (Node-RED `node.send`). [output] is a message object, or an array with one entry per port where
     * each entry is a message, an array of messages, or null/undefined.
     */
    public fun send(output: KgValue): Unit = env.send(output)

    public fun status(status: NodeStatus): Unit = env.status(status)

    /** Reports an error; with [msg] it is routed to catch nodes (Node-RED `node.error(err, msg)`). */
    public fun error(error: Any, msg: KgObject? = null): Unit = env.error(error, msg)
    public fun warn(message: Any): Unit = env.log(LogLevel.WARN, message)
    public fun log(message: Any): Unit = env.log(LogLevel.INFO, message)
    public fun debug(message: Any): Unit = env.log(LogLevel.DEBUG, message)
    public fun trace(message: Any): Unit = env.log(LogLevel.TRACE, message)

    /** Node, flow and global context (Node-RED `node.context()`). */
    public val context: NodeContext get() = env.context

    /** Feeds a message into this node as if it arrived on its input (Node-RED `node.receive`). */
    public fun receive(msg: KgObject = KgObject()): Unit = env.receive(msg)

    /**
     * Scope for coroutines owned by this node (timers, delayed sends — Node-RED `setTimeout`/`setInterval`).
     * Runs on the runtime dispatcher and is cancelled after [onClose] has completed.
     */
    protected val nodeScope: CoroutineScope get() = env.nodeScope

    /** Why this instance was created, see [NodeEnv.configChange] (Knotengruen extension). */
    protected val configChange: ConfigChange get() = env.configChange

    /**
     * For nodes that persist state together with [NodeConfig.diffedProperties]: whether state stored by
     * an earlier instance still applies. Not if Node-RED would have created this instance with a changed
     * configuration ([ConfigChange.CHANGED]); otherwise only if [storedConfig] equals this configuration — this also
     * catches state an edited instance never got to reset (it was stopped before its first use).
     */
    protected fun keepsStoredState(storedConfig: KgValue): Boolean =
        configChange != ConfigChange.CHANGED && config.sameDiffedProperties(storedConfig)
}

/**
 * Knotengruen extension (not in Node-RED): whether a node instance was created with a configuration that
 * changed since the node last ran, as Node-RED's deploy diff (`diffConfigs`) sees it. Node-RED nodes keep state only in
 * memory and lose it on every restart; nodes that persist state use this to forget it exactly when Node-RED would
 * have created them with a changed configuration.
 */
public enum class ConfigChange {
    /** A deploy since the node last ran counted it as added or changed (or changed its tab's or the global env). */
    CHANGED,

    /** Same configuration as when it last ran: full deploy, flow restart, runtime stop/start, moved or rewired. */
    UNCHANGED,

    /** No previous configuration to compare with: the first flows this runtime got (e.g. loaded from storage). */
    UNKNOWN,
}

/** The `send` argument of an input handler; same semantics as [KgNode.send]. */
public fun interface Send {
    public operator fun invoke(output: KgValue)
}

/** The `done` argument of an input handler. */
public fun interface Done {
    public operator fun invoke(error: Any?)
}

public operator fun Done.invoke(): Unit = invoke(null)

/** Node status shown in the editor; [Clear] removes it. */
public data class NodeStatus(val fill: String? = null, val shape: String? = null, val text: String? = null) {
    public companion object {
        public val Clear: NodeStatus = NodeStatus()
    }
}

public enum class LogLevel(public val level: Int) {
    FATAL(
        10
    ),
    ERROR(20),
    WARN(30),
    INFO(40),
    DEBUG(50),
    TRACE(60),
    AUDIT(98),
    METRIC(99),
}

/** The per-node handle the runtime provides to a node instance. Implemented by core-runtime (and testkit fakes). */
public interface NodeEnv {
    public val config: NodeConfig
    public val red: Red
    public val context: NodeContext
    public fun send(output: KgValue)
    public fun status(status: NodeStatus)
    public fun error(error: Any, msg: KgObject?)
    public fun log(level: LogLevel, message: Any)
    public fun receive(msg: KgObject)

    /** Env-var lookup through group → flow → subflow → global chain (Node-RED `getSetting`). */
    public fun getSetting(name: String): KgValue

    /** Scope for node-owned coroutines, see [KgNode.nodeScope]. Added after the API freeze. */
    public val nodeScope: CoroutineScope get() = throw UnsupportedOperationException("nodeScope")

    /** See [ConfigChange] (default [ConfigChange.UNKNOWN] for other implementations). */
    public val configChange: ConfigChange get() = ConfigChange.UNKNOWN
}
