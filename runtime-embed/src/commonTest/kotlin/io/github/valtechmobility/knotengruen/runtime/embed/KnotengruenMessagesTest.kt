// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed

import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

/** D48: texts come from the message catalogs by default; without catalogs they are keys. */
class KnotengruenMessagesTest {
    // a host node without channel: its error comes from nodes-host-messages; start/stop logs from runtime.json
    private val flows = """[{"id":"t1","type":"tab"},{"id":"h","type":"host in","z":"t1","wires":[]}]"""

    private suspend fun TestScope.messages(knotengruen: Knotengruen): List<String> {
        val logs = collected(knotengruen.logs(LogLevel.INFO))
        knotengruen.setFlows(flows)
        knotengruen.start()
        advanceUntilIdle()
        knotengruen.close()
        return logs.map { it.message }
    }

    @Test
    fun `the default build reads like Node-RED`() = runTest {
        val knotengruen = Knotengruen {
            dispatcher = StandardTestDispatcher(testScheduler)
            nodes(CommonNodes, HostNodes())
        }
        messages(knotengruen) shouldContainAll listOf("Starting flows", "Started flows", "no channel configured")
    }

    @Test
    fun `without catalogs texts are keys`() = runTest {
        val knotengruen = Knotengruen(KnotengruenMessages.None) {
            dispatcher = StandardTestDispatcher(testScheduler)
            nodes(CommonNodes, HostNodes())
        }
        messages(knotengruen) shouldContainAll listOf(
            "nodes.flows.starting-flows",
            "nodes.flows.started-flows",
            "host.errors.no-channel"
        )
    }

    @Test
    fun `a host may supply its own catalogs`() = runTest {
        val german = KnotengruenMessages { modules ->
            KnotengruenMessages.Default.catalogs(modules) +
                MessageCatalog("knotengruen-host/host") { """{"host":{"errors":{"no-channel":"kein Kanal"}}}""" }
        }
        val knotengruen = Knotengruen(german) {
            dispatcher = StandardTestDispatcher(testScheduler)
            nodes(CommonNodes, HostNodes())
        }
        val texts = messages(knotengruen)
        texts shouldContain "kein Kanal"
        texts shouldContain "Starting flows"
    }
}
