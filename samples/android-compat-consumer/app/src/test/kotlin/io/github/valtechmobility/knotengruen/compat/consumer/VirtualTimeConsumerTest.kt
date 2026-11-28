package io.github.valtechmobility.knotengruen.compat.consumer

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KnotengruenTimeZone
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.common.InjectNode
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.testing.TestNodes
import io.github.valtechmobility.knotengruen.runtime.embed.testing.runAtCurrentTime
import io.github.valtechmobility.knotengruen.runtime.embed.testing.virtualTime
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The published test support (knotengruen-runtime-embed-testing) in the Android consumer's unit tests. */
class VirtualTimeConsumerTest {
    private val flows = """[
        {"id":"t1","type":"tab"},
        {"id":"i1","type":"inject","z":"t1","repeat":"1","props":[{"p":"payload","v":"tick","vt":"str"}],
         "wires":[["c1"]]},
        {"id":"src","type":"test","z":"t1","wires":[["c1"]]},
        {"id":"c1","type":"change","z":"t1","rules":[{"t":"set","p":"topic","pt":"msg","to":"seen","tot":"str"}],
         "wires":[["out"]]},
        {"id":"out","type":"test","z":"t1","wires":[]}
    ]"""

    @Test
    fun ticksAndSentMessagesArriveInVirtualTime() = runTest {
        val testNodes = TestNodes()
        val knotengruen = Knotengruen {
            nodes(CommonNodes, FunctionNodes, testNodes)
            nodeTypes(InjectNode.type(KnotengruenTimeZone.of("Europe/Berlin")))
            virtualTime(testScheduler, startMillis = 1_700_000_000_000)
        }
        try {
            testScheduler.runAtCurrentTime {
                knotengruen.setFlows(flows)
                knotengruen.start()
            }
            testNodes.send("src", KgObject().also { it["payload"] = KgString("sent") })
            advanceTimeBy(2_500)
            assertEquals(
                listOf("sent/seen", "tick/seen", "tick/seen"),
                testNodes.messages("out").map { it["payload"].toJsString() + "/" + it["topic"].toJsString() }
            )
        } finally {
            knotengruen.close()
        }
    }
}
