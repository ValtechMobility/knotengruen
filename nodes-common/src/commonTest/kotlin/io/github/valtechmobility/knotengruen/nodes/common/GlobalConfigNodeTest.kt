// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.common

import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.testkit.NodeTestHelper
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/**
 * Port of `test/nodes/core/common/91-global-config_spec.js`.
 * Skipped: `should evaluate a global environment variable that is a JSONata value` (JSONata is deferred).
 */
class GlobalConfigNodeTest {
    @Test
    fun `should be loaded`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(listOf(GlobalConfigNode.type), """[{"id":"n1","type":"global-config","name":"XYZ"}]""")
        helper.getNode("n1")!!.name shouldBe "XYZ"
        helper.unload()
    }

    @Test
    fun `should access global environment variable`() = runTest {
        val helper = NodeTestHelper(this)
        helper.load(
            listOf(GlobalConfigNode.type, InjectNode.type),
            """[{"id":"n1","type":"global-config","name":"XYZ","env":[{"name":"X","type":"string","value":"foo"}]},
               {"id":"n2","type":"inject","topic":"t1","payload":"X","payloadType":"env","wires":[["n3"]],"z":"flow"},
               {"id":"n3","type":"helper"}]"""
        )
        helper.getNode("n2")!!.receive()
        helper.helperNode("n3").awaitMessage()["payload"] shouldBe KgString("foo")
        helper.unload()
    }
}
