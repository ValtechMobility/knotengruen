package io.github.valtechmobility.knotengruen.testkit

import io.github.valtechmobility.knotengruen.core.model.AdminResponse
import io.github.valtechmobility.knotengruen.core.model.AdminRoute
import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.looseEquals
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Test-only switch supporting `eq` (str) and `else` rules on `msg.<property>`, legacy handler without done. */
class SwitchStub(env: NodeEnv) : KgNode(env) {
    private val property = (config["property"] as KgString).value
    private val rules = (config["rules"] as KgArray).items.map { it as KgObject }
    private val checkAll = config["checkall"] == KgString("true")

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val value = msg[property]
        val out = MutableList<KgValue>(rules.size) { KgNull }
        var matched = false
        for ((i, rule) in rules.withIndex()) {
            val hit = when ((rule["t"] as KgString).value) {
                "eq" -> value.looseEquals(rule["v"])
                "else" -> !matched
                else -> false
            }
            if (hit) {
                out[i] = msg
                matched = true
                if (!checkAll) break
            }
        }
        send(KgArray(out))
    }

    companion object {
        val type = NodeType("switch", "node-red/switch") { SwitchStub(it) }
    }
}

/** Test-only delay: forwards after `timeout` ms (virtual time), then calls done. */
class DelayStub(env: NodeEnv) : KgNode(env) {
    private val ms = config["timeout"].toJsNumber().toLong()
    var closed = false

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        nodeScope.launch {
            delay(ms)
            send(msg)
            done()
        }
    }

    override suspend fun onClose(removed: Boolean) {
        closed = true
    }

    companion object {
        val type = NodeType(
            "delay",
            "node-red/delay",
            credentials = mapOf("secret" to CredentialDef("password")),
            adminRoutes = listOf(
                AdminRoute("POST", "/delay/{id}") { red, req ->
                    val node = red.getNode(req.pathParams.getValue("id")) ?: return@AdminRoute AdminResponse(404)
                    node.receive(req.body as? KgObject ?: KgObject())
                    AdminResponse(200)
                }
            )
        ) { DelayStub(it) }
    }
}

/** Test-only node that reports an error for every message. */
class FailStub(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        warn("about to fail")
        status(io.github.valtechmobility.knotengruen.core.model.NodeStatus(text = "failing"))
        done(IllegalStateException("failed"))
    }

    companion object {
        val type = NodeType("fail", "test/fail") { FailStub(it) }
    }
}

/** Test-only junction/catch/status/complete: `send(msg); done()` like the Node-RED implementations. */
class PassThroughStub(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        send(msg)
        done()
    }

    companion object {
        val types = listOf("junction", "catch", "status", "complete").map {
            NodeType(it, "node-red/$it") { env -> PassThroughStub(env) }
        }
    }
}

/**
 * Test-only debug: publishes `{id, msg, format}` like the debug node (the message as JSON text with `format` Object,
 * a string payload as `string[n]`), a log record with a level, and the `nodeMessageBufferMaxLength` setting as status.
 */
class DebugStub(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val payload = msg["payload"]
        red.comms.publish(
            "debug",
            KgObject().also {
                it["id"] = KgString(id)
                if (payload is KgString) {
                    it["msg"] = payload
                    it["format"] = KgString("string[${payload.value.length}]")
                } else {
                    it["msg"] = KgString(KgJson.stringify(msg))
                    it["format"] = KgString("Object")
                }
            }
        )
        red.comms.publish("debug", KgObject().also { it["level"] = KgString("30") })
        send(KgObject().also { it["payload"] = red.settings["nodeMessageBufferMaxLength"] })
        done()
    }

    companion object {
        val type = NodeType("debug", "node-red/debug") { DebugStub(it) }
    }
}
