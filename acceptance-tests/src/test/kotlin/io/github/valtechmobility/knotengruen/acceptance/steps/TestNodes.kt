package io.github.valtechmobility.knotengruen.acceptance.steps

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration

// Host node types (DECISIONS D17b) the scenarios register with `nodeTypes(...)`; each one does exactly what its
// scenario step says.

/** A node that sets `msg.payload` to [value] and sends the message. */
fun constantNodeType(type: String, value: KgValue) = NodeType(type, "acceptance/$type") { env ->
    object : KgNode(env) {
        override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
            msg["payload"] = value
            send(msg)
            done()
        }
    }
}

/** A node that calls `done(error)` for every message. */
fun failingNodeType(type: String, error: String) = NodeType(type, "acceptance/$type") { env ->
    object : KgNode(env) {
        override suspend fun onInput(msg: KgObject, send: Send, done: Done) = done(error)
    }
}

/** A node that sets [status] for every message. */
fun statusNodeType(type: String, status: NodeStatus) = NodeType(type, "acceptance/$type") { env ->
    object : KgNode(env) {
        override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
            status(status)
            done()
        }
    }
}

/** Counts constructions ("starts") and `onClose` calls per node id. */
class LifecycleCounter {
    val starts = ConcurrentHashMap<String, AtomicInteger>()
    val closes = ConcurrentHashMap<String, AtomicInteger>()

    fun starts(id: String) = starts[id]?.get() ?: 0

    fun closes(id: String) = closes[id]?.get() ?: 0

    fun nodeType(type: String) = NodeType(type, "acceptance/$type") { env ->
        object : KgNode(env) {
            init {
                starts.getOrPut(id) { AtomicInteger() }.incrementAndGet()
            }

            override suspend fun onClose(removed: Boolean) {
                closes.getOrPut(id) { AtomicInteger() }.incrementAndGet()
            }
        }
    }
}

/** A node whose `onClose` takes [duration] (in the runtime's time); [closing] completes when a close begins. */
class SlowClose(private val duration: Duration?) {
    val closing = CompletableDeferred<Unit>()
    val ticks = AtomicInteger()

    /** With [duration] null, `onClose` never finishes and the node ticks every second until it is cancelled. */
    fun nodeType(type: String) = NodeType(type, "acceptance/$type") { env ->
        object : KgNode(env) {
            init {
                if (duration == null) {
                    nodeScope.launch {
                        while (true) {
                            delay(TICK_MS)
                            ticks.incrementAndGet()
                        }
                    }
                }
            }

            override suspend fun onClose(removed: Boolean) {
                closing.complete(Unit)
                if (duration == null) awaitCancellation() else delay(duration)
            }
        }
    }

    private companion object {
        const val TICK_MS = 1_000L
    }
}

/** A host service passed to node constructors by the node type's factory (host-side DI, D34). */
fun interface SignalService {
    fun read(signal: String): Double
}

fun vehicleSignalType(service: SignalService) = NodeType("vehicle signal", "acceptance/vehicle") { env ->
    object : KgNode(env) {
        private val signal = config.string("signal") ?: ""

        override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
            msg["payload"] = KgNumber(service.read(signal))
            send(msg)
            done()
        }
    }
}

/** A config node with a `url` property and a `token` credential. */
class AssetServerNode(env: NodeEnv) : KgNode(env) {
    val url = config.string("url") ?: ""
    val token = config.credentials["token"].toJsString()

    companion object {
        fun type(name: String, credential: String) =
            NodeType(name, "acceptance/assets", credentials = mapOf(credential to CredentialDef("password"))) {
                AssetServerNode(it)
            }
    }
}

/** Looks up its `server` config node with `red.getNode` and sends `{url, token}`. */
fun assetNodeType(type: String, property: String) = NodeType(type, "acceptance/assets") { env ->
    object : KgNode(env) {
        private val server = config.string(property)?.let { red.getNode(it) as? AssetServerNode }

        override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
            val s = server ?: return done("missing asset-server config")
            msg["payload"] = KgObject().also {
                it["url"] = KgString(s.url)
                it["token"] = KgString(s.token)
            }
            send(msg)
            done()
        }
    }
}

/** Sends its credential [credential] as `msg.payload`. */
fun credentialEchoType(type: String, credential: String) =
    NodeType(type, "acceptance/$type", credentials = mapOf(credential to CredentialDef("password"))) { env ->
        object : KgNode(env) {
            override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                msg["payload"] = config.credentials[credential]
                send(msg)
                done()
            }
        }
    }
