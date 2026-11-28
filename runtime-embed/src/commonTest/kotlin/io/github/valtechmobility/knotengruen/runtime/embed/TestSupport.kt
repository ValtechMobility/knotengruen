package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

/**
 * A host-specific node type, registered with `nodeTypes(UpperCaseNode.type)` (DECISIONS D17b): upper-cases
 * `msg.payload`, shows the input as status and reports empty payloads as errors.
 */
class UpperCaseNode(env: NodeEnv) : KgNode(env) {
    private val prefix = config.string("prefix") ?: ""

    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val text = msg["payload"].toJsString()
        if (text.isEmpty()) {
            done("empty payload")
            return
        }
        status(NodeStatus(fill = "green", shape = "dot", text = text))
        msg["payload"] = KgString(prefix + text.uppercase())
        send(msg)
        done()
    }

    companion object {
        val type = NodeType("uppercase", "acme/uppercase", credentials = mapOf("token" to CredentialDef("password"))) {
            UpperCaseNode(it)
        }
    }
}

/** A Knotengruen on the test scheduler (virtual time) with common + function nodes and [UpperCaseNode]. */
fun TestScope.testKnotengruen(configure: KnotengruenConfig.() -> Unit = {}): Knotengruen = Knotengruen {
    dispatcher = StandardTestDispatcher(testScheduler)
    nodes(CommonNodes, FunctionNodes)
    nodeTypes(UpperCaseNode.type)
    configure()
}

/** Collects [flow] in the background from now on. */
fun <T> TestScope.collected(flow: Flow<T>): List<T> {
    val items = mutableListOf<T>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.toList(items) }
    return items
}

/** A fresh, not yet existing directory below the system temp directory. */
fun tempDir(): String =
    Path(SystemTemporaryDirectory, "kg-embed-" + Random.nextLong().toULong().toString(16)).toString()

fun deleteRecursively(path: String) {
    fun delete(p: Path) {
        if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) SystemFileSystem.list(p).forEach { delete(it) }
        SystemFileSystem.delete(p, mustExist = false)
    }
    delete(Path(path))
}

const val INJECT_UPPER_DEBUG = """[
    {"id":"t1","type":"tab","label":"Flow 1"},
    {"id":"in","type":"inject","z":"t1","once":true,"onceDelay":0.1,"props":[{"p":"payload"}],
     "payload":"hello","payloadType":"str","wires":[["up"]]},
    {"id":"up","type":"uppercase","z":"t1","prefix":">","wires":[["dbg"]]},
    {"id":"dbg","type":"debug","z":"t1","name":"out","active":true,"tosidebar":true,"complete":"payload","wires":[]}
]"""
