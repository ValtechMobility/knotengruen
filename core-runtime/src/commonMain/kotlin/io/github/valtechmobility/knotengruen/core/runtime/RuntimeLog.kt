package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.Subscription

/**
 * A log record (Node-RED `log.log({level,id,type,msg,...})`). [msg] is the original object passed by the node.
 * [sourceMsg] is the message a node was handling when it reported an error that no catch node handled
 * (`node.error(err, msg)`); null otherwise (added for the embedding API).
 */
public data class LogEntry(
    val level: LogLevel,
    val msg: Any,
    val id: String? = null,
    val type: String? = null,
    val name: String? = null,
    val z: String? = null,
    val alias: String? = null,
    val path: String? = null,
    val sourceMsg: KgObject? = null,
)

/** Runtime logger; hosts and the debug node attach handlers (Node-RED `log.addHandler`). */
public class RuntimeLog {
    private val handlers = mutableListOf<(LogEntry) -> Unit>()

    public fun addHandler(handler: (LogEntry) -> Unit): Subscription {
        handlers += handler
        return Subscription { handlers -= handler }
    }

    public fun log(entry: LogEntry) {
        handlers.toList().forEach { it(entry) }
    }

    public fun log(level: LogLevel, msg: Any): Unit = log(LogEntry(level, msg))
}
