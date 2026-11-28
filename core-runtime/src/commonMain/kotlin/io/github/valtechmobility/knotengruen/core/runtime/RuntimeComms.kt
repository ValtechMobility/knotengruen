package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.Comms
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.Subscription
import io.github.valtechmobility.knotengruen.core.model.isTruthy

/**
 * A message published to editor connections. [retain] is the publisher's retain flag (a retained message replaces
 * the previous one of its topic and is replayed to new subscribers; a non-retained one clears it), added in task 031
 * so admin hosts can mirror the retained state.
 */
public data class CommsMessage(val topic: String, val data: KgValue, val retain: Boolean = false)

/**
 * In-memory editor publisher, port of `runtime/lib/api/comms.js`: keeps retained messages and forwards
 * `node-status` (as `status/<id>`) and `runtime-event` (as `notification/<id>`) events. The admin API
 * [subscribe]s a listener per websocket connection and replays [retained] on connect.
 */
public class RuntimeComms(events: EventBus) : Comms {
    private val retainedMessages = LinkedHashMap<String, KgValue>()
    private val subscribers = mutableListOf<(CommsMessage) -> Unit>()

    init {
        events.on("node-status") { handleStatus(it as KgObject) }
        events.on("runtime-event") { e ->
            e as KgObject
            val payload = e["payload"].takeIf { it.isTruthy() } ?: KgObject()
            publish("notification/" + (e["id"] as KgString).value, payload, e["retain"].isTruthy())
        }
    }

    override fun publish(topic: String, data: KgValue, retain: Boolean) {
        if (retain) retainedMessages[topic] = data else retainedMessages.remove(topic)
        val message = CommsMessage(topic, data, retain)
        subscribers.toList().forEach { it(message) }
    }

    /** Registers a connection listener. */
    public fun subscribe(listener: (CommsMessage) -> Unit): Subscription {
        subscribers += listener
        return Subscription { subscribers -= listener }
    }

    /** Currently retained messages in publish order. */
    public fun retained(): List<CommsMessage> = retainedMessages.map { CommsMessage(it.key, it.value, retain = true) }

    private fun handleStatus(event: KgObject) {
        val id = (event["id"] as KgString).value
        val status = event["status"] as? KgObject
        val topic = "status/$id"
        when {
            status == null -> retainedMessages.remove(topic)

            !status["text"].isTruthy() && !status["fill"].isTruthy() && !status["shape"].isTruthy() ->
                if (retainedMessages.containsKey(topic)) publish(topic, KgObject(), false)

            else -> publish(
                topic,
                KgObject().also { o ->
                    listOf("text", "fill", "shape").forEach { k -> if (status[k] != KgUndefined) o[k] = status[k] }
                },
                true
            )
        }
    }
}
