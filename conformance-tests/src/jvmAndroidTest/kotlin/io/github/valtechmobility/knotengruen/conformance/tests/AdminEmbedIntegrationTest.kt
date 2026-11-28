@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.conformance.tests

import io.github.valtechmobility.knotengruen.admin.api.DirectoryAssetSource
import io.github.valtechmobility.knotengruen.admin.embed.FileAdminSettingsStore
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdmin
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdminConfig
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.writeString
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Integration paths of `KnotengruenAdmin` that have no Node-RED conformance case (Knotengruen's embedding defaults, not
 * Node-RED routes): the in-memory settings store, the settings-file recovery of [FileAdminSettingsStore], reloading
 * without storage. Run over HTTP on a real runtime like `AdminConformanceTest`.
 */
class AdminEmbedIntegrationTest {
    private val editor = DirectoryAssetSource(RepoPaths.resolve(EDITOR_CLIENT))
    private val nodes = DirectoryAssetSource(RepoPaths.resolve(NODES))

    private suspend fun <T> withAdmin(
        config: KnotengruenAdminConfig,
        block: suspend (client: HttpClient, base: String) -> T,
    ): T {
        val kg = Knotengruen { nodes(CommonNodes) }
        kg.start()
        val admin = KnotengruenAdmin(kg, config)
        val client = HttpClient(CIO) { expectSuccess = false }
        try {
            return block(client, "http://127.0.0.1:" + admin.start(port = 0, host = "127.0.0.1"))
        } finally {
            client.close()
            admin.stop()
            kg.stop()
        }
    }

    private suspend fun HttpClient.send(
        method: HttpMethod,
        url: String,
        json: String? = null,
        deployType: String? = null,
    ): Pair<Int, String> {
        val response = request(url) {
            this.method = method
            if (json != null) setBody(TextContent(json, ContentType.Application.Json))
            if (deployType != null) header("Node-RED-Deployment-Type", deployType)
            header(HttpHeaders.Accept, "application/json")
        }
        return response.status.value to response.bodyAsText()
    }

    @Test
    fun `user settings and the deployed flows work with the in-memory store and without storage`() =
        runTest(timeout = 2.minutes) {
            withContext(Dispatchers.Default) {
                withAdmin(KnotengruenAdminConfig(editor, nodes)) { client, base ->
                    assertEquals(200 to "{}", client.send(HttpMethod.Get, "$base/settings/user"))
                    assertEquals(
                        204 to "",
                        client.send(HttpMethod.Post, "$base/settings/user", """{"editor":{"view":{"a":1}}}""")
                    )
                    assertEquals(
                        """{"editor":{"view":{"a":1}}}""",
                        client.send(HttpMethod.Get, "$base/settings/user").second
                    )
                    val flows = """[{"id":"t1","type":"tab","label":"Flow 1"}]"""
                    assertEquals(204, client.send(HttpMethod.Post, "$base/flows", flows, "full").first)
                    // without flow storage `reload` restarts the stored flows
                    val (status, body) = client.send(HttpMethod.Post, "$base/flows", flows, "reload")
                    assertEquals(204, status, body)
                    assertTrue(client.send(HttpMethod.Get, "$base/flows").second.contains("\"t1\""))
                }
            }
        }

    @Test
    fun `an empty settings file is restored from its backup and an invalid one reads as empty`() =
        runTest(timeout = 2.minutes) {
            withContext(Dispatchers.Default) {
                val dir = Path(SystemTemporaryDirectory, "kg-admin-embed-" + Random.nextLong().toULong().toString(16))
                SystemFileSystem.createDirectories(dir)
                write(Path(dir, ".config.users.json"), "")
                write(Path(dir, ".config.users.json.backup"), """{"_":{"restored":true}}""")
                write(Path(dir, ".config.runtime.json"), "{not json")
                val config =
                    KnotengruenAdminConfig(editor, nodes, settingsStore = FileAdminSettingsStore(dir.toString()))
                withAdmin(config) { client, base ->
                    assertEquals(200 to """{"restored":true}""", client.send(HttpMethod.Get, "$base/settings/user"))
                    assertTrue(!client.send(HttpMethod.Get, "$base/settings").second.contains("telemetryEnabled"))
                }
            }
        }

    private fun write(path: Path, text: String) {
        SystemFileSystem.sink(path).buffered().use { it.writeString(text) }
    }

    private companion object {
        const val EDITOR_CLIENT = "tools/reference/node_modules/@node-red/editor-client"
        const val NODES = "tools/reference/node_modules/@node-red/nodes"
    }
}
