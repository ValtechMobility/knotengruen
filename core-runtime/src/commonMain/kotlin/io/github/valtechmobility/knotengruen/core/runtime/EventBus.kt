package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.Events
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.Subscription

/** Synchronous event emitter (Node-RED `RED.events`). Listeners added during an emit are not called by it. */
public class EventBus : Events {
    private val listeners = mutableMapOf<String, MutableList<(KgValue) -> Unit>>()

    override fun on(event: String, listener: (KgValue) -> Unit): Subscription {
        listeners.getOrPut(event) { mutableListOf() } += listener
        return Subscription { listeners[event]?.remove(listener) }
    }

    override fun emit(event: String, value: KgValue) {
        listeners[event]?.toList()?.forEach { it(value) }
    }

    /** Number of listeners for [event] (diagnostics/tests). */
    public fun listenerCount(event: String): Int = listeners[event]?.size ?: 0
}
