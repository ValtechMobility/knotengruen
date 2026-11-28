// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.JsRegExp
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreException
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Contexts, env properties and typed inputs wired into the runtime. */
class ContextEnvIntegrationTest {
    private val twoTabs = """[{"id":"t1","type":"tab"},{"id":"t2","type":"tab"},
        {"id":"a","x":1,"y":1,"z":"t1","type":"test","wires":[]},
        {"id":"b","x":1,"y":1,"z":"t1","type":"test","wires":[]},
        {"id":"c","x":1,"y":1,"z":"t2","type":"test","wires":[]}]"""

    @Test
    fun `node, flow and global contexts are shared like Node-RED, tab flows have the global context as parent`() =
        runTest {
            val f = fixture(settings = """{"functionGlobalContext":{"seed":{"v":1}}}""")
            f.runtime.start(flowOf(twoTabs))
            val a = f["a"].context
            val b = f["b"].context
            val c = f["c"].context
            a.set("n", KgString("a"))
            b.get("n") shouldBe KgUndefined
            a.flow.set("f", KgString("t1"))
            b.flow.get("f") shouldBe KgString("t1")
            c.flow.get("f") shouldBe KgUndefined
            a.global.get("seed.v") shouldBe KgNumber(1.0)
            c.flow.set("\$parent.g", KgString("via parent"))
            a.global.get("g") shouldBe KgString("via parent")
            a.flow.get("\$parent.seed.v") shouldBe KgNumber(1.0)
            a.global.keys() shouldContainExactly listOf("seed", "g")
            f.runtime.stop()
        }

    @Test
    fun `node contexts are deleted on close and cleaned after a redeploy`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(twoTabs))
        f["a"].context.set("k", KgString("a"))
        f["a"].context.flow.set("k", KgString("t1"))
        f["c"].context.flow.set("k", KgString("t2"))
        f.runtime.setFlows(
            flowOf("""[{"id":"t1","type":"tab"},{"id":"a","x":1,"y":1,"z":"t1","type":"test","wires":[]}]""")
        )
        f["a"].context.get("k") shouldBe KgUndefined
        f["a"].context.flow.get("k") shouldBe KgString("t1")
        val cm = f.runtime.contextProvider
        cm.flowContext("t2", "global").get("k") shouldBe KgUndefined
        f.runtime.close()
    }

    @Test
    fun `typed input evaluation through RED util uses the node env chain and contexts`() = runTest {
        val f = fixture(env = mapOf("P" to "proc"))
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","label":"T","env":[{"name":"V","value":"tv","type":"str"}]},
                {"id":"a","x":1,"y":1,"z":"t1","type":"test","name":"A","wires":[]}]"""
            )
        )
        val node = f["a"]
        val util = f.runtime.red.util
        util.evaluateNodeProperty(KgString("V"), "env", node, null) shouldBe KgString("tv")
        util.evaluateNodeProperty(KgString("\${NR_NODE_NAME}-\${NR_FLOW_NAME}-\${P}"), "env", node, null) shouldBe
            KgString("A-T-proc")
        node.context.flow.set("x", KgString("fx"), "memory")
        util.evaluateNodeProperty(KgString("#:(memory)::x"), "flow", node, null) shouldBe KgString("fx")
        util.evaluateNodeProperty(KgString("[1]"), "bin", node, null).shouldBeInstanceOf<KgBuffer>()
        f.runtime.stop()
    }

    @Test
    fun `env properties support all typed input types`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab","env":[
                    {"name":"BIN","value":"[1,2]","type":"bin"},
                    {"name":"RE","value":"^a","type":"re"},
                    {"name":"D","value":"","type":"date"},
                    {"name":"FL","value":"x","type":"flow"},
                    {"name":"M","value":"payload","type":"msg"},
                    {"name":"BAD","value":"{","type":"json"},
                    {"name":"JA","value":"1","type":"jsonata"},
                    {"name":"NODE","value":"x","type":"node"},
                    {"name":"SELF","value":"${'$'}{NR_NODE_NAME}","type":"env"}]},
                {"id":"a","x":1,"y":1,"z":"t1","type":"test","wires":[]}]"""
            )
        )
        val env = f["a"].nodeEnv
        val bin = env.getSetting("BIN") as KgBuffer
        bin.bytes.toList() shouldBe listOf<Byte>(1, 2)
        (env.getSetting("BIN") as KgBuffer).bytes[0] = 9
        (env.getSetting("BIN") as KgBuffer).bytes[0] shouldBe 1.toByte()
        ((env.getSetting("RE") as KgOpaque).value as JsRegExp).source shouldBe "^a"
        env.getSetting("D").shouldBeInstanceOf<KgNumber>()
        env.getSetting("FL") shouldBe KgUndefined
        env.getSetting("M") shouldBe KgString("payload")
        env.getSetting("NODE") shouldBe KgString("x")
        env.getSetting("SELF") shouldBe KgString("")
        val errors = f.logs.filter { it.level == LogLevel.ERROR }.map { it.msg }
        errors shouldContainExactly listOf(
            "Error evaluating env property 'FL': TypeError: node.context is not a function",
            errors[1],
            "Error evaluating env property 'JA': Error: unsupported: jsonata"
        )
        // invalid JSON fails like JSON.parse (SyntaxError)
        (errors[1] as String).startsWith("Error evaluating env property 'BAD': SyntaxError: ") shouldBe true
        f.runtime.stop()
    }

    @Test
    fun `invalid context storage fails the flow start and unsupported stores report unsupported`() = runTest {
        val f = fixture(settings = """{"contextStorage":{"bad name":{"module":"memory"}}}""")
        assertFailsWith<ContextStoreException> { f.runtime.start(flowOf(twoTabs)) }
        val g = fixture(settings = """{"contextStorage":{"file":{"module":"localfilesystem"}}}""")
        assertFailsWith<UnsupportedFeatureException> { g.runtime.start(flowOf(twoTabs)) }
    }

    @Test
    fun `withRuntime runs blocks on the runtime dispatcher`() = runTest {
        val dispatcher = Dispatchers.Default.limitedParallelism(1)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val runtime = KnotengruenRuntime(NodeRegistry(), KgObject(), scope, translator = EN_US)
        runtime.withRuntime {
            currentCoroutineContext()[ContinuationInterceptor] shouldBe dispatcher
            started
        } shouldBe false
        scope.cancel()
    }
}
