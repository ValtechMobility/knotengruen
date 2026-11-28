package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.runtime.EN_US
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeLog
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeSettings
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * The admin-facing context access (editor Context Data sidebar): Node-RED's `listStores()`,
 * `getContext(id)` lookups that do not create contexts, and the node → context id mapping of
 * `runtime/lib/api/context.js`.
 */
class ContextInspectorTest {
    private val flows = """[{"id":"t1","type":"tab"},
        {"id":"1","x":10,"y":10,"z":"t1","type":"test","wires":[]},
        {"id":"2","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[]},
        {"id":"cfg","type":"test"},
        {"id":"sf1","type":"subflow","name":"Subflow","in":[{"wires":[{"id":"sf1-1"}]}],"out":[]},
        {"id":"sf1-1","type":"test","z":"sf1","x":10,"y":10,"wires":[]}]"""

    @Test
    fun listsTheStoresInConfigurationOrder() = runTest {
        val f = fixture(
            """{"contextStorage":{"b":{"module":"memory"},"a":{"module":"memory"},"default":"a"}}"""
        )
        f.runtime.start(flowOf(flows))
        f.runtime.contextInspector!!.listStores() shouldBe ContextStoreList("a", listOf("b", "a"))
    }

    @Test
    fun mapsNodesToTheirContextIdsLikeTheAdminApi() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(flows))
        f.runtime.nodeContextId("1") shouldBe "1:t1"
        // a subflow instance node shows its subflow's flow context
        f.runtime.nodeContextId("2") shouldBe "2"
        f.runtime.nodeContextId("2-sf1-1") shouldBe "sf1-1:2"
        f.runtime.nodeContextId("cfg") shouldBe "cfg"
        // the template node itself does not run
        assertNull(f.runtime.nodeContextId("sf1-1"))
        assertNull(f.runtime.nodeContextId("nope"))
    }

    @Test
    fun inspectsRegisteredContextsWithParentAndSeed() = runTest {
        val f = fixture("""{"functionGlobalContext":{"seed":1}}""")
        f.runtime.start(flowOf(flows))
        f["1"].nodeEnv.context.set("count", KgNumber(5.0))
        f["1"].nodeEnv.context.flow.set("f", KgString("tab"))
        f["2-sf1-1"].nodeEnv.context.flow.set("inSub", KgNumber(7.0))
        val inspector = f.runtime.contextInspector!!
        inspector.inspect("1:t1").get("count") shouldBe KgNumber(5.0)
        inspector.inspect("1:t1").keys("memory") shouldContainExactly listOf("count")
        inspector.inspect("t1").get("f") shouldBe KgString("tab")
        inspector.inspect("2").get("inSub") shouldBe KgNumber(7.0)
        inspector.inspect("2").get("\$parent.f") shouldBe KgString("tab")
        inspector.inspect("global").get("seed") shouldBe KgNumber(1.0)
        inspector.inspect("global").keys("memory") shouldContainExactly listOf("seed")
    }

    @Test
    fun inspectingAnUnknownIdDoesNotCreateAContext() = runTest {
        val f = fixture()
        f.runtime.start(flowOf(flows))
        val inspector = f.runtime.contextInspector!!
        val detached = inspector.inspect("nope")
        detached.get("x") shouldBe KgUndefined
        detached.get("\$parent.x") shouldBe KgUndefined
        detached.keys("memory") shouldContainExactly emptyList()
        // not registered: every lookup gives a new detached scope ...
        inspector.inspect("nope") shouldNotBeSameInstanceAs detached
        // ... while a node's own context, once created, is the registered one
        val created = f["1"].nodeEnv.context
        inspector.inspect("1:t1") shouldBeSameInstanceAs created
    }

    @Test
    fun aDetachedScopeReadsAndDeletesStoredValues() = runTest {
        val manager = ContextManager(
            RuntimeSettings(KgObject()),
            RuntimeLog(),
            EN_US
        )
        manager.load()
        // writes through a detached scope go to the store under that id
        manager.inspect("n:f").set("a", KgNumber(1.0))
        manager.inspect("n:f").get("a") shouldBe KgNumber(1.0)
        manager.nodeContext("n", "f").get("a") shouldBe KgNumber(1.0)
        manager.inspect("n:f").set("a", KgUndefined)
        manager.inspect("n:f").keys("memory") shouldContainExactly emptyList()
    }
}
