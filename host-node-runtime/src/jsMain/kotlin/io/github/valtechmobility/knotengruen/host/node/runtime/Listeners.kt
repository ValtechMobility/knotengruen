package io.github.valtechmobility.knotengruen.host.node.runtime

/**
 * Listener lists per event name (an EventEmitter subset). A listener that throws is reported with `console.error`
 * and does not stop the others or the runtime.
 */
internal class Listeners(private val events: Set<String>) {
    private val byEvent = mutableMapOf<String, List<(dynamic) -> Unit>>()

    /** Adds [listener]; returns a function removing it. @throws IllegalArgumentException for an unknown [event]. */
    fun add(event: String, listener: (dynamic) -> Unit): () -> Unit {
        check(event)
        require(jsTypeOf(listener) == "function") { "listener must be a function" }
        byEvent[event] = byEvent[event].orEmpty() + listener
        return { remove(event, listener) }
    }

    fun remove(event: String, listener: (dynamic) -> Unit) {
        check(event)
        val rest = byEvent[event].orEmpty()
        val i = rest.indexOfFirst { it === listener }
        if (i < 0) return
        val list = rest.toMutableList().also { it.removeAt(i) }
        if (list.isEmpty()) byEvent.remove(event) else byEvent[event] = list
    }

    fun has(event: String): Boolean = byEvent[event].orEmpty().isNotEmpty()

    fun emit(event: String, value: Any?) {
        byEvent[event].orEmpty().forEach { listener ->
            try {
                listener(value)
            } catch (e: Throwable) {
                console.error("knotengruen-runtime: '$event' listener failed:", e)
            }
        }
    }

    fun clear() = byEvent.clear()

    private fun check(event: String) =
        require(event in events) { "unknown event \"$event\"; expected one of ${events.joinToString { "\"$it\"" }}" }
}
