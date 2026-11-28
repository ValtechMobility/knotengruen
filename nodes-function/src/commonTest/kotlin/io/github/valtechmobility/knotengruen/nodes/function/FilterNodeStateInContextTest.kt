// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStore
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreFactory
import io.github.valtechmobility.knotengruen.core.runtime.context.MemoryContextStore
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * R-FUNCTION-15: the rbe_spec.js cases with the filter state in node context ([FilterNodeSpec]), plus the
 * persistence itself.
 */
class FilterNodeStateInContextTest : FilterNodeSpec(stateInContext = true) {
    private val flow = """[{"id":"f1","type":"tab"},
        {"id":"n1","type":"rbe","z":"f1","func":"rbe","gap":"","inout":"out","septopics":true,"property":"payload",
         "topi":"topic","wires":[["n2"]]},
        {"id":"n2","type":"helper","z":"f1"}]"""

    private val withoutFilter = """[{"id":"f1","type":"tab"},{"id":"n2","type":"helper","z":"f1"}]"""

    private suspend fun TestScope.started(store: JsonContextStore, flows: String = flow): NodeTestHelper =
        helper(store).also { it.load(types, flows) }

    private fun TestScope.input(helper: NodeTestHelper, vararg json: String) {
        json.forEach { helper.getNode("n1")!!.receive(msgOf(it)) }
        advanceUntilIdle()
    }

    private fun NodeTestHelper.payloads(): List<String> = calls("n2").received.map { KgJson.stringify(it["payload"]) }

    @Test
    fun `keeps the last value per topic in node context under previous`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""", """{"topic":"a","payload":{"x":[1]}}""")
        KgJson.stringify(helper.getNode("n1")!!.context.get("previous")) shouldBe
            """{"_no_topic":1,"a":{"x":[1]}}"""
        // the configuration as Node-RED's diffNodes compares it: without x, y and wires
        KgJson.stringify(helper.getNode("n1")!!.context.get("previousConfig")) shouldBe
            """{"id":"n1","type":"rbe","z":"f1","func":"rbe","gap":"","inout":"out","septopics":true,""" +
            """"property":"payload","topi":"topic"}"""
        helper.unload()
    }

    private suspend fun restartFlows(helper: NodeTestHelper) {
        helper.runtime.stop()
        helper.runtime.startFlows()
    }

    @Test
    fun `a value seen before a restart of the flows is still filtered`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""", """{"topic":"a","payload":{"x":1}}""")
        restartFlows(helper)
        input(
            helper,
            """{"payload":1}""",
            """{"topic":"a","payload":{"x":1}}""",
            """{"payload":2}""",
            """{"topic":"a","payload":{"x":2}}"""
        )
        helper.payloads() shouldContainExactly listOf("1", """{"x":1}""", "2", """{"x":2}""")
        helper.unload()
    }

    @Test
    fun `without the option a restart of the flows forgets the last values (Node-RED)`() = runTest {
        val helper = NodeTestHelper(this, JsonContextStore().settings())
        helper.load(FunctionNodes.types, flow)
        input(helper, """{"payload":1}""")
        helper.runtime.stop()
        helper.runtime.startFlows()
        input(helper, """{"payload":1}""", """{"payload":2}""")
        helper.payloads() shouldContainExactly listOf("1", "1", "2")
        helper.getNode("n1")!!.context.keys().shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `the state is read once and written only when it changes`() = runTest {
        val store = JsonContextStore()
        val helper = started(store)
        input(helper, """{"payload":1}""", """{"payload":1}""", """{"payload":1}""", """{"payload":2}""")
        store.reads shouldContainExactly listOf("previous", "previousConfig")
        // the first read finds no settings: it deletes the values and stores the settings
        store.writes shouldContainExactly listOf("previous", "previousConfig", "previous", "previous")
        helper.unload()
    }

    @Test
    fun `starts from the values already in node context`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""")
        helper.getNode("n1")!!.context.set("previous", KgJson.parse("""{"_no_topic":5,"a":6}"""))
        restartFlows(helper)
        input(helper, """{"payload":5}""", """{"topic":"a","payload":6}""", """{"topic":"b","payload":6}""")
        helper.payloads() shouldContainExactly listOf("1", "6")
        helper.unload()
    }

    @Test
    fun `a move, a wiring change or a full deploy keeps the stored values`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""")
        helper.setFlows(flow.replace(""""func":"rbe",""", """"x":100,"y":50,"func":"rbe","""))
        input(helper, """{"payload":1}""")
        helper.setFlows(flow.replace("""[["n2"]]""", "[[]]"), DeployType.NODES)
        helper.setFlows(flow)
        input(helper, """{"payload":1}""")
        helper.payloads() shouldContainExactly listOf("1")
        helper.unload()
    }

    @Test
    fun `any edit Node-RED counts as a change discards the stored values, also of the name`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""")
        helper.setFlows(flow.replace(""""func":"rbe",""", """"name":"renamed","func":"rbe","""), DeployType.NODES)
        input(helper, """{"payload":1}""")
        helper.payloads() shouldContainExactly listOf("1", "1")
        helper.unload()
    }

    @Test
    fun `an edited filter that got no message before the next restart still starts fresh`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""")
        helper.setFlows(flow.replace(""""func":"rbe",""", """"name":"renamed","func":"rbe","""), DeployType.NODES)
        restartFlows(helper) // the edited instance never read or reset the stored values
        input(helper, """{"payload":1}""")
        helper.payloads() shouldContainExactly listOf("1", "1")
        helper.unload()
    }

    @Test
    fun `in a new runtime the stored configuration decides`() = runTest {
        val store = JsonContextStore()
        val first = started(store)
        input(first, """{"payload":1}""")
        first.unload()
        val same = started(store) // same flows: kept
        input(same, """{"payload":1}""")
        same.payloads().shouldBeEmpty()
        same.unload()
        val moved = started(store, flow.replace(""""func":"rbe",""", """"x":7,"func":"rbe",""")) // ignored like x/y
        input(moved, """{"payload":1}""")
        moved.payloads().shouldBeEmpty()
        moved.unload()
        val edited = started(store, flow.replace(""""func":"rbe",""", """"name":"n","func":"rbe","""))
        input(edited, """{"payload":1}""")
        edited.payloads() shouldContainExactly listOf("1")
        edited.unload()
    }

    @Test
    fun `msg reset clears the state in node context`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""", """{"topic":"a","payload":1}""", """{"topic":"a","reset":true}""")
        KgJson.stringify(helper.getNode("n1")!!.context.get("previous")) shouldBe """{"_no_topic":1}"""
        input(helper, """{"reset":true}""")
        KgJson.stringify(helper.getNode("n1")!!.context.get("previous")) shouldBe "{}"
        helper.unload()
    }

    @Test
    fun `removing the filter deletes its state`() = runTest {
        val helper = started(JsonContextStore())
        input(helper, """{"payload":1}""")
        helper.setFlows(withoutFilter)
        helper.setFlows(flow)
        helper.getNode("n1")!!.context.get("previous") shouldBe KgUndefined
        input(helper, """{"payload":1}""")
        helper.payloads() shouldContainExactly listOf("1", "1")
        helper.unload()
    }

    @Test
    fun `a failing read is reported with the message and retried with the next one`() = runTest {
        var failReads = 1
        val failing = object : ContextStore by MemoryContextStore() {
            override suspend fun get(scope: String, key: String): KgValue =
                if (failReads-- > 0) error("read failed") else KgUndefined

            override suspend fun get(scope: String, keys: List<String>): List<KgValue> = keys.map { get(scope, it) }
        }
        val helper = NodeTestHelper(this, storeSettings(failing))
        helper.load(types, flow)
        input(helper, """{"payload":1}""", """{"payload":2}""", """{"payload":2}""")
        helper.calls("n1").errors.map { it.message } shouldContainExactly listOf("Error: read failed")
        helper.calls("n1").errors.single().msg!!["payload"] shouldBe KgNumber(1.0)
        helper.payloads() shouldContainExactly listOf("2")
        helper.unload()
    }

    @Test
    fun `a failing write is reported after the message was sent`() = runTest {
        val memory = MemoryContextStore()
        val failing = object : ContextStore by memory {
            // the settings are written once at the first read; only the values fail
            override suspend fun set(scope: String, key: String, value: KgValue) =
                if (key == "previous" && value != KgUndefined) error("write failed") else memory.set(scope, key, value)

            override suspend fun set(scope: String, keys: List<String>, values: List<KgValue>) =
                keys.forEachIndexed { i, key -> set(scope, key, values[i]) }
        }
        val helper = NodeTestHelper(this, storeSettings(failing))
        helper.load(types, flow)
        input(helper, """{"payload":1}""", """{"payload":1}""")
        helper.payloads() shouldContainExactly listOf("1")
        helper.calls("n1").errors.map { it.message } shouldContainExactly listOf("Error: write failed")
        helper.calls("n1").errors.single().msg!!["payload"] shouldBe KgNumber(1.0)
        helper.unload()
    }

    private fun storeSettings(store: ContextStore) = KgObject().also { s ->
        s["contextStorage"] = KgObject().also { c ->
            c["default"] = KgObject().also { it["module"] = KgOpaque(ContextStoreFactory { store }) }
        }
    }
}
