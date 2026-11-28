// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull

/** Additive runtime hooks used by the embedding API. */
class EmbedSupportTest {
    private fun deployEvents(f: RuntimeFixture): MutableList<KgObject> {
        val events = mutableListOf<KgObject>()
        f.runtime.events.on("runtime-event") { e ->
            if ((e as KgObject)["id"] ==
                KgString("runtime-deploy")
            ) {
                events += e
            }
        }
        return events
    }

    @Test
    fun `setFlows with a revision emits runtime-deploy with it also when not started`() = runTest {
        val f = fixture()
        val events = deployEvents(f)
        f.runtime.setFlows(flowOf("""[{"id":"t1","type":"tab"}]"""), revision = "r1")
        events.size shouldBe 1
        (events[0]["payload"] as KgObject)["revision"] shouldBe KgString("r1")
        f.runtime.startFlows()
        f.runtime.setFlows(flowOf("""[{"id":"t1","type":"tab"}]"""), revision = "r2")
        events.size shouldBe 2
        (events[1]["payload"] as KgObject)["revision"] shouldBe KgString("r2")
        f.runtime.comms.retained().last { it.topic == "notification/runtime-deploy" }.data.let {
            (it as KgObject)["revision"] shouldBe KgString("r2")
        }
        f.runtime.close()
    }

    @Test
    fun `setFlows without a revision keeps the previous behaviour`() = runTest {
        val f = fixture()
        val events = deployEvents(f)
        f.runtime.setFlows(flowOf("""[{"id":"t1","type":"tab"}]"""))
        events.size shouldBe 0
        f.runtime.close()
    }

    @Test
    fun `uncaught node errors carry the message in the log entry`() = runTest {
        val f = fixture()
        f.runtime.start(flowOf("""[{"id":"t1","type":"tab"},{"id":"n","z":"t1","type":"testError","wires":[]}]"""))
        f["n"].receive(KgObject().also { it["payload"] = KgString("x") })
        advanceUntilIdle()
        val entry = f.logs.single { it.level == LogLevel.ERROR }
        entry.id shouldBe "n"
        entry.sourceMsg!!["payload"] shouldBe KgString("x")
        f.runtime.close()
    }

    @Test
    fun `caught errors are not logged and other entries have no message`() = runTest {
        val f = fixture()
        f.runtime.start(
            flowOf(
                """[{"id":"t1","type":"tab"},{"id":"n","z":"t1","type":"testError","wires":[]},
                {"id":"c","z":"t1","type":"catch","wires":[]}]"""
            )
        )
        f["n"].receive(KgObject())
        advanceUntilIdle()
        f.logs.none { it.level == LogLevel.ERROR } shouldBe true
        f.logs.forEach { assertNull(it.sourceMsg) }
        f.runtime.close()
    }
}
