// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/**
 * Ports of `test/unit/@node-red/editor-api/lib/admin/context_spec.js` (the runtime API is stubbed, like the sinon
 * stub of the spec) plus the route edge cases of Node-RED's Express routes.
 */
class ContextRoutesTest {
    private val gContext = """{"default":{"abc":{"msg":"111","format":"number"}},
        "file":{"abc":{"msg":"222","format":"number"}}}"""
    private val fContext = """{"default":{"bool":{"msg":"true","format":"boolean"}},
        "file":{"string":{"msg":"aaaa","format":"string[7]"}}}"""
    private val nContext = """{"msg":"1","format":"number"}"""

    private fun withContextStub(result: String, block: suspend ServerScope.(MutableList<ContextRequest>) -> Unit) {
        val calls = mutableListOf<ContextRequest>()
        val runtime = FakeRuntime().apply {
            contextGetValue = {
                calls += it
                KgJson.parse(result) as KgValue
            }
            contextDelete = { calls += it }
        }
        withAdminServer(runtime = runtime) { block(calls) }
    }

    private suspend fun ServerScope.get(path: String): HttpResponse =
        client.get(base + path) { header("Accept", "application/json") }

    /** The body as normalised JSON text (KgValue compares by identity). */
    private suspend fun HttpResponse.json(): String = norm(bodyAsText())

    private fun norm(json: String): String = KgJson.stringify(KgJson.parse(json))

    // ---- get ------------------------------------------------------------------------------------------------------

    @Test
    fun `get - should call context getValue to get global contexts`() = withContextStub(gContext) { calls ->
        val res = get("/context/global")
        res.status shouldBe HttpStatusCode.OK
        calls shouldContainExactly listOf(ContextRequest("global", null, null, null))
        res.json() shouldBe norm(gContext)
    }

    @Test
    fun `get - should call context getValue to get flow contexts`() = withContextStub(fContext) { calls ->
        val res = get("/context/flow/1234/")
        res.status shouldBe HttpStatusCode.OK
        calls shouldContainExactly listOf(ContextRequest("flow", "1234", null, null))
        res.json() shouldBe norm(fContext)
    }

    @Test
    fun `get - should call context getValue to get a node context`() = withContextStub(nContext) { calls ->
        val res = get("/context/node/5678/foo?store=file")
        res.status shouldBe HttpStatusCode.OK
        calls shouldContainExactly listOf(ContextRequest("node", "5678", "foo", "file"))
        res.json() shouldBe norm(nContext)
    }

    @Test
    fun `get - should call context getValue to get a node context value - url unsafe keyname`() =
        withContextStub(nContext) { calls ->
            val res = get("/context/node/5678/foo%23123?store=file")
            res.status shouldBe HttpStatusCode.OK
            calls shouldContainExactly listOf(ContextRequest("node", "5678", "foo#123", "file"))
            res.json() shouldBe norm(nContext)
        }

    @Test
    fun `get - should handle error which context getValue causes`() {
        val runtime = FakeRuntime().apply { contextGetValue = { throw IllegalStateException("error") } }
        withAdminServer(runtime = runtime) {
            val res = get("/context/global")
            res.status shouldBe HttpStatusCode.BadRequest
            res.json() shouldBe norm("""{"code":"unexpected_error","message":"error"}""")
        }
    }

    // ---- delete ---------------------------------------------------------------------------------------------------

    @Test
    fun `delete - should call context delete to delete a global context`() = withContextStub("{}") { calls ->
        client.delete("$base/context/global/abc?store=default").status shouldBe HttpStatusCode.NoContent
        calls shouldContainExactly listOf(ContextRequest("global", null, "abc", "default"))
    }

    @Test
    fun `delete - should call context delete to delete a flow context`() = withContextStub("{}") { calls ->
        client.delete("$base/context/flow/1234/abc?store=file").status shouldBe HttpStatusCode.NoContent
        calls shouldContainExactly listOf(ContextRequest("flow", "1234", "abc", "file"))
    }

    @Test
    fun `delete - should call context delete to delete a node context`() = withContextStub("{}") { calls ->
        client.delete("$base/context/node/5678/foo?store=file").status shouldBe HttpStatusCode.NoContent
        calls shouldContainExactly listOf(ContextRequest("node", "5678", "foo", "file"))
    }

    @Test
    fun `delete - should call context delete to delete a node context - url unsafe keyname`() =
        withContextStub("{}") { calls ->
            client.delete("$base/context/node/5678/foo%23123?store=file").status shouldBe HttpStatusCode.NoContent
            calls shouldContainExactly listOf(ContextRequest("node", "5678", "foo#123", "file"))
        }

    @Test
    fun `delete - should handle error which context delete causes`() {
        val runtime = FakeRuntime().apply { contextDelete = { throw IllegalStateException("error") } }
        withAdminServer(runtime = runtime) {
            val res = client.delete("$base/context/global/abc?store=default")
            res.status shouldBe HttpStatusCode.BadRequest
            res.json() shouldBe norm("""{"code":"unexpected_error","message":"error"}""")
        }
    }

    // ---- additional cases (Express routes of editor-api/lib/admin/index.js, reference runtime) ---------------------

    @Test
    fun keysOnlyAndEmptyStoreAreForwardedLikeExpress() = withContextStub("{}") { calls ->
        get("/context/global/?store=memory&keysOnly").status shouldBe HttpStatusCode.OK
        get("/context/flow/f1/a.b?keysOnly=false&store=").status shouldBe HttpStatusCode.OK
        get("/context/node/n1/a%2Fb/c").status shouldBe HttpStatusCode.OK
        calls shouldContainExactly listOf(
            ContextRequest("global", null, null, "memory", keysOnly = true),
            ContextRequest("flow", "f1", "a.b", null, keysOnly = true),
            ContextRequest("node", "n1", "a/b/c", null)
        )
    }

    @Test
    fun unroutedContextPathsGive404() = withContextStub("{}") { calls ->
        get("/context/foo").status shouldBe HttpStatusCode.NotFound
        get("/context/node").status shouldBe HttpStatusCode.NotFound
        get("/context/node/").status shouldBe HttpStatusCode.NotFound
        client.delete("$base/context/global").status shouldBe HttpStatusCode.NotFound
        client.delete("$base/context/node/n1").status shouldBe HttpStatusCode.NotFound
        client.delete("$base/context/foo/n1/x").status shouldBe HttpStatusCode.NotFound
        calls.shouldBeEmpty()
    }

    @Test
    fun deleteWithAnEmptyKeyReachesTheRuntimeWithoutKey() = withContextStub("{}") { calls ->
        client.delete("$base/context/global/")
        client.delete("$base/context/node/n1/")
        calls shouldContainExactly listOf(
            ContextRequest("global", null, null, null),
            ContextRequest("node", "n1", null, null)
        )
    }

    @Test
    fun runtimeErrorsKeepTheirStatusAndCode() {
        val runtime = FakeRuntime().apply {
            contextGetValue = { throw AdminApiException(404, "not_found", "Error") }
            contextDelete = { throw AdminApiException(404, "not_found", "Error") }
        }
        withAdminServer(runtime = runtime) {
            val res = get("/context/global?store=nope")
            res.status shouldBe HttpStatusCode.NotFound
            res.json() shouldBe norm("""{"code":"not_found","message":"Error"}""")
            client.delete("$base/context/global/x?store=nope").status shouldBe HttpStatusCode.NotFound
        }
    }

    @Test
    fun aRuntimeWithoutContextSupportReportsItAsUnsupported() = withAdminServer {
        for (res in listOf(get("/context/global"), client.delete("$base/context/flow/x/y"))) {
            res.status shouldBe HttpStatusCode.BadRequest
            res.json() shouldBe
                norm("""{"code":"unsupported","message":"unsupported: context inspection"}""")
        }
    }
}
