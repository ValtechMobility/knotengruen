package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.testkit.HelperNode
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime

/** Stand-ins for Node-RED's `complete` and `catch` nodes (both just forward what the runtime routes to them). */
internal object ForwardingNodes {
    private fun forwarding(type: String) = NodeType(type, "test/$type") { env ->
        object : KgNode(env) {
            override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
                send(msg)
                done()
            }
        }
    }

    val complete = forwarding("complete")
    val catch = forwarding("catch")
}

internal fun timedMsg(text: String) = KgJson.parse(text) as KgObject

/** A message a helper received, with the virtual time (ms since [recordArrivals]) it arrived at. */
internal data class Arrival(val time: Long, val msg: KgObject) {
    val payload get() = msg["payload"]
}

/** Records every message [helper] receives together with its arrival time. */
internal fun TestScope.recordArrivals(helper: HelperNode): List<Arrival> {
    val start = currentTime
    val arrivals = mutableListOf<Arrival>()
    helper.onMessage { arrivals += Arrival(currentTime - start, it) }
    return arrivals
}
