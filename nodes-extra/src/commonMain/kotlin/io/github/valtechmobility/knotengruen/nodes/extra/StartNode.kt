package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.MessageProperty
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.jsErrorToString
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * `start` (R-EXTRA-3..5, R-EXTRA-19): sends one message [START_DELAY_MS] after the node starts, unless its node
 * context flag `started` (default store) is already `true`. Only boolean `true` counts as started. When it fires it
 * builds the message from `props` (typed inputs like inject's, see [buildMessage]; an evaluation error is reported
 * like inject's and nothing is sent nor flagged), sets the flag, starts a
 * [flush][io.github.valtechmobility.knotengruen.core.model.ContextScope.flush] of the default store (not awaited, so
 * the send is never delayed by file I/O) and sends. Store errors are logged as warnings and do not stop the send.
 *
 * The flag is node context: it survives restarts and redeploys while the node stays in the flows and is removed by
 * the runtime's context clean-up when a deploy removes the node. It persists across process restarts only with a
 * persistent default store (`localfilesystem`). Node-RED context semantics apply: without any `contextStorage`
 * setting, closing the node deletes its context, so it fires again after every restart of the flows.
 */
public class StartNode(env: NodeEnv) : KgNode(env) {
    private val timer: Job = nodeScope.launch {
        delay(START_DELAY_MS)
        fire()
    }

    private suspend fun fire() {
        val started = guarded("read") { context.get(STARTED_KEY) } == KgBool(true)
        if (started) return
        val msg = KgObject()
        val errors = buildMessage(msg)
        if (errors.isNotEmpty()) {
            error(errors.joinToString("; "), msg) // like inject's done(err): node.error(err, msg)
            return
        }
        guarded("write") { context.set(STARTED_KEY, KgBool(true)) }
        // ATOMIC: the flush still runs if the node is closed right after the send
        nodeScope.launch(start = CoroutineStart.ATOMIC) { guarded("flush") { context.flush() } }
        send(msg)
    }

    /**
     * Sets the `props` entries (`{p, v, vt}`) on [msg] with inject's typed-input evaluation
     * (`red.util.evaluateNodeProperty`, JSONata unsupported) and returns the error texts. Unlike inject (a requirement
     * of Knotengruen, not Node-RED behaviour): a missing or empty `p` is `payload`, a missing `vt` is
     * `date` (the runtime clock in ms for an empty `v`). Entries that are not objects are skipped.
     */
    @Suppress("TooGenericExceptionCaught") // like inject: every evaluation error is reported
    private suspend fun buildMessage(msg: KgObject): List<String> {
        val props = (config["props"] as? KgArray)?.items.orEmpty().mapNotNull { it as? KgObject }
        val errors = mutableListOf<String>()
        for (p in props) {
            val property = p["p"].takeIf { it.isTruthy() }?.toJsString() ?: "payload"
            val value = p["v"].takeIf { it != KgUndefined } ?: KgString("")
            val valueType = p["vt"].takeIf { it != KgUndefined }?.toJsString() ?: "date"
            if (valueType == "jsonata") {
                if (p["v"].isTruthy()) errors += UnsupportedFeatureException("jsonata").message!!
                continue
            }
            try {
                MessageProperty.set(msg, property, red.util.evaluateNodeProperty(value, valueType, this, msg), true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errors += jsErrorToString(e)
            }
        }
        return errors
    }

    /** Runs [block]; a failure is logged as a warning (R-EXTRA-5) and gives null. */
    @Suppress("TooGenericExceptionCaught") // any store failure must not stop the send
    private suspend fun <T> guarded(action: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        warn(
            red.t(
                "${ExtraNodes.START_ID}:start.errors.$action",
                mapOf(
                    "key" to STARTED_KEY,
                    "error" to (e.message ?: e)
                )
            )
        )
        null
    }

    override suspend fun onClose(removed: Boolean) {
        timer.cancel()
    }

    public companion object {
        /** Type name. */
        public const val TYPE: String = "start"

        /** Node context key of the flag. */
        public const val STARTED_KEY: String = "started"

        /** Delay of the send after the node starts (fixed). */
        public const val START_DELAY_MS: Long = 100

        public val type: NodeType = NodeType(TYPE, ExtraNodes.START_ID) { StartNode(it) }
    }
}
