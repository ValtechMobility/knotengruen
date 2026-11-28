package io.github.valtechmobility.knotengruen.runtime.embed

import com.google.common.truth.Truth.assertThat
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * The host storage boundary (D43: MockK only at host/platform boundaries, JUnit 5 + Truth on the JVM): `setFlows`
 * hands the deployed flows to the host's [FlowStorage].
 */
class FlowStorageBoundaryTest {
    @ParameterizedTest
    @ValueSource(strings = ["Flow 1", "Ünïcödé"])
    fun `setFlows saves the deployed flows in the host storage`(label: String) = runTest {
        val storage = mockk<FlowStorage>(relaxed = true)
        val saved = slot<KgArray>()
        coEvery { storage.getFlows() } returns KgArray()
        coEvery { storage.getCredentials() } returns KgObject()
        coEvery { storage.saveFlows(capture(saved)) } returns Unit
        val knotengruen = Knotengruen { this.storage = storage }
        val flows = """[{"id":"t1","type":"tab","label":${KgJson.stringify(KgString(label))}}]"""

        knotengruen.setFlows(flows)

        coVerify(exactly = 1) { storage.saveFlows(any()) }
        assertThat(saved.captured.size).isEqualTo(1)
        assertThat((saved.captured.items[0] as KgObject)["label"]).isEqualTo(KgString(label))
        knotengruen.close()
    }
}
