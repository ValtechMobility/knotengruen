@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.matchers.shouldBe
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.test.Test

/**
 * Replays the context endpoints recorded from the reference Node-RED 5.0.8
 * (`admin-embed/contract/record-context.js` → `fixtures/context-contract.json`) against [KnotengruenAdmin] on
 * a real runtime holding the same context values.
 */
class ContextContractTest {
    private val exchanges = KgJson.parse(
        SystemFileSystem.source(Path(RepoPaths.resolve("admin-embed/src/commonTest/fixtures/context-contract.json")))
            .buffered().use { it.readString() }
    ) as KgArray

    /** The ids of record-context.js `FLOWS`; the function nodes are junctions here (only ids matter). */
    private val flows = """[{"id":"f1","type":"tab","label":"Flow 1"},
        {"id":"i1","type":"inject","z":"f1","x":100,"y":100,"repeat":"","wires":[["n1","sfi"]]},
        {"id":"n1","type":"junction","z":"f1","x":300,"y":100,"wires":[[]]},
        {"id":"sfi","type":"subflow:sf1","z":"f1","x":300,"y":200,"wires":[]},
        {"id":"sf1","type":"subflow","name":"sub","in":[{"x":50,"y":50,"wires":[{"id":"sn1"}]}],"out":[]},
        {"id":"sn1","type":"junction","z":"sf1","x":200,"y":50,"wires":[[]]}]"""

    private fun obj(vararg entries: Pair<String, KgValue>) = KgObject().also { o ->
        entries.forEach {
            o[it.first] =
                it.second
        }
    }

    private fun num(n: Int) = KgNumber(n.toDouble())

    private fun arr(vararg values: KgValue) = KgArray(values.toMutableList())

    /** The values `FUNC` / `SUB_FUNC` of record-context.js set. */
    private suspend fun AdminScope.setContextValues() = knotengruen.advanced.withRuntime {
        val n1 = getNode("n1")!!.context
        n1.set("count", num(5))
        n1.set("s", KgString("file-val"), "file")
        n1.set("obj", obj("a" to num(1), "b" to arr(num(1), num(2), num(3)), "c" to obj("d" to KgString("x"))))
        n1.set("long", KgString("a".repeat(1500)))
        n1.set("arr", KgArray(MutableList(1200) { num(1) }))
        n1.set("buf", KgBuffer("hi".encodeToByteArray()))
        n1.set("nul", KgNull)
        n1.set("k#1", KgBool(true))
        n1.set(
            "mix",
            obj("n" to KgNull, "d" to KgDate(0.0), "s" to KgString("x"), "u" to KgUndefined, "a" to arr())
        )
        n1.flow.set("f", obj("a" to num(1), "b" to arr(num(1), num(2))))
        n1.flow.set("ff", KgString("file-flow"), "file")
        n1.global.set("g", KgString("x"))
        n1.global.set("seed", num(2), "file")
        val sn1 = getNode("sfi-sn1")!!.context
        sn1.flow.set("inSub", num(7))
        sn1.set("subNode", num(8))
    }

    @Test
    fun contextEndpointsAnswerLikeReference() = adminTest({
        nodes(CommonNodes)
        contextStorage =
            KgJson.parse("""{"memory":{"module":"memory"},"file":{"module":"memory"}}""") as KgObject
        functionGlobalContext = KgJson.parse("""{"seed":1,"os":"x"}""") as KgObject
    }) {
        postFlows(flows).status shouldBe HttpStatusCode.OK
        setContextValues()
        val mismatches = mutableListOf<String>()
        for (exchange in exchanges.items.map { it as KgObject }) {
            val method = (exchange["method"] as KgString).value
            val path = (exchange["path"] as KgString).value
            val response = client.request(base + path) {
                this.method = HttpMethod.parse(method)
                header("Accept", "application/json")
            }
            val expectedStatus = (exchange["status"] as KgNumber).value.toInt()
            val text = response.bodyAsText()
            var body: KgValue = if (text.isEmpty()) KgNull else KgJson.parse(text)
            if (path == "/settings") body = obj("context" to (body as KgObject)["context"])
            val expected = KgJson.stringify(exchange["body"])
            val actual = KgJson.stringify(body)
            if (response.status.value != expectedStatus || actual != expected) {
                mismatches +=
                    "$method $path: expected $expectedStatus $expected\n    but was ${response.status.value} $actual"
            }
        }
        mismatches.joinToString("\n") shouldBe ""
    }
}
