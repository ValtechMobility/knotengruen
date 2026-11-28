// Kotlin/JS 2.0 rejects names with spaces (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** `KnotengruenConfig.dispatcher` rejects dispatchers that never dispatch. */
class KnotengruenDispatcherTest {
    @Test
    fun `Dispatchers Unconfined is rejected with the name of the setting`() {
        val e = assertFailsWith<IllegalArgumentException> { Knotengruen { dispatcher = Dispatchers.Unconfined } }
        e.message!! shouldContain "KnotengruenConfig.dispatcher"
        e.message!! shouldContain "Dispatchers.Unconfined"
    }

    @Test
    fun `an UnconfinedTestDispatcher is rejected too`() = runTest {
        val e = assertFailsWith<IllegalArgumentException> {
            Knotengruen { dispatcher = UnconfinedTestDispatcher(testScheduler) }
        }
        e.message!! shouldContain "KnotengruenConfig.dispatcher"
    }

    @Test
    fun `dispatching dispatchers and the default are accepted`() = runTest {
        val test = StandardTestDispatcher(testScheduler)
        val knotengruen = Knotengruen { dispatcher = test }
        knotengruen.state.value shouldBe Knotengruen.State.CREATED
        knotengruen.close()
        Knotengruen { dispatcher = Dispatchers.Default }.close()
        Knotengruen { dispatcher = null }.close()
    }
}
