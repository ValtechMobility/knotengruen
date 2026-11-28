package io.github.valtechmobility.knotengruen.nodes.host

import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.NodeEnv

/**
 * `host in`: emits the messages the host application sends with `knotengruen.host.channel(channel).send(msg)`.
 * Config: `channel` (required), `name`.
 */
internal class HostInNode internal constructor(env: NodeEnv, private val nodes: HostNodes) : KgNode(env) {
    /** The configured channel name. */
    public val channel: String = config.string("channel") ?: ""

    init {
        nodes.bind(red)
        if (channel.isEmpty()) error(red.t(MISSING_CHANNEL)) else nodes.register(this)
    }

    override suspend fun onClose(removed: Boolean) {
        nodes.unregister(this)
    }

    internal companion object {
        /** Message key (catalog in nodes-host-messages, D48). */
        const val MISSING_CHANNEL = "${HostNodes.SET_ID}:host.errors.no-channel"
    }
}
