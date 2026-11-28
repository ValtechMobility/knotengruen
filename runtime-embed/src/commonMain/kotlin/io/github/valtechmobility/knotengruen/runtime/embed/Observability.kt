package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeStatus

/** Lifecycle and deploy notifications of a [Knotengruen] runtime (see [Knotengruen.events]). */
public sealed interface RuntimeEvent {
    /** All flows have been started (after [Knotengruen.start] and after every deploy of running flows). */
    public data object FlowsStarted : RuntimeEvent

    /**
     * All flows have been stopped (after [Knotengruen.stop] and before every deploy of running flows restarts them).
     */
    public data object FlowsStopped : RuntimeEvent

    /** A flow configuration with [revision] has been deployed (Node-RED's `runtime-deploy` notification). */
    public data class Deployed(val revision: String) : RuntimeEvent

    /** Flows were rejected because they use node [types] that are not registered. */
    public data class MissingTypes(val types: List<String>) : RuntimeEvent
}

/** A node status change (`node.status(...)`); [status] is [NodeStatus.Clear] when the status was cleared. */
public data class NodeStatusUpdate(val nodeId: String, val status: NodeStatus)

/**
 * A runtime log record. [message] is the text Node-RED would log; [cause] is set when a node logged an exception.
 * Node fields are null for runtime messages. [timestamp] is in epoch milliseconds.
 */
public data class LogEvent(
    val level: LogLevel,
    val message: String,
    val nodeId: String? = null,
    val nodeType: String? = null,
    val nodeName: String? = null,
    /** The tab (flow) or subflow instance of the node. */
    val flowId: String? = null,
    val cause: Throwable? = null,
    val timestamp: Long = 0,
)

/**
 * An ERROR log record that names a node (see [Knotengruen.uncaughtErrors]): mostly an error reported by a node that no
 * catch node handled (Node-RED logs these at error level), but also node constructor, subflow-instance start and flow
 * start errors ([nodeId] = flow id). [msg] is the message the node was handling, if it passed one
 * (`node.error(err, msg)`); [cause] is set if the error is an exception.
 */
public data class UncaughtError(
    val nodeId: String,
    val nodeType: String?,
    val nodeName: String?,
    val flowId: String?,
    val message: String,
    val msg: KgObject?,
    val cause: Throwable?,
)

/** The deployed flow configuration (without credentials) and its Node-RED revision (`rev`). */
public class DeployedFlows(public val flows: KgArray, public val revision: String)
