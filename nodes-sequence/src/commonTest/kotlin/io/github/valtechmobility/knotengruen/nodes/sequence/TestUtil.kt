package io.github.valtechmobility.knotengruen.nodes.sequence

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.testkit.HelperNode
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper

/** Parses a JSON object literal into a message. */
internal fun msgOf(json: String): KgObject = KgJson.parse(json) as KgObject

/** JSON text of a value (`JSON.stringify`). */
internal fun json(value: KgValue): String = KgJson.stringify(value)

/** JSON of a message without `_msgid` and with `parts.id` (recursively) replaced by `"ID"`. */
internal fun stripped(msg: KgObject): String {
    val copy = KgJson.parse(KgJson.stringify(msg)) as KgObject
    copy.remove("_msgid")
    var parts = copy["parts"] as? KgObject
    while (parts != null) {
        if (parts.containsKey("id")) parts["id"] = io.github.valtechmobility.knotengruen.core.model.KgString("ID")
        parts = parts["parts"] as? KgObject
    }
    return KgJson.stringify(copy)
}

/** Test stand-in for the complete/catch nodes: the runtime routes by type, these just forward. */
internal class ForwardStub(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        send(msg)
        done()
    }

    companion object {
        val complete = NodeType("complete", "node-red/complete") { ForwardStub(it) }
        val catch = NodeType("catch", "node-red/catch") { ForwardStub(it) }
    }
}

/** Every node type of the module plus the complete/catch stand-ins. */
internal val allTypes = SequenceNodes.types + ForwardStub.complete + ForwardStub.catch

internal suspend fun NodeTestHelper.loadFlow(flow: String) = load(allTypes, flow)

internal fun NodeTestHelper.node(id: String): KgNode = getNode(id) ?: error("no node $id")

internal fun NodeTestHelper.helper(id: String = "n2"): HelperNode = helperNode(id)

/** Messages already received by helper [id], stripped (see [stripped]). */
internal fun NodeTestHelper.received(id: String = "n2"): List<String> = helperNode(id).messages.map { stripped(it) }
