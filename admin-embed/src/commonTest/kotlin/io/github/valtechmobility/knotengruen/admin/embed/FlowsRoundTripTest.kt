@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FlowStorage
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Flows deployed through the Admin API — with node credentials, inline `global-config`
 * credentials and a subflow — come back unchanged from `GET /flows`, also after a restart from the same storage.
 */
class FlowsRoundTripTest {
    /** Flow storage that outlives a runtime (like the flow and credentials files). */
    private class MemoryStorage : FlowStorage {
        var flows = KgArray()
        var credentials = KgObject()

        override suspend fun getFlows() = flows.deepClone() as KgArray

        override suspend fun saveFlows(flows: KgArray) {
            this.flows = flows.deepClone() as KgArray
        }

        override suspend fun getCredentials() = credentials.deepClone() as KgObject

        override suspend fun saveCredentials(credentials: KgObject) {
            this.credentials = credentials.deepClone() as KgObject
        }
    }

    private val deployed = """[
        {"id":"t1","type":"tab","label":"Flow 1","disabled":false,"info":"","env":[]},
        {"id":"gc","type":"global-config","env":[{"name":"C","value":"","type":"cred"}],
         "credentials":{"map":{"C":"secret","has_C":true}}},
        {"id":"sf1","type":"subflow","name":"sub","info":"","category":"","in":[{"x":40,"y":40,"wires":[{"id":"sc"}]}],
         "out":[{"x":300,"y":40,"wires":[{"id":"sc","port":0}]}],"env":[]},
        {"id":"sc","type":"change","z":"sf1","name":"","rules":[{"t":"set","p":"payload","pt":"msg","to":"x","tot":"str"}],
         "x":150,"y":40,"wires":[[]]},
        {"id":"si","type":"subflow:sf1","z":"t1","name":"","x":200,"y":100,"wires":[["dbg"]]},
        {"id":"s","type":"secret","z":"t1","x":100,"y":100,"wires":[],"credentials":{"user":"me","password":"pw"}},
        {"id":"dbg","type":"debug","z":"t1","name":"","active":true,"tosidebar":true,"console":false,
         "tostatus":false,"complete":"payload","targetType":"msg","statusVal":"","statusType":"auto",
         "x":400,"y":100,"wires":[]}
    ]"""

    /** What `GET /flows` must return: the deployed nodes without their `credentials`. */
    private val expectedFlows: String = KgJson.stringify(
        KgArray(
            (KgJson.parse(deployed) as KgArray).items.map { node ->
                (node.deepClone() as KgObject).also { it.remove("credentials") }
            }.toMutableList()
        )
    )

    private suspend fun <T> withAdmin(
        storage: MemoryStorage,
        block: suspend (Knotengruen, String, HttpClient) -> T,
    ): T {
        val knotengruen = Knotengruen {
            nodes(CommonNodes, FunctionNodes)
            nodeTypes(SecretNode.type)
            this.storage = storage
        }
        knotengruen.start()
        val admin = KnotengruenAdmin(knotengruen, testAdminConfig)
        val port = admin.start(port = 0, host = "127.0.0.1")
        val client = HttpClient(CIO) { expectSuccess = false }
        return try {
            block(knotengruen, "http://127.0.0.1:$port", client)
        } finally {
            client.close()
            admin.stop()
            knotengruen.close()
        }
    }

    private fun flowsAndRev(body: String): Pair<String, String> {
        val o = KgJson.parse(body) as KgObject
        return KgJson.stringify(o["flows"]) to str(o["rev"])
    }

    @Test
    fun deployedFlowsComeBackUnchangedAlsoAfterARestart() = runTest(timeout = 60.seconds) {
        withContext(Dispatchers.Default) {
            val storage = MemoryStorage()
            val rev = withAdmin(storage) { knotengruen, base, client ->
                val response = client.post("$base/flows") {
                    header("Node-RED-API-Version", "v2")
                    header("Node-RED-Deployment-Type", "full")
                    contentType(ContentType.Application.Json)
                    setBody("""{"flows":$deployed}""")
                }
                response.status shouldBe HttpStatusCode.OK
                val rev = str((KgJson.parse(response.bodyAsText()) as KgObject)["rev"])
                val (flows, currentRev) = flowsAndRev(
                    client.get("$base/flows") { header("Node-RED-API-Version", "v2") }.bodyAsText()
                )
                flows shouldBe expectedFlows
                currentRev shouldBe rev
                knotengruen.getFlows().revision shouldBe rev
                // credentials went to the credential store (and the storage), not into the flows
                knotengruen.advanced.withRuntime {
                    KgJson.stringify(credentials.get("gc")!!) shouldBe """{"map":{"C":"secret","has_C":true}}"""
                    KgJson.stringify(credentials.get("s")!!) shouldBe """{"user":"me","password":"pw"}"""
                }
                rev
            }
            storage.flows.items.none { (it as KgObject).containsKey("credentials") } shouldBe true

            withAdmin(storage) { knotengruen, base, client ->
                val (flows, currentRev) = flowsAndRev(
                    client.get("$base/flows") { header("Node-RED-API-Version", "v2") }.bodyAsText()
                )
                flows shouldBe expectedFlows
                // Node-RED's rev is a hash of the flow configuration: unchanged after a restart
                currentRev shouldBe rev
                client.get("$base/credentials/secret/s").bodyAsText() shouldBe """{"user":"me","has_password":true}"""
                knotengruen.advanced.withRuntime {
                    KgJson.stringify(credentials.get("gc")!!) shouldBe """{"map":{"C":"secret","has_C":true}}"""
                }
            }
        }
    }
}
