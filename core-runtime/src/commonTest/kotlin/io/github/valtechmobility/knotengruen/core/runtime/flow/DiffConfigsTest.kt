// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/** Ports of `flows/util_spec.js` `#diffConfigs` (the mutation of each JS case is applied to the second JSON). */
class DiffConfigsTest {
    private fun parse(json: String) = FlowConfigParser.parse(KgJson.parse(json) as KgArray) { true }

    private fun diff(old: String, new: String): DeployDiff = FlowConfigParser.diffConfigs(parse(old), parse(new))

    private fun DeployDiff.check(
        added: List<String> = emptyList(),
        changed: List<String> = emptyList(),
        removed: List<String> = emptyList(),
        rewired: List<String> = emptyList(),
        linked: List<String>? = emptyList(),
    ) {
        this.added.sorted() shouldBe added
        this.changed.sorted() shouldBe changed
        this.removed.sorted() shouldBe removed
        this.rewired.sorted() shouldBe rewired
        if (linked != null) this.linked.sorted() shouldBe linked
    }

    @Test
    fun `handles an identical configuration`() {
        val config = """[{"id":"123","type":"test","foo":"a","wires":[]}]"""
        diff(config, config).check()
    }

    @Test
    fun `handles a missing old configuration`() {
        val d = FlowConfigParser.diffConfigs(
            null,
            parse("""[{"id":"t","type":"tab"},{"id":"1","z":"t","type":"test","wires":[]}]""")
        )
        d.added shouldBe listOf("1", "t")
        d.changed shouldBe listOf("t")
    }

    @Test
    fun `identifies nodes with changed properties, including downstream linked`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[[1]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"b","wires":[]},{"id":"2","type":"test","bar":"b","wires":[[1]]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(changed = listOf("1"), linked = listOf("2"))
    }

    @Test
    fun `identifies nodes with changed properties, including upstream linked`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"c","wires":[["1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(changed = listOf("2"), linked = listOf("1"))
    }

    @Test
    fun `identifies nodes with changed credentials, including downstream linked`() {
        diff(
            """[{"id":"1","type":"test","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","wires":[],"credentials":{}},{"id":"2","type":"test","bar":"b","wires":[["1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(changed = listOf("1"), linked = listOf("2"))
    }

    @Test
    fun `identifies nodes with changed wiring`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["3"]]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(rewired = listOf("2"), linked = listOf("1", "3"))
    }

    @Test
    fun `identifies nodes with changed wiring - second connection added`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["1","1"]]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(rewired = listOf("2"), linked = listOf("1"))
    }

    @Test
    fun `identifies nodes with changed wiring - node connected`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[[]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"a","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[[],"3"]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(rewired = listOf("2"), linked = listOf("1", "3"))
    }

    @Test
    fun `identifies new nodes`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"3","type":"test","foo":"a","wires":[]},{"id":"2","type":"test","bar":"b","wires":[["1"]]}]"""
        ).check(added = listOf("2"), linked = listOf("1"))
    }

    @Test
    fun `identifies deleted nodes`() {
        diff(
            """[{"id":"1","type":"test","foo":"a","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[["3"]]},{"id":"3","type":"test","foo":"a","wires":[]}]""",
            """[{"id":"1","type":"test","foo":"a","wires":[]},{"id":"3","type":"test","foo":"a","wires":[]}]"""
        ).check(removed = listOf("2"), rewired = listOf("1"), linked = listOf("3"))
    }

    @Test
    fun `identifies config nodes changes, node-config`() {
        diff(
            """[{"id":"1","type":"test","foo":"configNode","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[["3"]]},{"id":"3","type":"test","foo":"a","wires":[]},{"id":"configNode","type":"testConfig"}]""",
            """[{"id":"1","type":"test","foo":"configNode","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[["3"]]},{"id":"3","type":"test","foo":"a","wires":[]},{"id":"configNode","type":"testConfig","foo":"bar"}]"""
        ).check(changed = listOf("1", "configNode"), linked = listOf("2", "3"))
    }

    @Test
    fun `identifies config nodes changes, node-config-config`() {
        diff(
            """[{"id":"1","type":"test","foo":"configNode1","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[["3"]]},{"id":"3","type":"test","foo":"a","wires":[]},{"id":"configNode1","foo":"configNode2","type":"testConfig"},{"id":"configNode2","type":"testConfig"}]""",
            """[{"id":"1","type":"test","foo":"configNode1","wires":[["2"]]},{"id":"2","type":"test","bar":"b","wires":[["3"]]},{"id":"3","type":"test","foo":"a","wires":[]},{"id":"configNode1","foo":"configNode2","type":"testConfig"},{"id":"configNode2","type":"testConfig","foo":"bar"}]"""
        ).check(changed = listOf("1", "configNode1", "configNode2"), linked = listOf("2", "3"))
    }

    private val sfBase = """{"id":"1","type":"test","wires":[["2"]]},{"id":"2","type":"subflow:sf1","wires":[["3"]]""" +
        """},{"id":"3","type":"test","wires":[]}"""

    @Test
    fun `marks a parent subflow as changed for an internal property change`() {
        diff(
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","foo":"a","wires":[]},{"id":"4","type":"subflow:sf1","wires":[]}]""",
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","foo":"b","wires":[]},{"id":"4","type":"subflow:sf1","wires":[]}]"""
        ).check(changed = listOf("2", "4", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal wiring change`() {
        diff(
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","wires":[]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]}]""",
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","wires":[["sf1-2"]]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]}]"""
        ).check(changed = listOf("2", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal node add`() {
        diff(
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","wires":[]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]}]""",
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","wires":[]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]},{"id":"sf1-3","z":"sf1","type":"test","wires":[]}]"""
        ).check(changed = listOf("2", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal node delete`() {
        diff(
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","wires":[]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]}]""",
            """[$sfBase,{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"test","wires":[]}]"""
        ).check(changed = listOf("2", "sf1"), removed = listOf("sf1-2"), linked = listOf("1", "3"))
    }

    private fun sfIo(inWires: String, outWires: String) =
        """{"id":"sf1","type":"subflow","in":[{"wires":$inWires}],"out":[{"wires":$outWires}]},{"id":"sf1-1","z":"sf1","type":"test","wires":[]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]}"""

    private val sfIn = """[{"id":"sf1-1"}]"""
    private val sfOut = """[{"id":"sf1-2","port":0}]"""

    @Test
    fun `marks a parent subflow as changed for an internal subflow wiring change - input removed`() {
        diff("[$sfBase,${sfIo(sfIn, sfOut)}]", "[$sfBase,${sfIo("[]", sfOut)}]")
            .check(changed = listOf("2", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal subflow wiring change - input added`() {
        diff("[$sfBase,${sfIo(sfIn, sfOut)}]", "[$sfBase,${sfIo("""[{"id":"sf1-1"},{"id":"sf1-2"}]""", sfOut)}]")
            .check(changed = listOf("2", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal subflow wiring change - output added`() {
        diff(
            "[$sfBase,${sfIo(sfIn, sfOut)}]",
            "[$sfBase,${sfIo(sfIn, """[{"id":"sf1-2","port":0},{"id":"sf1-2","port":0}]""")}]"
        )
            .check(changed = listOf("2", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal subflow wiring change - output removed`() {
        diff("[$sfBase,${sfIo(sfIn, sfOut)}]", "[$sfBase,${sfIo(sfIn, "[]")}]")
            .check(changed = listOf("2", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for a global config node change`() {
        val sf = """{"id":"sf1","type":"subflow"},{"id":"sf1-1","z":"sf1","prop":"configNode","type":"test","wires"""" +
            """:[]},{"id":"sf1-2","z":"sf1","type":"test","wires":[]}"""
        diff(
            """[$sfBase,$sf,{"id":"configNode","a":"foo","type":"test","wires":[]}]""",
            """[$sfBase,$sf,{"id":"configNode","a":"bar","type":"test","wires":[]}]"""
        ).check(changed = listOf("2", "configNode", "sf1"), linked = listOf("1", "3"))
    }

    @Test
    fun `marks a parent subflow as changed for an internal subflow instance change`() {
        val sf = """{"id":"sf1","type":"subflow"},{"id":"sf2","type":"subflow"},{"id":"sf1-1","z":"sf1","type":"tes""" +
            """t","wires":[]},{"id":"sf1-2","z":"sf1","type":"subflow:sf2","wires":[]},{"id":"sf2-1","z":"sf2","ty""" +
            """pe":"test","wires":[]}"""
        diff(
            """[$sfBase,$sf,{"id":"sf2-2","z":"sf2","type":"test","wires":[]}]""",
            """[$sfBase,$sf,{"id":"sf2-2","z":"sf2","type":"test","wires":[],"a":"bar"}]"""
        ).check(changed = listOf("2", "sf1", "sf2"), linked = listOf("1", "3"))
    }

    @Test
    fun `ignores tab changes that are immaterial`() {
        diff(
            """[{"id":"1","type":"tab","label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"}]""",
            """[{"id":"1","type":"tab","label":"barney"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"}]"""
        ).check(linked = null)
    }

    @Test
    fun `marks a deleted tab as removed`() {
        diff(
            """[{"id":"f1","type":"tab","label":"fred"},{"id":"n1","type":"test","bar":"b","wires":[["1"]],"z":"f1"},{"id":"f2","type":"tab","label":"fred"},{"id":"n2","type":"test","bar":"b","wires":[["1"]],"z":"f2"}]""",
            """[{"id":"f1","type":"tab","label":"fred"},{"id":"n1","type":"test","bar":"b","wires":[["1"]],"z":"f1"}]"""
        ).check(removed = listOf("f2", "n2"), linked = null)
    }

    @Test
    fun `marks all nodes as added when tab state changes disabled to enabled`() {
        diff(
            """[{"id":"1","type":"tab","disabled":true,"label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"},{"id":"3","type":"test"}]""",
            """[{"id":"1","type":"tab","disabled":false,"label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"},{"id":"3","type":"test"}]"""
        ).check(added = listOf("1", "2"), linked = null)
    }

    @Test
    fun `marks all nodes as removed when tab state changes enabled to disabled`() {
        diff(
            """[{"id":"1","type":"tab","disabled":false,"label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"},{"id":"3","type":"test"}]""",
            """[{"id":"1","type":"tab","disabled":true,"label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"},{"id":"3","type":"test"}]"""
        ).check(removed = listOf("1", "2"), linked = null)
    }

    @Test
    fun `marks a node as removed when its state changes enabled to disabled`() {
        diff(
            """[{"id":"1","type":"tab","disabled":false,"label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1"},{"id":"3","type":"test"}]""",
            """[{"id":"1","type":"tab","disabled":false,"label":"fred"},{"id":"2","type":"test","bar":"b","wires":[["1"]],"z":"1","d":true},{"id":"3","type":"test"}]"""
        ).check(changed = listOf("1", "2"), removed = listOf("2"), linked = null)
    }

    @Test
    fun `marks group members, nested groups, env-changed tabs and global-config changes`() {
        val d = diff(
            """[{"id":"t","type":"tab","env":[]},{"id":"g1","type":"group","z":"t","nodes":["n1","g2"],"name":"a"},
               {"id":"g2","type":"group","z":"t","g":"g1","nodes":["n2"]},{"id":"n1","type":"test","z":"t","g":"g1","wires":[]},
               {"id":"n2","type":"test","z":"t","g":"g2","wires":[]},{"id":"gc","type":"global-config","env":[]}]""",
            """[{"id":"t","type":"tab","env":[{"name":"a","value":"b","type":"str"}]},{"id":"g1","type":"group","z":"t","nodes":["n1","g2"],"name":"b"},
               {"id":"g2","type":"group","z":"t","g":"g1","nodes":["n2"]},{"id":"n1","type":"test","z":"t","g":"g1","wires":[]},
               {"id":"n2","type":"test","z":"t","g":"g2","wires":[]},{"id":"gc","type":"global-config","env":[{"name":"x","value":"1","type":"str"}]}]"""
        )
        d.changed.sorted() shouldBe listOf("g1", "g2", "gc", "n1", "n2", "t")
        d.flowChanged shouldBe listOf("t")
        d.globalConfigChanged shouldBe true
    }

    @Test
    fun `a node referencing a group is not changed if its group did not change`() {
        val d = diff(
            """[{"id":"t","type":"tab"},{"id":"g1","type":"group","z":"t","name":"a"},{"id":"n1","type":"test","z":"t","g":"g1","wires":[]},{"id":"n2","type":"test","z":"t","wires":[]}]""",
            """[{"id":"t","type":"tab"},{"id":"g1","type":"group","z":"t","name":"b"},{"id":"n1","type":"test","z":"t","g":"g1","wires":[]},{"id":"n2","type":"test","z":"t","g":"g1","wires":[]}]"""
        )
        d.changed.sorted() shouldBe listOf("g1", "n2", "t")
    }
}
