// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.AdminApiException
import io.github.valtechmobility.knotengruen.admin.api.ContextRequest
import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreList
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Ports of `test/unit/@node-red/runtime/lib/api/context_spec.js` (`runtime-api/context`). */
class ContextApiTest {
    /** The spec's `mockContext(contents)`: `{store: {key: value}}`. */
    private class MockContext(val contents: MutableMap<String, MutableMap<String, KgValue>>) : ContextScope {
        override suspend fun get(key: String, store: String?): KgValue = contents[store]?.get(key) ?: KgUndefined

        override suspend fun set(key: String, value: KgValue, store: String?) {
            val values = contents[store] ?: error("err store")
            if (!value.isTruthy()) values.remove(key)
        }

        override suspend fun keys(store: String?): List<String> = contents[store]?.keys?.toList() ?: error("err store")
    }

    private fun contents(default: Double, file: Double) = mutableMapOf(
        "default" to mutableMapOf<String, KgValue>("abc" to KgNumber(default)),
        "file" to mutableMapOf<String, KgValue>("abc" to KgNumber(file))
    )

    private val globalContext = contents(111.0, 222.0)
    private val flowContext = contents(333.0, 444.0)
    private val nodeContext = contents(555.0, 666.0)
    private val contexts = mapOf("global" to MockContext(globalContext), "flow1" to MockContext(flowContext))

    private val api = ContextApi(
        object : ContextApiRuntime {
            override fun listContextStores() = ContextStoreList("default", listOf("default", "file"))
            override fun getContext(id: String): ContextScope? = contexts[id]
            override fun getNodeContext(id: String): ContextScope? = if (id ==
                "known"
            ) {
                MockContext(nodeContext)
            } else {
                null
            }
            override val functionGlobalContext: KgObject = KgJson.parse("""{"fgc":1234}""") as KgObject
        }
    )

    private fun json(value: KgValue) = KgJson.stringify(value)

    private fun Map<String, Map<String, KgValue>>.str() = entries.joinToString(",", "{", "}") { (store, values) ->
        "\"$store\":" + values.entries.joinToString(",", "{", "}") { (k, v) -> "\"$k\":${json(v)}" }
    }

    // ---- getValue -------------------------------------------------------------------------------------------------

    @Test
    fun `getValue - gets global value of default store`() = runTest {
        json(api.getValue(ContextRequest("global", null, "abc", null))) shouldBe """{"msg":"111","format":"number"}"""
    }

    @Test
    fun `getValue - gets global value of specified store`() = runTest {
        // upstream also adds `store` for a non-default store (the spec checks only msg and format)
        json(api.getValue(ContextRequest("global", null, "abc", "file"))) shouldBe
            """{"msg":"222","format":"number","store":"file"}"""
    }

    @Test
    fun `getValue - gets flow value of default store`() = runTest {
        json(api.getValue(ContextRequest("flow", "flow1", "abc", null))) shouldBe """{"msg":"333","format":"number"}"""
    }

    @Test
    fun `getValue - gets flow value of specified store`() = runTest {
        json(api.getValue(ContextRequest("flow", "flow1", "abc", "file"))) shouldBe
            """{"msg":"444","format":"number","store":"file"}"""
    }

    @Test
    fun `getValue - gets node value of default store`() = runTest {
        json(api.getValue(ContextRequest("node", "known", "abc", null))) shouldBe """{"msg":"555","format":"number"}"""
    }

    @Test
    fun `getValue - gets node value of specified store`() = runTest {
        json(api.getValue(ContextRequest("node", "known", "abc", "file"))) shouldBe
            """{"msg":"666","format":"number","store":"file"}"""
    }

    @Test
    fun `getValue - 404s for unknown store`() = runTest {
        val e = assertFailsWith<AdminApiException> { api.getValue(ContextRequest("global", null, "abc", "unknown")) }
        e.code shouldBe "not_found"
        e.status shouldBe 404
    }

    @Test
    fun `getValue - gets all global value properties`() = runTest {
        json(api.getValue(ContextRequest("global", null, null, null))) shouldBe
            """{"default":{"abc":{"msg":"111","format":"number"}},"file":{"abc":{"msg":"222","format":"number"}}}"""
    }

    @Test
    fun `getValue - gets all flow value properties`() = runTest {
        json(api.getValue(ContextRequest("flow", "flow1", null, null))) shouldBe
            """{"default":{"abc":{"msg":"333","format":"number"}},"file":{"abc":{"msg":"444","format":"number"}}}"""
    }

    @Test
    fun `getValue - gets all node value properties`() = runTest {
        json(api.getValue(ContextRequest("node", "known", null, null))) shouldBe
            """{"default":{"abc":{"msg":"555","format":"number"}},"file":{"abc":{"msg":"666","format":"number"}}}"""
    }

    @Test
    fun `getValue - gets empty object when specified context doesn't exist`() = runTest {
        json(api.getValue(ContextRequest("node", "non-existent", "abc", "file"))) shouldBe "{}"
    }

    // ---- delete ---------------------------------------------------------------------------------------------------

    @Test
    fun `delete - deletes global value of default store`() = runTest {
        api.delete(ContextRequest("global", null, "abc", null))
        globalContext.str() shouldBe """{"default":{},"file":{"abc":222}}"""
    }

    @Test
    fun `delete - deletes global value of specified store`() = runTest {
        api.delete(ContextRequest("global", null, "abc", "file"))
        globalContext.str() shouldBe """{"default":{"abc":111},"file":{}}"""
    }

    @Test
    fun `delete - deletes flow value of default store`() = runTest {
        api.delete(ContextRequest("flow", "flow1", "abc", null))
        flowContext.str() shouldBe """{"default":{},"file":{"abc":444}}"""
    }

    @Test
    fun `delete - deletes flow value of specified store`() = runTest {
        api.delete(ContextRequest("flow", "flow1", "abc", "file"))
        flowContext.str() shouldBe """{"default":{"abc":333},"file":{}}"""
    }

    @Test
    fun `delete - deletes node value of default store`() = runTest {
        api.delete(ContextRequest("node", "known", "abc", null))
        nodeContext.str() shouldBe """{"default":{},"file":{"abc":666}}"""
    }

    @Test
    fun `delete - deletes node value of specified store`() = runTest {
        api.delete(ContextRequest("node", "known", "abc", "file"))
        nodeContext.str() shouldBe """{"default":{"abc":555},"file":{}}"""
    }

    @Test
    fun `delete - does nothing when specified context doesn't exist`() = runTest {
        api.delete(ContextRequest("node", "non-existent", "abc", "file"))
        nodeContext.str() shouldBe """{"default":{"abc":555},"file":{"abc":666}}"""
    }

    @Test
    fun `delete - 404s for unknown store`() = runTest {
        val e = assertFailsWith<AdminApiException> { api.delete(ContextRequest("global", null, "abc", "unknown")) }
        e.code shouldBe "not_found"
        e.status shouldBe 404
    }

    // ---- additional cases (reference runtime behaviour) ---------------------------------------------------

    @Test
    fun deletingAScopeWithoutKeyIs404() = runTest {
        val e = assertFailsWith<AdminApiException> { api.delete(ContextRequest("global", null, null, null)) }
        e.code shouldBe "not_found"
        e.status shouldBe 404
    }

    @Test
    fun aListingThatFailsGives400UnexpectedError() = runTest {
        globalContext.remove("file")
        val e = assertFailsWith<AdminApiException> { api.getValue(ContextRequest("global", null, null, null)) }
        e.code shouldBe "unexpected_error"
        e.status shouldBe 400
        e.message shouldBe "Error"
    }
}
