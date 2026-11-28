// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NodeConfigTest {
    @Test
    fun exposesCommonFields() {
        val c =
            NodeConfig(
                KgJson.parse(
                    """{"id":"n1","type":"inject","z":"f1","g":"g1","name":"","_alias":"a","wires":[["a","b"],[]],"x":1}"""
                ) as KgObject
            )
        assertEquals("n1", c.id)
        assertEquals("inject", c.type)
        assertEquals("f1", c.z)
        assertEquals("g1", c.g)
        assertNull(c.name, "empty name is treated as unset")
        assertEquals("a", c.alias)
        assertEquals(listOf(listOf("a", "b"), emptyList()), c.wires)
        assertEquals(KgNumber(1.0), c["x"])
        assertNull(c.string("x"))
    }

    @Test
    fun missingWiresIsEmpty() {
        assertEquals(emptyList(), NodeConfig(KgJson.parse("""{"id":"n","type":"t"}""") as KgObject).wires)
    }
}
