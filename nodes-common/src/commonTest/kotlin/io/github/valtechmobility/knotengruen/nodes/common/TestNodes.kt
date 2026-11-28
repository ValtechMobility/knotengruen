package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString

/** Reports `done("boom")` for every message. */
internal class ErrorNode(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) = done("boom")

    companion object {
        val type = NodeType("error-node", "test/error-node") { ErrorNode(it) }
    }
}

/** Sets its status to `{text: msg.payload}` and completes. */
internal class StatusSetterNode(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        status(NodeStatus(fill = "red", shape = "dot", text = msg["payload"].toJsString()))
        done()
    }

    companion object {
        val type = NodeType("status-setter", "test/status-setter") { StatusSetterNode(it) }
    }
}

/**
 * A helper that applies `config.op` to `msg.payload` and forwards it (the specs attach such handlers to helper
 * nodes with `on("input", (msg, send, done) => …)`): `double` (`payload += payload`), `x2`, `x3`, `set123`.
 */
internal class FuncNode(env: NodeEnv) : KgNode(env) {
    var calls = 0

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        calls++
        when (config.string("op")) {
            "double" -> msg["payload"] = when (val p = msg["payload"]) {
                is KgNumber -> KgNumber(p.value + p.value)
                else -> KgString(p.toJsString() + p.toJsString())
            }

            "x2" -> msg["payload"] = KgNumber(msg["payload"].toJsNumber() * 2)

            "x3" -> msg["payload"] = KgNumber(msg["payload"].toJsNumber() * 3)

            "set123" -> msg["payload"] = KgString("123")
        }
        send(msg)
        done()
    }

    companion object {
        val type = NodeType("test-func", "test/func") { FuncNode(it) }
    }
}
