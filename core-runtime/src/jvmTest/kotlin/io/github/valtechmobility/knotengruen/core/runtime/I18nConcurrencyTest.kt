package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.kotest.matchers.shouldBe
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test

/** D36: shared catalogs (singletons of the `*-messages` modules) are used by every runtime, from different threads. */
class I18nConcurrencyTest {
    @Test
    fun `catalog is loaded once under concurrent translate`() {
        val loads = AtomicInteger()
        val catalog = MessageCatalog(I18n.NODES_NAMESPACE) {
            loads.incrementAndGet()
            Thread.sleep(LOAD_MS)
            """{"a":"x"}"""
        }
        // two runtimes' translators sharing the catalog
        val translators = listOf(I18n(listOf(catalog)), I18n(listOf(catalog)))
        val threads = 8
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(threads)
        val results = (1..threads).map { i ->
            pool.submit<String> {
                start.await()
                translators[i % 2].translate("a")
            }
        }
        start.countDown()
        results.map { it.get(10, TimeUnit.SECONDS) }.toSet() shouldBe setOf("x")
        pool.shutdown()
        loads.get() shouldBe 1
    }

    private companion object {
        const val LOAD_MS = 50L
    }
}
