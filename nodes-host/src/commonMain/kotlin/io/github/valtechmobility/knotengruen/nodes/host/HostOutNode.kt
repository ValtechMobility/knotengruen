package io.github.valtechmobility.knotengruen.nodes.host

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.ClosedSendChannelException

/**
 * `host out`: hands every received message to the collectors of `knotengruen.host.channel(channel).messages`, then
 * calls `done()`. See [HostNodes] for buffering and overflow. Config: `channel` (required), `name`.
 */
internal class HostOutNode internal constructor(env: NodeEnv, private val nodes: HostNodes) : KgNode(env) {
    /** The configured channel name. */
    public val channel: String = config.string("channel") ?: ""
    private var warnedNoCollector = false

    init {
        nodes.bind(red)
        if (channel.isEmpty()) error(red.t(HostInNode.MISSING_CHANNEL))
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val subscribers = nodes.subscribersOf(channel)
        if (subscribers.isEmpty()) {
            if (!warnedNoCollector) warn(red.t(NO_COLLECTOR, mapOf("channel" to channel)))
            warnedNoCollector = true
            done()
            return
        }
        warnedNoCollector = false
        subscribers.forEachIndexed { i, subscriber ->
            val m = if (i == 0) msg else KgUtil.cloneMessage(msg) as KgObject
            if (nodes.onBufferOverflow == BufferOverflow.SUSPEND) {
                try {
                    subscriber.channel.send(m)
                } catch (_: ClosedSendChannelException) {
                    // the collector stopped meanwhile
                } catch (_: kotlinx.coroutines.CancellationException) {
                    if (!subscriber.closing) throw kotlinx.coroutines.CancellationException("host out closed")
                }
            } else {
                val before = subscriber.dropped
                offer(subscriber, m)
                val dropped = subscriber.dropped
                if (dropped > before && (before == 0L || dropped / WARN_EVERY > before / WARN_EVERY)) {
                    val params = mapOf(
                        "channel" to channel,
                        "dropped" to dropped,
                        "capacity" to nodes.bufferCapacity,
                        "overflow" to nodes.onBufferOverflow
                    )
                    warn(red.t(TOO_SLOW, params))
                }
            }
        }
        done()
    }

    /** Drop policies on the subscriber's SUSPEND channel, on the runtime dispatcher only (EMB-9). */
    private fun offer(subscriber: HostNodes.Subscriber, m: KgObject) {
        val channel = subscriber.channel
        val result = channel.trySend(m)
        if (result.isSuccess || result.isClosed) return
        if (nodes.onBufferOverflow == BufferOverflow.DROP_OLDEST) {
            // the collector may take the head meanwhile: then nothing had to be dropped
            if (channel.tryReceive().isSuccess) subscriber.dropped++
            val retry = channel.trySend(m)
            if (retry.isFailure && !retry.isClosed) subscriber.dropped++
        } else {
            subscriber.dropped++ // DROP_LATEST: buffer full
        }
    }
}

private const val WARN_EVERY = 100L

// message keys (catalog in nodes-host-messages, D48)
private const val NO_COLLECTOR = "${HostNodes.SET_ID}:host.errors.no-collector"
private const val TOO_SLOW = "${HostNodes.SET_ID}:host.errors.collector-too-slow"
