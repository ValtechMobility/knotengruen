// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.ConfigChange
import io.github.valtechmobility.knotengruen.core.model.ConfigChange.CHANGED
import io.github.valtechmobility.knotengruen.core.model.ConfigChange.UNCHANGED
import io.github.valtechmobility.knotengruen.core.model.ConfigChange.UNKNOWN
import io.github.valtechmobility.knotengruen.core.runtime.DeployType
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeFixture
import io.github.valtechmobility.knotengruen.core.runtime.fixture
import io.github.valtechmobility.knotengruen.core.runtime.flowOf
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** R-CORE-24: `NodeEnv.configChange` follows Node-RED's `diffConfigs`. */
class ConfigChangeTest {
    private fun flows(
        foo2: String = "a",
        x2: Int = 10,
        wires1: String = """[["2"]]""",
        tabEnv: String = "[]",
        extra: String = "",
    ) = flowOf(
        """[{"id":"t1","type":"tab","env":$tabEnv},
        {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":$wires1},
        {"id":"2","x":$x2,"y":10,"z":"t1","type":"test","foo":"$foo2","wires":[["3"]]},
        {"id":"3","x":10,"y":10,"z":"t1","type":"test","foo":"a","wires":[]}$extra]"""
    )

    private fun RuntimeFixture.changes(vararg ids: String): List<ConfigChange> = ids.map { probe[it].createdWith }

    @Test
    fun `the first flows of a runtime are UNKNOWN, restarts without a change UNCHANGED`() = runTest {
        val f = fixture()
        f.runtime.start(flows())
        f.changes("1", "2", "3") shouldBe listOf(UNKNOWN, UNKNOWN, UNKNOWN)
        f.runtime.stop()
        f.runtime.startFlows()
        f.changes("1", "2", "3") shouldBe listOf(UNCHANGED, UNCHANGED, UNCHANGED)
        f.runtime.setFlows(flows()) // full deploy of unchanged nodes
        f.changes("1", "2", "3") shouldBe listOf(UNCHANGED, UNCHANGED, UNCHANGED)
        f.runtime.stop()
    }

    @Test
    fun `a changed property makes the node CHANGED, a move or rewiring does not`() = runTest {
        val f = fixture()
        f.runtime.start(flows())
        f.runtime.setFlows(flows(foo2 = "b"))
        f.changes("1", "2", "3") shouldBe listOf(UNCHANGED, CHANGED, UNCHANGED)
        f.runtime.setFlows(flows(foo2 = "b", x2 = 99, wires1 = """[["3"]]"""))
        f.changes("1", "2", "3") shouldBe listOf(UNCHANGED, UNCHANGED, UNCHANGED)
        f.runtime.setFlows(flows(foo2 = "c"), type = DeployType.NODES)
        f.probe["2"].createdWith shouldBe CHANGED
        f.runtime.stop()
    }

    @Test
    fun `added nodes are UNKNOWN, nodes of a tab whose env changed CHANGED`() = runTest {
        val f = fixture()
        f.runtime.start(flows())
        f.runtime.setFlows(flows(extra = """,""" + """{"id":"4","x":1,"y":1,"z":"t1","type":"test","wires":[]}"""))
        f.changes("1", "4") shouldBe listOf(UNCHANGED, UNKNOWN) // a new node: no previous configuration
        f.runtime.setFlows(
            flows(
                tabEnv = """[{"name":"A","value":"1","type":"str"}]""",
                extra =
                """,""" + """{"id":"4","x":1,"y":1,"z":"t1","type":"test","wires":[]}"""
            )
        )
        f.changes("1", "2", "3", "4") shouldBe listOf(CHANGED, CHANGED, CHANGED, CHANGED)
        f.runtime.stop()
    }

    @Test
    fun `a change deployed while the flows are stopped is seen when they start`() = runTest {
        val f = fixture()
        f.runtime.setFlows(flows())
        f.runtime.setFlows(flows(foo2 = "b"))
        f.runtime.startFlows()
        f.changes("1", "2") shouldBe listOf(UNKNOWN, CHANGED)
        f.runtime.stop()
        f.runtime.setFlows(flows(foo2 = "c"))
        f.runtime.startFlows()
        f.changes("1", "2") shouldBe listOf(UNCHANGED, CHANGED)
        f.runtime.stop()
    }

    @Test
    fun `members of a changed group are CHANGED`() = runTest {
        fun groupFlows(name: String) = flowOf(
            """[{"id":"t1","type":"tab"},{"id":"g1","type":"group","z":"t1","name":"$name","nodes":["1"]},
            {"id":"1","x":10,"y":10,"z":"t1","g":"g1","type":"test","wires":[]},
            {"id":"2","x":10,"y":10,"z":"t1","type":"test","wires":[]}]"""
        )
        val f = fixture()
        f.runtime.start(groupFlows("G"))
        f.runtime.setFlows(groupFlows("H"))
        f.changes("1", "2") shouldBe listOf(CHANGED, UNCHANGED)
        f.runtime.stop()
    }

    @Test
    fun `nodes of subflow instances follow a change of the template`() = runTest {
        fun sfFlows(foo: String, other: String = "a") = flowOf(
            """[{"id":"t1","type":"tab"},
            {"id":"sf1","type":"subflow","name":"S","in":[],"out":[]},
            {"id":"n","x":1,"y":1,"z":"sf1","type":"test","foo":"$foo","wires":[]},
            {"id":"i1","x":1,"y":1,"z":"t1","type":"subflow:sf1","wires":[]},
            {"id":"2","x":10,"y":10,"z":"t1","type":"test","foo":"$other","wires":[]}]"""
        )
        val f = fixture()
        f.runtime.start(sfFlows("a"))
        f.changes("i1-n") shouldBe listOf(UNKNOWN)
        f.runtime.setFlows(sfFlows("a", other = "b"))
        f.changes("i1-n", "2") shouldBe listOf(UNCHANGED, CHANGED)
        f.runtime.setFlows(sfFlows("b", other = "b"))
        f.changes("i1-n", "2") shouldBe listOf(CHANGED, UNCHANGED)
        f.runtime.stop()
    }

    @Test
    fun `diffedProperties are the deployed definition without x, y and wires, with env references unresolved`() =
        runTest {
            val f = fixture(env = mapOf("SECRET" to "s3cret"))
            f.runtime.start(
                flowOf(
                    """[{"id":"t1","type":"tab"},
                    {"id":"1","x":10,"y":10,"z":"t1","type":"test","foo":"${'$'}{SECRET}","wires":[]}]"""
                )
            )
            val config = f.probe["1"].config
            config["foo"] shouldBe io.github.valtechmobility.knotengruen.core.model.KgString("s3cret")
            io.github.valtechmobility.knotengruen.core.model.KgJson.stringify(config.diffedProperties()) shouldBe
                """{"id":"1","z":"t1","type":"test","foo":"${'$'}{SECRET}"}"""
            config.sameDiffedProperties(config.diffedProperties()) shouldBe true
            config.sameDiffedProperties(io.github.valtechmobility.knotengruen.core.model.KgObject()) shouldBe false
            f.runtime.stop()
        }
}
