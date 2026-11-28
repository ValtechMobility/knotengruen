package io.github.valtechmobility.knotengruen.host.node.runtime

import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.runtime.embed.LogEvent
import io.github.valtechmobility.knotengruen.runtime.embed.NodeStatusUpdate
import io.github.valtechmobility.knotengruen.runtime.embed.RuntimeEvent
import io.github.valtechmobility.knotengruen.runtime.embed.UncaughtError
import kotlin.coroutines.cancellation.CancellationException

/** Plain JS objects for the facade's events and errors (shapes are declared in the package's `.d.ts`). */
internal object JsEvents {
    fun status(update: NodeStatusUpdate): dynamic = obj(
        "nodeId" to update.nodeId,
        "status" to obj("fill" to update.status.fill, "shape" to update.status.shape, "text" to update.status.text)
    )

    fun log(event: LogEvent): dynamic = obj(
        "level" to event.level.name.lowercase(),
        "message" to event.message,
        "nodeId" to event.nodeId,
        "nodeType" to event.nodeType,
        "nodeName" to event.nodeName,
        "flowId" to event.flowId,
        "timestamp" to event.timestamp.toDouble(),
        "error" to event.cause?.let { error(it) }
    )

    fun uncaughtError(error: UncaughtError): dynamic = obj(
        "nodeId" to error.nodeId,
        "nodeType" to error.nodeType,
        "nodeName" to error.nodeName,
        "flowId" to error.flowId,
        "message" to error.message,
        "msg" to error.msg?.let { JsValues.toJs(it) }
    )

    fun runtime(event: RuntimeEvent): dynamic = when (event) {
        RuntimeEvent.FlowsStarted -> obj("type" to "flows-started")
        RuntimeEvent.FlowsStopped -> obj("type" to "flows-stopped")
        is RuntimeEvent.Deployed -> obj("type" to "deployed", "revision" to event.revision)
        is RuntimeEvent.MissingTypes -> obj("type" to "missing-types", "types" to event.types.toTypedArray())
    }

    /**
     * A JS `Error` for [t] with a `code`: `MISSING_TYPES` (plus `types`), `INVALID_ARGUMENT`, `INVALID_STATE`,
     * `UNSUPPORTED`, `CANCELLED` or `RUNTIME_ERROR`. The Kotlin exception is kept as `cause`.
     */
    fun error(t: Throwable): dynamic {
        val message = t.message ?: t.toString()
        val e: dynamic = js("new Error(message)")
        e.code = when (t) {
            is MissingTypesException -> "MISSING_TYPES"
            is IllegalArgumentException -> "INVALID_ARGUMENT"
            is IllegalStateException -> "INVALID_STATE"
            is UnsupportedFeatureException -> "UNSUPPORTED"
            is CancellationException -> "CANCELLED"
            else -> "RUNTIME_ERROR"
        }
        if (t is MissingTypesException) e.types = t.types.toTypedArray()
        e.cause = t
        return e
    }

    /** A plain object with the non-null [entries]. */
    private fun obj(vararg entries: Pair<String, Any?>): dynamic {
        val o: dynamic = js("({})")
        entries.forEach { (k, v) -> if (v != null) o[k] = v }
        return o
    }
}
