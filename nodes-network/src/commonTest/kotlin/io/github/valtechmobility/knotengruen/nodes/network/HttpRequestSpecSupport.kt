package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.testkit.NodeCalls
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

/**
 * Per-test context of the ported `21-httprequest_spec.js`: a [SpecServer], a [NodeTestHelper] and helpers that
 * wait in wall-clock time (network I/O does not advance virtual time).
 */
class HttpSpec(val scope: TestScope, val server: SpecServer, val helper: NodeTestHelper) {
    var types: List<NodeType> = listOf(HttpRequestNode.type)

    fun url(path: String) = server.url(path)

    suspend fun load(flow: String, credentials: String = "{}") = helper.load(types, flow, credentials)

    fun receive(msg: String, id: String = "n1") = helper.getNode(id)!!.receive(obj(msg))
    fun receive(msg: KgObject, id: String = "n1") = helper.getNode(id)!!.receive(msg)

    /** The next message of helper [id], waiting up to [timeoutMs] of real time. */
    suspend fun next(id: String = "n2", timeoutMs: Long = 10_000): KgObject =
        withContext(Dispatchers.Default) { helper.helperNode(id).awaitMessage(timeoutMs) }

    /** Waits [ms] of real time and lets the runtime process what arrived. */
    suspend fun settle(ms: Long = 300) {
        withContext(Dispatchers.Default) { kotlinx.coroutines.delay(ms) }
        scope.testScheduler.advanceUntilIdle()
    }

    fun calls(id: String = "n1"): NodeCalls = helper.calls(id)
}

fun obj(json: String): KgObject = KgJson.parse(json) as KgObject

fun json(value: KgValue): String = KgJson.stringify(value)

fun httpSpec(settings: KgObject = KgObject(), body: suspend HttpSpec.() -> Unit) = runTest(timeout = 60.seconds) {
    val server = SpecServer.start()
    val helper = NodeTestHelper(this, settings)
    try {
        HttpSpec(this, server, helper).body()
    } finally {
        helper.unload()
        server.close()
    }
}
