package io.github.valtechmobility.knotengruen.nodes.extra

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.Send

/**
 * Rule-list routing shared by the switch-like extra nodes: sends [msg] unchanged on output [index] of [outputs]
 * (the other outputs get null); a negative [index] (no rule matched) sends nothing.
 */
internal fun sendOnOutput(outputs: Int, index: Int, msg: KgObject, send: Send) {
    if (index >= 0) send(KgArray(MutableList(outputs) { if (it == index) msg else KgNull }))
}

/** Message parameters of a rule's warning or error: its 1-based [number] (`__rule__`) and [params]. */
internal fun ruleOf(number: Int, vararg params: Pair<String, Any?>): Map<String, Any?> =
    mapOf("rule" to number, *params)
