package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.runtime.messages.CoreRuntimeMessages

/**
 * The message catalogs a [Knotengruen] translates its texts with (errors, warnings, log records, node status; DECISIONS
 * D48). The catalogs live in `*-messages` modules, separate from the runtime and node logic, which refer to texts by
 * key only.
 *
 * - [Default] (what `Knotengruen { … }` uses): Node-RED's en-US catalogs (core-runtime-messages) plus the
 *   [NodeModule.messages] of the registered node modules — texts read exactly like Node-RED's.
 * - [None] (`Knotengruen(KnotengruenMessages.None) { … }`): no catalogs, every text is its key (e.g.
 *   `nodes.flow.error-loop`, `throttle.errors.time-limit-nan`). Only this entry point keeps the catalogs out of an
 *   app: nothing on this path refers to them, so R8 (Android) and Kotlin/JS dead-code elimination drop them
 *   (measured: about 62 KB of dex and 68 KB of JS); a plain JVM app may exclude the `*-messages`
 *   artifacts from its dependencies (they are then never loaded).
 * - A host may supply its own catalogs (e.g. another language) by implementing this interface.
 */
public fun interface KnotengruenMessages {
    /** The catalogs for a runtime with the node [modules]; a later catalog replaces one with the same namespace. */
    public fun catalogs(modules: List<NodeModule>): List<MessageCatalog>

    /** Node-RED's en-US catalogs and those of the registered node modules. */
    public object Default : KnotengruenMessages {
        override fun catalogs(modules: List<NodeModule>): List<MessageCatalog> =
            CoreRuntimeMessages.catalogs + modules.flatMap { it.messages }
    }

    /** No catalogs: texts are keys. */
    public object None : KnotengruenMessages {
        override fun catalogs(modules: List<NodeModule>): List<MessageCatalog> = emptyList()
    }
}
