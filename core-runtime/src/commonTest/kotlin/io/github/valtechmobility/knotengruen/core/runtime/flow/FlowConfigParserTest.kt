// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ports of `flows/util_spec.js` `#parseConfig` and `#diffNodes`. */
class FlowConfigParserTest {
    private val known = setOf("test", "sf1", "link in", "link out")
    private fun parse(json: String) = FlowConfigParser.parse(KgJson.parse(json) as KgArray) { it in known }

    private fun assertJson(expected: String, actual: KgValue) {
        val e = KgJson.parse(expected)
        assertTrue(e.deepEquals(actual), "expected $expected\nactual   ${KgJson.stringify(actual)}")
    }

    @Test
    fun `parses a single-tab flow`() {
        val parsed =
            parse("""[{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"t1","type":"tab"}]""")
        assertJson(
            """{"allNodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},"t1":{"id":"t1","type":"tab"}},"subflows":{},"configs":{},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"groups":{},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]}}}},"missingTypes":[]}""",
            parsed.raw
        )
    }

    @Test
    fun `parses a single-tab flow with global config node`() {
        val parsed =
            parse(
                """[{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","foo":"cn", "wires":[]},{"id":"cn","type":"test"},{"id":"t1","type":"tab"}]"""
            )
        assertJson(
            """{"allNodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","foo":"cn","wires":[]},"cn":{"id":"cn","type":"test"},"t1":{"id":"t1","type":"tab"}},"subflows":{},"configs":{"cn":{"id":"cn","type":"test","_users":["t1-1"]}},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"groups":{},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","foo":"cn","wires":[]}}}},"missingTypes":[]}""",
            parsed.raw
        )
    }

    @Test
    fun `parses a multi-tab flow`() {
        val parsed =
            parse(
                """[{"id":"t1","type":"tab"},{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"t2","type":"tab"},{"id":"t2-1","x":10,"y":10,"z":"t2","type":"test","wires":[]}]"""
            )
        assertJson(
            """{"allNodes":{"t1":{"id":"t1","type":"tab"},"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},"t2":{"id":"t2","type":"tab"},"t2-1":{"id":"t2-1","x":10,"y":10,"z":"t2","type":"test","wires":[]}},"subflows":{},"configs":{},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"groups":{},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]}}},"t2":{"id":"t2","type":"tab","subflows":{},"configs":{},"groups":{},"nodes":{"t2-1":{"id":"t2-1","x":10,"y":10,"z":"t2","type":"test","wires":[]}}}},"missingTypes":[]}""",
            parsed.raw
        )
    }

    @Test
    fun `parses a subflow flow`() {
        val parsed =
            parse(
                """[{"id":"t1","type":"tab"},{"id":"t1-1","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[]},{"id":"sf1","type":"subflow"},{"id":"sf1-1","x":10,"y":10,"z":"sf1","type":"test","wires":[]}]"""
            )
        assertJson(
            """{"allNodes":{"t1":{"id":"t1","type":"tab"},"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[]},"sf1":{"id":"sf1","type":"subflow"},"sf1-1":{"id":"sf1-1","x":10,"y":10,"z":"sf1","type":"test","wires":[]}},"subflows":{"sf1":{"id":"sf1","type":"subflow","configs":{},"groups":{},"nodes":{"sf1-1":{"id":"sf1-1","x":10,"y":10,"z":"sf1","type":"test","wires":[]}},"instances":[{"id":"t1-1","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[],"subflow":"sf1"}]}},"configs":{},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"groups":{},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"subflow:sf1","wires":[],"subflow":"sf1"}}}},"missingTypes":[]}""",
            parsed.raw
        )
    }

    @Test
    fun `parses a flow with a missing type`() {
        val parsed =
            parse(
                """[{"id":"t1","type":"tab"},{"id":"t1-1","x":10,"y":10,"z":"t1","type":"sf1","wires":[]},{"id":"t1-2","x":10,"y":10,"z":"t1","type":"missing","wires":[]}]"""
            )
        assertEquals(listOf("missing"), parsed.missingTypes)
        assertJson(
            """{"allNodes":{"t1":{"id":"t1","type":"tab"},"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"sf1","wires":[]},"t1-2":{"id":"t1-2","x":10,"y":10,"z":"t1","type":"missing","wires":[]}},"subflows":{},"configs":{},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"groups":{},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"sf1","wires":[]},"t1-2":{"id":"t1-2","x":10,"y":10,"z":"t1","type":"missing","wires":[]}}}},"missingTypes":["missing"]}""",
            parsed.raw
        )
    }

    @Test
    fun `parses a flow with a missing flow`() {
        val parsed =
            parse(
                """[{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","foo":"cn", "wires":[]},{"id":"cn","type":"test"}]"""
            )
        assertJson(
            """{"allNodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","foo":"cn","wires":[]},"cn":{"id":"cn","type":"test"}},"subflows":{},"configs":{"cn":{"id":"cn","type":"test","_users":["t1-1"]}},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","foo":"cn","wires":[]}}}},"missingTypes":[]}""",
            parsed.raw
        )
    }

    @Test
    fun `parses a flow including a group`() {
        val parsed =
            parse(
                """[{"id":"t1","type":"tab"},{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},{"id":"g1","type":"group","z":"t1"}]"""
            )
        assertJson(
            """{"allNodes":{"t1":{"id":"t1","type":"tab"},"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]},"g1":{"id":"g1","type":"group","z":"t1"}},"subflows":{},"configs":{},"flows":{"t1":{"id":"t1","type":"tab","subflows":{},"configs":{},"groups":{"g1":{"id":"g1","type":"group","z":"t1"}},"nodes":{"t1-1":{"id":"t1-1","x":10,"y":10,"z":"t1","type":"test","wires":[]}}}},"missingTypes":[]}""",
            parsed.raw
        )
    }

    @Test
    fun `rebuilds link out wires from link out and link in links`() {
        val parsed = parse(
            """[{"id":"t1","type":"tab"},
            {"id":"lo","type":"link out","z":"t1","x":1,"y":1,"links":["li1"],"wires":[]},
            {"id":"li1","type":"link in","z":"t1","x":1,"y":1,"links":["lo"],"wires":[]},
            {"id":"li2","type":"link in","z":"t1","x":1,"y":1,"links":["lo"],"wires":[]}]"""
        )
        assertJson("""[["li1","li2"]]""", parsed.flows.getValue("t1").nodes.getValue("lo")["wires"])
    }

    @Test
    fun `diffNodes - handles a null old node`() = assertTrue(FlowConfigParser.diffNodes(null, obj("{}")))

    @Test
    fun `diffNodes - ignores x-y changes`() {
        assertEquals(false, FlowConfigParser.diffNodes(obj("""{"x":10,"y":10}"""), obj("""{"x":20,"y":10}""")))
        assertEquals(false, FlowConfigParser.diffNodes(obj("""{"x":10,"y":10}"""), obj("""{"x":10,"y":20}""")))
    }

    @Test
    fun `diffNodes - ignores wiring changes`() =
        assertEquals(false, FlowConfigParser.diffNodes(obj("""{"wires":[]}"""), obj("""{"wires":[1,2,3]}""")))

    @Test
    fun `diffNodes - spots existing property changes`() {
        listOf(
            """{"a":"foo"}""" to """{"a":"bar"}""",
            """{"a":0}""" to """{"a":1}""",
            """{"a":true}""" to """{"a":false}""",
            """{"a":true}""" to """{"a":1}""",
            """{"a":false}""" to """{"a":0}""",
            """{"a":[0,1,2]}""" to """{"a":[0,2,3]}""",
            """{"a":{"a":[0,1,2]}}""" to """{"a":{"a":[0,2,3]}}""",
            """{"a":{"a":[0,1,2]}}""" to """{"a":{"b":[0,1,2]}}""",
            """{"a":"foo"}""" to """{"a":"foo","b":"bar"}""",
            """{"a":"foo","b":"bar"}""" to """{"a":"foo"}"""
        ).forEach { (a, b) -> assertTrue(FlowConfigParser.diffNodes(obj(a), obj(b)), "$a vs $b") }
        assertEquals(
            false,
            FlowConfigParser.diffNodes(
                obj("""{"type":"group","w":1,"nodes":[]}"""),
                obj("""{"type":"group","w":2,"nodes":["a"]}""")
            )
        )
    }

    private fun obj(json: String) = KgJson.parse(json) as KgObject
}
