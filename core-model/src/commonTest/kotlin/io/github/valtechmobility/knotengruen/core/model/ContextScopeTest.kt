// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class ContextScopeTest {
    /** A scope written against the API before `flush` existed: it keeps compiling and flush is a no-op. */
    private class LegacyScope : ContextScope {
        val values = mutableMapOf<String, KgValue>()
        override suspend fun get(key: String, store: String?): KgValue = values[key] ?: KgUndefined
        override suspend fun set(key: String, value: KgValue, store: String?) {
            values[key] = value
        }
        override suspend fun keys(store: String?): List<String> = values.keys.toList()
    }

    @Test
    fun `flush defaults to a no-op for scopes without flush support`() = runTest {
        val scope = LegacyScope()
        scope.set("a", KgBool(true))
        scope.flush()
        scope.flush("file")
        scope.get("a") shouldBe KgBool(true)
    }

    @Test
    fun `multi-key get and set default to the single-key methods`() = runTest {
        val scope = LegacyScope()
        scope.set(listOf("a", "b", "c"), listOf(KgBool(true), KgString("x")))
        scope.values shouldBe mapOf("a" to KgBool(true), "b" to KgString("x"), "c" to KgNull)
        scope.get(listOf("a", "c", "unknown")) shouldBe listOf(KgBool(true), KgNull, KgUndefined)
        scope.set(listOf("d"), listOf(KgBool(false), KgString("ignored")), "file")
        scope.get(listOf("d"), "file") shouldBe listOf(KgBool(false))
    }
}
