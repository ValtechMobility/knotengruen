package io.github.valtechmobility.knotengruen.nodes.host

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A named channel between the host application and the flows. Obtain it with `knotengruen.host.channel(name)`.
 * Both directions may be used from any thread or dispatcher.
 */
public class HostChannel internal constructor(
    /** The channel name configured in the nodes. */
    public val name: String,
    private val knotengruen: Knotengruen,
    private val nodes: HostNodes,
) {
    /**
     * Injects [msg] into the flows: every running `host in` node of this channel sends it (the first one the given
     * object, the others a clone, like Node-RED's `send` to several wires). The message is handed over — do not
     * modify it afterwards. A missing `_msgid` is added by the runtime.
     *
     * During a deploy, `start()` or `stop()` the call waits until that has finished and then reaches the `host in`
     * nodes running afterwards, so no message is lost to half-stopped flows. Do not call it from a node's `onClose`
     * (a deploy waits for that: deadlock until `nodeCloseTimeout`).
     * @return the number of `host in` nodes that sent the message (0 if none is running).
     * @throws IllegalStateException if the runtime has been closed.
     */
    public suspend fun send(msg: KgObject): Int =
        knotengruen.advanced.withRuntimeSerialized { nodes.deliver(name, msg) }

    /**
     * The messages reaching `host out` nodes of this channel while this flow is collected (hot; each collector gets
     * every message, the first collector the original object, others clones). Buffering and overflow follow
     * [HostNodes.bufferCapacity] and [HostNodes.onBufferOverflow]. The flow completes when the runtime is closed
     * (immediately if it already is).
     */
    public val messages: Flow<KgObject> = flow {
        val subscriber = nodes.subscribe(name)
        try {
            // checked after subscribing: a close after this point completes the subscriber (HostNodes.onRuntimeClosed)
            if (knotengruen.state.value == Knotengruen.State.CLOSED) return@flow
            for (msg in subscriber.channel) emit(msg)
        } finally {
            nodes.unsubscribe(name, subscriber)
        }
    }
}
