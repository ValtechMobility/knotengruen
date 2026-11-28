package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.Events
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.Subscription
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A thread-safe synchronous event bus (copy-on-write listener list). admin-api subscribes to it from a server thread
 * while the runtime emits on its own dispatcher; the runtime's own `EventBus` is not thread-safe (DECISIONS D8).
 * The list is held in a [MutableStateFlow] as an atomic reference: common atomics need Kotlin API 2.1, the libraries
 * compile with API 2.0. Its `compareAndSet` compares with `equals`, so the list is wrapped in a [Snapshot]
 * without `equals`: the compare is by identity, like an atomic reference.
 */
internal class RelayEvents : Events {
    private class Snapshot(val entries: List<Pair<String, (KgValue) -> Unit>>)

    private val listeners = MutableStateFlow(Snapshot(emptyList()))

    override fun on(event: String, listener: (KgValue) -> Unit): Subscription {
        val entry = event to listener
        update { it + entry }
        return Subscription { update { list -> list.filterNot { it === entry } } }
    }

    override fun emit(event: String, value: KgValue) {
        listeners.value.entries.forEach { (name, listener) -> if (name == event) listener(value) }
    }

    private inline fun update(
        change: (List<Pair<String, (KgValue) -> Unit>>) -> List<Pair<String, (KgValue) -> Unit>>,
    ) {
        while (true) {
            val current = listeners.value
            if (listeners.compareAndSet(current, Snapshot(change(current.entries)))) return
        }
    }
}
