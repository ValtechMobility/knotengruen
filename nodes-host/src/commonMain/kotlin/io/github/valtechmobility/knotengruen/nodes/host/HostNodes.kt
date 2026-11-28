package io.github.valtechmobility.knotengruen.nodes.host

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KnotengruenBuild
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Red
import io.github.valtechmobility.knotengruen.nodes.host.messages.HostMessages
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.RuntimeClosedListener
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile

/**
 * The bridge nodes `host in` and `host out` (DECISIONS D17a), which connect flows with the host application through
 * named channels — see [host]. Register **one instance per [Knotengruen]**:
 * ```
 * val knotengruen = Knotengruen { nodes(CommonNodes, HostNodes()) }
 * knotengruen.host.channel("commands").send(msg)              // → every `host in` node with channel "commands"
 * knotengruen.host.channel("events").messages.collect { … }   // ← every message reaching a `host out` node "events"
 * ```
 *
 * Backpressure of [HostChannel.messages]: every collector has its own buffer of [bufferCapacity] messages. When it
 * is full, [onBufferOverflow] decides: [BufferOverflow.DROP_OLDEST] (default) or [BufferOverflow.DROP_LATEST] drop a
 * message and the `host out` node logs a warning (on the first drop and then every 100th); with
 * [BufferOverflow.SUSPEND] the `host out` node waits for buffer space before it calls `done()` — messages then queue
 * up inside the runtime instead. Messages reaching a `host out` node while nobody collects its channel are dropped
 * with a warning (once until a collector appears).
 *
 * Closing the owning [Knotengruen] releases the instance: collectors of its channels complete, and the instance may
 * then be registered with a new [Knotengruen] (e.g. a DI singleton reused for a recreated runtime).
 */
public class HostNodes(
    public val bufferCapacity: Int = 64,
    public val onBufferOverflow: BufferOverflow = BufferOverflow.DROP_OLDEST,
) : NodeModule,
    RuntimeClosedListener {
    init {
        require(bufferCapacity >= 1) { "bufferCapacity must be at least 1" }
    }

    override val types: List<NodeType> = listOf(
        NodeType(HOST_IN, SET_ID) { HostInNode(it, this) },
        NodeType(HOST_OUT, SET_ID) { HostOutNode(it, this) }
    )

    /** The catalog of the warnings and errors (nodes-host-messages, D48); a getter, see [NodeModule.messages]. */
    override val messages: List<MessageCatalog> get() = HostMessages.catalogs

    private val owner = MutableStateFlow<Red?>(null)

    /** `host in` nodes by channel; only touched on the runtime dispatcher. */
    private val inNodes = mutableMapOf<String, MutableList<HostInNode>>()

    /** Collectors by channel; updated atomically from any thread. */
    private val subscribers = MutableStateFlow<Map<String, List<Subscriber>>>(emptyMap())

    internal class Subscriber(capacity: Int) {
        @Volatile
        var closing = false

        /**
         * Messages dropped because of overflow; only touched on the runtime dispatcher (where messages are offered).
         * The drop policies are implemented there on a SUSPEND channel (see HostOutNode), so a collector's cancelled
         * receive is never counted as an overflow drop (EMB-9).
         */
        var dropped = 0L

        val channel = Channel<KgObject>(capacity)
    }

    internal fun bind(red: Red) {
        check(owner.compareAndSet(null, red) || owner.value === red) {
            "a HostNodes instance can only be registered with one Knotengruen; create one HostNodes() per Knotengruen"
        }
    }

    internal fun register(node: HostInNode) {
        inNodes.getOrPut(node.channel) { mutableListOf() } += node
    }

    internal fun unregister(node: HostInNode) {
        inNodes[node.channel]?.let { list ->
            list.remove(node)
            if (list.isEmpty()) inNodes.remove(node.channel)
        }
    }

    /** Sends [msg] from every `host in` node of [channel] (runtime dispatcher); returns their number. */
    internal fun deliver(channel: String, msg: KgObject): Int {
        val nodes = inNodes[channel]?.toList() ?: return 0
        nodes.forEachIndexed { i, node -> node.send(if (i == 0) msg else KgUtil.cloneMessage(msg)) }
        return nodes.size
    }

    /** Releases this instance when its owner runtime closes: collectors complete, a new runtime may bind it. */
    override fun onRuntimeClosed(red: Red) {
        if (owner.value !== red) return
        val released = subscribers.getAndUpdateCompat()
        released.values.flatten().forEach { subscriber ->
            subscriber.closing = true
            subscriber.channel.close() // the collector drains what is buffered and completes
        }
        inNodes.clear()
        owner.compareAndSet(red, null)
    }

    private fun MutableStateFlow<Map<String, List<Subscriber>>>.getAndUpdateCompat(): Map<String, List<Subscriber>> {
        while (true) {
            val current = value
            if (compareAndSet(current, emptyMap())) return current
        }
    }

    internal fun subscribersOf(channel: String): List<Subscriber> = subscribers.value[channel].orEmpty()

    internal fun subscribe(channel: String): Subscriber {
        val subscriber = Subscriber(bufferCapacity)
        subscribers.update { it + (channel to (it[channel].orEmpty() + subscriber)) }
        return subscriber
    }

    internal fun unsubscribe(channel: String, subscriber: Subscriber) {
        subscriber.closing = true
        subscribers.update { map ->
            val rest = map[channel].orEmpty() - subscriber
            if (rest.isEmpty()) map - channel else map + (channel to rest)
        }
        subscriber.channel.cancel()
    }

    /**
     * Names of the node set; its editor side (node definitions, help, editor catalog) is `HostNodeSet` in the
     * nodes-host-editor module (D48), served by admin hosts when the types are registered.
     */
    public companion object {
        /** Module name, as the editor sees it. */
        public const val MODULE: String = "knotengruen-host"

        /** Node set name within [MODULE]. */
        public const val SET: String = "host"

        /** Node set id (`NodeType.nodeSet` of both types; i18n namespace of the catalogs). */
        public const val SET_ID: String = "$MODULE/$SET"

        /** Version reported for the module: the Knotengruen version. */
        public const val VERSION: String = KnotengruenBuild.VERSION

        /** Type name of the input bridge node. */
        public const val HOST_IN: String = "host in"

        /** Type name of the output bridge node. */
        public const val HOST_OUT: String = "host out"

        /** Node types of the set. */
        public val TYPES: List<String> = listOf(HOST_IN, HOST_OUT)
    }
}

/**
 * The host bridge of this runtime: channels to and from `host in` / `host out` nodes.
 * @throws IllegalStateException if no [HostNodes] instance or more than one was registered with
 * `KnotengruenConfig.nodes`,   or if the [HostNodes] instance belongs to another runtime that is still open.
 */
public val Knotengruen.host: HostBridge
    get() {
        val all = nodeModules.filterIsInstance<HostNodes>().distinct()
        check(all.size <= 1) { "register only one HostNodes instance per Knotengruen (found ${all.size})" }
        val nodes = all.firstOrNull()
            ?: throw IllegalStateException("host bridge not registered: use Knotengruen { nodes(HostNodes()) }")
        if (state.value != Knotengruen.State.CLOSED) nodes.bind(advanced.red)
        return HostBridge(this, nodes)
    }

/** Channels between a [Knotengruen] runtime and its host application; obtained via [host]. */
public class HostBridge internal constructor(private val knotengruen: Knotengruen, private val nodes: HostNodes) {
    /** The channel [name], as configured in `host in` / `host out` nodes. */
    public fun channel(name: String): HostChannel = HostChannel(name, knotengruen, nodes)
}
