// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.nodes.contrib

import io.github.valtechmobility.knotengruen.core.model.KgNull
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
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * R-CONTRIB-6: the counter cases with the count in node context ([CounterNodeSpec]), plus the
 * persistence itself.
 */
class CounterNodeStateInContextTest : CounterNodeSpec(stateInContext = true) {
    private fun counter(init: String = "0") =
        """{"id":"n1","type":"counter","z":"f1","name":"","init":"$init","step":1,"mode":"increment","wires":[["h1"]]}"""

    private suspend fun TestScope.started(
        settings: KgObject = JsonContextStore().settings(),
        stateInContext: Boolean = true,
        init: String = "0",
    ): NodeTestHelper = load(ContribNodes(stateInContext), settings, counter(init))

    private suspend fun TestScope.restartFlows(helper: NodeTestHelper) {
        helper.runtime.stop()
        helper.runtime.startFlows()
    }

    private suspend fun NodeTestHelper.stored(): KgValue = getNode("n1")!!.context.get("count")

    @Test
    fun `keeps the count in node context under count`() = runTest {
        val helper = started()
        helper.stored() shouldBe KgUndefined
        send(helper)
        send(helper)
        helper.stored() shouldBe KgNumber(2.0)
        helper.unload()
    }

    @Test
    fun `the count continues after a restart of the flows`() = runTest {
        val helper = started()
        send(helper)
        send(helper)
        restartFlows(helper)
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "2", "3") // h1 records across the restart
        helper.unload()
    }

    @Test
    fun `without the option a restart of the flows starts at init again (the package)`() = runTest {
        val helper = started(stateInContext = false)
        send(helper)
        send(helper)
        restartFlows(helper)
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "2", "1")
        helper.getNode("n1")!!.context.keys().shouldBeEmpty()
        helper.unload()
    }

    @Test
    fun `the count is read once and written only when it changes`() = runTest {
        val store = JsonContextStore()
        val helper = load(
            ContribNodes(counterStateInContext = true),
            store.settings(),
            """{"id":"n1","type":"counter","z":"f1","mode":"up","wires":[["h1"]]}"""
        )
        send(helper)
        send(helper, """{"increment":2}""")
        send(helper)
        send(helper, """{"increment":0}""")
        helper.counts() shouldContainExactly listOf("0", "2", "2", "3")
        store.reads shouldContainExactly listOf("count", "countConfig")
        // the first read finds no init setting: it deletes the count and stores the setting
        store.writes shouldContainExactly listOf("count", "countConfig", "count", "count")
        helper.unload()
    }

    @Test
    fun `any edit Node-RED counts as a change starts over, a move, a rewiring or a full deploy does not`() = runTest {
        val helper = started()
        send(helper)
        helper.stored() shouldBe KgNumber(1.0)
        helper.getNode("n1")!!.context.get("countConfig").let { (it as KgObject)["step"] } shouldBe KgNumber(1.0)
        helper.setFlows(contribFlow(counter().replace(""""name":""""", """"x":5,"y":5,"name":""""")))
        send(helper)
        helper.setFlows(contribFlow(counter().replace("""[["h1"]]""", """[["h1"],[]]""")), DeployType.NODES)
        send(helper)
        helper.setFlows(contribFlow(counter().replace(""""step":1""", """"step":5""")), DeployType.NODES)
        send(helper)
        helper.setFlows(contribFlow(counter().replace(""""step":1""", """"step":5,"name":"n"""")))
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "2", "3", "5", "5")
        helper.unload()
    }

    @Test
    fun `an edited counter that got no message before the next restart still starts over`() = runTest {
        val helper = started()
        send(helper)
        send(helper)
        helper.setFlows(contribFlow(counter().replace(""""step":1""", """"step":5""")), DeployType.NODES)
        restartFlows(helper) // the edited instance never read or reset the stored count
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "2", "5")
        helper.unload()
    }

    @Test
    fun `in a new runtime the stored configuration decides`() = runTest {
        val store = JsonContextStore()
        suspend fun run(node: String): List<String> {
            val helper = load(ContribNodes(true), store.settings(), node)
            send(helper)
            return helper.counts().also { helper.unload() }
        }
        run(counter()) shouldContainExactly listOf("1")
        run(counter()) shouldContainExactly listOf("2")
        run(counter().replace(""""name":""""", """"x":3,"name":""""")) shouldContainExactly listOf("3")
        run(counter(init = "10")) shouldContainExactly listOf("11")
    }

    @Test
    fun `starts from the count already in node context, a stored null is NaN`() = runTest {
        val helper = started()
        send(helper)
        helper.getNode("n1")!!.context.set("count", KgNumber(41.0))
        restartFlows(helper)
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "42")
        helper.getNode("n1")!!.context.set("count", KgNull)
        restartFlows(helper)
        send(helper)
        send(helper, """{"reset":true}""") // a NaN count stays NaN until a reset
        (helper.received()[2]["count"] as KgNumber).value.isNaN() shouldBe true
        helper.counts().drop(3) shouldContainExactly listOf("0")
        helper.unload()
    }

    @Test
    fun `a NaN count is kept as null by a JSON store and read back as NaN after a restart`() = runTest {
        val helper = started()
        send(helper, """{"increment":"x"}""") // an error: the count stays 0
        helper.getNode("n1")!!.context.set("count", KgNumber(Double.NaN))
        restartFlows(helper)
        send(helper)
        (helper.received().last()["count"] as KgNumber).value.isNaN() shouldBe true
        helper.unload()
    }

    @Test
    fun `removing the counter deletes its count`() = runTest {
        val helper = started()
        send(helper)
        send(helper)
        helper.setFlows(contribFlow("""{"id":"x","type":"helper","z":"f1"}""")) // without n1
        helper.setFlows(contribFlow(counter()))
        helper.stored() shouldBe KgUndefined
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "2", "1")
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
        val helper = started(storeSettings(failing))
        send(helper, """{"payload":"a"}""")
        send(helper, """{"payload":"b"}""")
        helper.errorTexts() shouldContainExactly listOf("Error: read failed")
        helper.received("hc").map { it.json("payload") } shouldContainExactly listOf("\"a\"")
        helper.counts() shouldContainExactly listOf("1")
        helper.unload()
    }

    @Test
    fun `a failing write is reported after the message was sent`() = runTest {
        val memory = MemoryContextStore()
        val failing = object : ContextStore by memory {
            // the init setting is written once at the first read; only the count fails
            override suspend fun set(scope: String, key: String, value: KgValue) =
                if (key == "count" && value != KgUndefined) error("write failed") else memory.set(scope, key, value)

            override suspend fun set(scope: String, keys: List<String>, values: List<KgValue>) =
                keys.forEachIndexed { i, key -> set(scope, key, values[i]) }
        }
        val helper = started(storeSettings(failing))
        send(helper)
        send(helper)
        helper.counts() shouldContainExactly listOf("1", "2")
        helper.errorTexts() shouldContainExactly listOf("Error: write failed", "Error: write failed")
        helper.unload()
    }

    private fun storeSettings(store: ContextStore) = KgObject().also { s ->
        s["contextStorage"] = KgObject().also { c ->
            c["default"] = KgObject().also { it["module"] = KgOpaque(ContextStoreFactory { store }) }
        }
    }
}
