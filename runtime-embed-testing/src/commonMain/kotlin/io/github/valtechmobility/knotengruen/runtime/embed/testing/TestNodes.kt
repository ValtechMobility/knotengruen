package io.github.valtechmobility.knotengruen.runtime.embed.testing

import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeModule
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * The `test` node type for host tests: a node to put into test flows that **records** every message it
 * receives and **sends** messages into its wires on request. Register one instance per runtime and refer to the
 * nodes by id:
 * ```
 * val testNodes = TestNodes()
 * val knotengruen = Knotengruen { nodes(CommonNodes, FunctionNodes, testNodes); virtualTime(testScheduler, 0) }
 * knotengruen.setFlows("""[{"id":"in","type":"test","wires":[["sw"]]}, {"id":"sw","type":"switch",…,"wires":[["out"]]},
 *     {"id":"out","type":"test","wires":[]}]""")
 * knotengruen.start()
 * testNodes.send("in", KgObject().also { it["payload"] = KgNumber(42) })
 * val received = testNodes.awaitMessages("out", 1)
 * ```
 * A `test` node passes nothing on by itself and calls `done()` for every message (complete nodes see it). Recorded
 * messages are kept per node id across deploys until [clear]; they are the objects the node received (not copies).
 * All functions may be called from any thread.
 */
public class TestNodes(
    /** The node type name used in flows (default [TYPE]). */
    public val type: String = TYPE,
) : NodeModule {
    override val types: List<NodeType> = listOf(NodeType(type, SET_ID) { TestNode(it, this) })

    private val received = MutableStateFlow<Map<String, List<KgObject>>>(emptyMap())
    private val running = MutableStateFlow<Map<String, TestNode>>(emptyMap())

    /** The messages the test node [id] received so far, oldest first. */
    public fun messages(id: String): List<KgObject> = received.value[id].orEmpty()

    /**
     * Waits until the test node [id] has received at least [count] messages and returns the first [count]. Wrap it in
     * `withTimeout` for a bound (in `runTest` a virtual-time one).
     */
    public suspend fun awaitMessages(id: String, count: Int): List<KgObject> {
        require(count >= 0) { "count < 0: $count" }
        return received.first { it[id].orEmpty().size >= count }[id].orEmpty().take(count)
    }

    /** Forgets all recorded messages. */
    public fun clear() {
        received.value = emptyMap()
    }

    /**
     * Sends [msg] from the running test node [id] into its wires (Node-RED `node.send(msg)`), on the runtime's
     * dispatcher; returns when the node has sent it (the receivers handle it asynchronously). Do not call it while a
     * deploy, `start()` or `stop()` of the runtime is in progress. The message is handed over: don't modify it
     * afterwards.
     * @throws IllegalStateException if no test node [id] is running.
     */
    public suspend fun send(id: String, msg: KgObject) {
        val node = running.value[id] ?: throw IllegalStateException("no running test node \"$id\"")
        node.sendOnRuntime(msg)
    }

    internal fun started(node: TestNode) = running.update { it + (node.id to node) }

    internal fun stopped(node: TestNode) = running.update { if (it[node.id] === node) it - node.id else it }

    internal fun isRunning(node: TestNode): Boolean = running.value[node.id] === node

    internal fun record(id: String, msg: KgObject) = received.update { it + (id to (it[id].orEmpty() + msg)) }

    public companion object {
        /** Default node type name. */
        public const val TYPE: String = "test"

        /** Node set id of the type (`NodeType.nodeSet`); there is no editor side. */
        public const val SET_ID: String = "knotengruen-testing/test"
    }
}

/** One `test` node instance; see [TestNodes]. */
internal class TestNode(env: NodeEnv, private val module: TestNodes) : KgNode(env) {
    private val runtimeContext = nodeScope.coroutineContext.minusKey(Job)

    init {
        module.started(this)
    }

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        module.record(id, msg)
        done()
    }

    override suspend fun onClose(removed: Boolean) {
        module.stopped(this)
    }

    suspend fun sendOnRuntime(msg: KgObject) = withContext(runtimeContext) {
        check(module.isRunning(this@TestNode)) { "test node \"$id\" is not running any more" }
        send(msg)
    }
}
