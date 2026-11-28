package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class KgNodeTest {
    private class RecordingEnv(override val config: NodeConfig) : NodeEnv {
        val calls = mutableListOf<String>()
        override val red: Red get() = error("not needed")
        override val context: NodeContext get() = error("not needed")
        override fun send(output: KgValue) {
            calls += "send:${KgJson.stringify(output)}"
        }
        override fun status(status: NodeStatus) {
            calls += "status:${status.text}"
        }
        override fun error(error: Any, msg: KgObject?) {
            calls += "error:$error:${msg != null}"
        }
        override fun log(level: LogLevel, message: Any) {
            calls += "${level.name}:$message"
        }
        override fun receive(msg: KgObject) {
            calls += "receive:${KgJson.stringify(msg)}"
        }
        override fun getSetting(name: String): KgValue = KgUndefined
    }

    private class EchoNode(env: NodeEnv) : KgNode(env)

    @Test
    fun delegatesToEnv() {
        val env = RecordingEnv(NodeConfig(KgJson.parse("""{"id":"n1","type":"echo","z":"f","name":"N"}""") as KgObject))
        val node = EchoNode(env)
        assertEquals("n1", node.id)
        assertEquals("echo", node.type)
        assertEquals("f", node.z)
        assertEquals("N", node.name)
        assertEquals(null, node.g)
        assertSame(env.config, node.config)
        node.send(KgJson.parse("""{"payload":1}"""))
        node.status(NodeStatus(fill = "red", text = "t"))
        node.error("boom", KgObject())
        node.warn("w")
        node.log("l")
        node.debug("d")
        node.trace("t")
        node.receive()
        assertEquals(
            listOf(
                "send:{\"payload\":1}",
                "status:t",
                "error:boom:true",
                "WARN:w",
                "INFO:l",
                "DEBUG:d",
                "TRACE:t",
                "receive:{}"
            ),
            env.calls
        )
        assertEquals(NodeStatus(), NodeStatus.Clear)
        assertEquals(10, LogLevel.FATAL.level)
    }

    @Test
    fun nodeScopeDefaultsToUnsupported() {
        val env = RecordingEnv(NodeConfig(KgJson.parse("""{"id":"n1","type":"echo"}""") as KgObject))
        assertFailsWith<UnsupportedOperationException> { env.nodeScope }
    }
}
