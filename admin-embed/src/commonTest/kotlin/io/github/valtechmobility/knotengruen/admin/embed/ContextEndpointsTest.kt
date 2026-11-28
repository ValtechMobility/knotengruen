package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/** The context endpoints on a real runtime beyond the recorded contract. */
class ContextEndpointsTest {
    private val flow = """[{"id":"f1","type":"tab"},{"id":"n1","type":"junction","z":"f1","x":1,"y":1,"wires":[[]]}]"""

    @Test
    fun settingsListTheStoresInReferenceOrderWithTheirDefault() = adminTest({
        nodes(CommonNodes)
        contextStorage = KgJson.parse(
            """{"file":{"module":"memory"},"memory":{"module":"memory"},"default":"memory"}"""
        ) as KgObject
    }) {
        // reference: {"default":"memory","stores":["file","memory"]} (context/index.js listStores)
        val settings = json(client.get("$base/settings").bodyAsText()) as KgObject
        KgJson.stringify(settings["context"]) shouldBe """{"default":"memory","stores":["file","memory"]}"""
        client.get("$base/context/global").bodyAsText() shouldBe """{"file":{},"memory":{}}"""
    }

    @Test
    fun deletingAKeyOfAPersistentStoreIsWrittenLikeANormalChange() = runTest(timeout = 60.seconds) {
        withContext(Dispatchers.Default) {
            val dir = Path(SystemTemporaryDirectory, "kg-ctx-" + Random.nextLong().toULong().toString(16)).toString()
            fun knotengruen() = Knotengruen {
                nodes(CommonNodes)
                userDir = dir
                contextStorage = KgJson.parse(
                    """{"default":{"module":"localfilesystem"},"memory":{"module":"memory"}}"""
                ) as KgObject
            }
            val client = HttpClient(CIO) { expectSuccess = false }
            try {
                val first = knotengruen()
                first.start()
                first.setFlows(KgJson.parse(flow) as io.github.valtechmobility.knotengruen.core.model.KgArray)
                first.advanced.withRuntime {
                    val ctx = getNode("n1")!!.context
                    ctx.set("keep", KgNumber(1.0))
                    ctx.set("gone", KgNumber(2.0))
                }
                withAdmin(first, client) { base ->
                    client.delete("$base/context/node/n1/gone?store=default").status shouldBe HttpStatusCode.NoContent
                }
                first.close() // flushes the cached store

                val second = knotengruen()
                second.start()
                second.setFlows(KgJson.parse(flow) as io.github.valtechmobility.knotengruen.core.model.KgArray)
                withAdmin(second, client) { base ->
                    client.get("$base/context/node/n1").bodyAsText() shouldBe
                        """{"default":{"keep":{"msg":"1","format":"number"}},"memory":{}}"""
                }
                second.close()
            } finally {
                client.close()
                deleteRecursively(Path(dir))
            }
        }
    }

    private suspend fun withAdmin(knotengruen: Knotengruen, client: HttpClient, block: suspend (String) -> Unit) {
        val admin = KnotengruenAdmin(knotengruen, testAdminConfig)
        val port = admin.start(port = 0, host = "127.0.0.1")
        try {
            block("http://127.0.0.1:$port")
        } finally {
            admin.stop()
        }
    }

    private fun deleteRecursively(p: Path) {
        if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) {
            SystemFileSystem.list(p).forEach { deleteRecursively(it) }
        }
        SystemFileSystem.delete(p, mustExist = false)
    }
}
