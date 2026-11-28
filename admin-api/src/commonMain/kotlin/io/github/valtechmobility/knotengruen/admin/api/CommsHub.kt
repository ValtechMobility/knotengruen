// detekt: port of Node-RED's comms batching (_queueSend); control flow mirrors the upstream code
@file:Suppress("NestedBlockDepth")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.Events
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgJsonException
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.Subscription
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The editor websocket hub (Node-RED `editor-api/lib/editor/comms.js` + `runtime/lib/api/comms.js`):
 * every published message goes to every connection (subscriptions only replay retained messages), batched per
 * connection into JSON arrays of at most 50 `{topic, data}` entries every 50 ms, with a heartbeat (`hb`) every
 * keep-alive period.
 *
 * All state is owned by one coroutine; [publish] and the event listeners only enqueue, so they are safe to call from
 * any thread.
 */
internal class CommsHub(
    private val scope: CoroutineScope,
    private val keepAlive: Duration,
    /** Messages a connection may have queued before it is given up (ADMIN-1); Node-RED has no bound. */
    private val queueLimit: Int = AdminConfig.DEFAULT_COMMS_QUEUE_LIMIT,
) {
    /** One editor connection; frames to send are read from [queue]. */
    inner class Connection internal constructor() {
        internal val queue = Channel<KgObject?>(queueLimit)

        /**
         * Completed when more than `queueLimit` messages wait for this connection (a stalled or too slow client, or a
         * flow publishing faster than the batching sends); the connection must then be closed.
         */
        val overflowed = CompletableDeferred<Unit>()

        private fun giveUp() {
            queue.cancel()
            overflowed.complete(Unit)
        }

        /**
         * Batches queued messages like Node-RED's `_queueSend`, handing each JSON frame to [send]; ends on disconnect.
         */
        suspend fun pump(send: suspend (String) -> Unit) {
            val stack = ArrayList<KgObject>()
            while (true) {
                val first = queue.receiveCatching()
                if (first.isClosed) return
                first.getOrNull()?.let { stack += it }
                do {
                    delay(BATCH_DELAY)
                    while (true) {
                        val next = queue.tryReceive()
                        if (next.isFailure) break
                        next.getOrNull()?.let { stack += it }
                    }
                    if (stack.size > queueLimit) {
                        giveUp()
                        return
                    }
                    val batch = stack.take(MAX_BATCH)
                    repeat(batch.size) { stack.removeAt(0) }
                    send(KgJson.stringify(KgArray(batch.toMutableList())))
                } while (stack.isNotEmpty())
            }
        }

        fun receive(text: String) {
            val msg = try {
                KgJson.parse(text) as? KgObject
            } catch (_: KgJsonException) {
                null
            } ?: return
            val topic = msg["subscribe"]
            if (msg["auth"].isTruthy()) return // no adminAuth: nothing to authenticate
            if (topic is KgString) commands.trySend { subscribe(this, topic.value) }
            // Other topics (multiplayer) are not supported and ignored.
        }

        internal fun send(topic: String, data: KgValue) {
            // Node-RED only queues messages with truthy data, but always triggers a (possibly empty) send.
            val result = queue.trySend(if (data.isTruthy()) message(topic, data) else null)
            if (result.isFailure && !result.isClosed) giveUp()
        }
    }

    private val commands = Channel<() -> Unit>(Channel.UNLIMITED)
    private val connections = mutableListOf<Connection>()
    private val retained = LinkedHashMap<String, KgValue>()
    private var jobs: List<Job> = emptyList()

    private val startTime = KnotengruenClock.System.nowMillis()

    fun start() {
        jobs = listOf(
            scope.launch { for (command in commands) command() },
            scope.launch {
                while (isActive) {
                    delay(keepAlive)
                    commands.trySend { connections.forEach { it.send("hb", KgNumber(startTime.toDouble())) } }
                }
            }
        )
    }

    fun stop() {
        jobs.forEach { it.cancel() }
    }

    fun connect(): Connection = Connection().also { c -> commands.trySend { connections += c } }

    fun disconnect(connection: Connection) {
        commands.trySend { connections -= connection }
        connection.queue.close()
    }

    /** `RED.comms.publish`. */
    fun publish(topic: String, data: KgValue, retain: Boolean) {
        commands.trySend { doPublish(topic, data, retain) }
    }

    /** Routes Node-RED's editor-facing runtime events from [events] into the hub. */
    fun listen(events: Events): List<Subscription> = listOf(
        events.on("comms") { e ->
            val o = e as? KgObject ?: return@on
            val topic = (o["topic"] as? KgString)?.value ?: return@on
            publish(topic, o["data"], o["retain"].isTruthy())
        },
        events.on("node-status") { e ->
            val o = e as? KgObject ?: return@on
            val id = o["id"].let { (it as? KgString)?.value ?: return@on }
            val status = o["status"]
            commands.trySend { status(id, status) }
        },
        events.on("runtime-event") { e ->
            val o = e as? KgObject ?: return@on
            val id = (o["id"] as? KgString)?.value ?: return@on
            val payload = o["payload"].takeIf { it.isTruthy() } ?: KgObject()
            publish("notification/$id", payload, o["retain"].isTruthy())
        },
        events.on("event-log") { e ->
            val o = e as? KgObject ?: return@on
            val id = (o["id"] as? KgString)?.value ?: return@on
            publish("event-log/$id", o["payload"].takeIf { it.isTruthy() } ?: KgObject(), false)
        }
    )

    private fun doPublish(topic: String, data: KgValue, retain: Boolean) {
        if (retain) retained[topic] = data else retained.remove(topic)
        connections.forEach { it.send(topic, data) }
    }

    private fun status(id: String, status: KgValue) {
        val topic = "status/$id"
        val s = status as? KgObject
        if (!status.isTruthy() || s == null) {
            retained.remove(topic)
        } else if (!s["text"].isTruthy() && !s["fill"].isTruthy() && !s["shape"].isTruthy()) {
            if (retained.containsKey(topic)) doPublish(topic, KgObject(), false)
        } else {
            doPublish(
                topic,
                KgObject().apply {
                    this["text"] = s["text"]
                    this["fill"] = s["fill"]
                    this["shape"] = s["shape"]
                },
                true
            )
        }
    }

    private fun subscribe(connection: Connection, topic: String) {
        val pattern = topicPattern(topic)
        retained.forEach { (t, data) -> if (pattern.matches(t)) connection.send(t, data) }
    }

    companion object {
        private val BATCH_DELAY = 50.milliseconds
        private const val MAX_BATCH = 50
        private val SPECIAL = Regex("([\\[\\]?()\\\\$^*.|])")

        /** Node-RED's subscription pattern: `+` is one level, a trailing `/#` any number of levels. */
        fun topicPattern(topic: String): Regex = Regex(
            "^" + topic.replace(SPECIAL, "\\\\$1").replace("+", "[^/]+").replace(Regex("/#$"), "(/.*)?") + "$"
        )

        private fun message(topic: String, data: KgValue) = KgObject().apply {
            this["topic"] = KgString(topic)
            if (data != KgUndefined) this["data"] = data
        }
    }
}
