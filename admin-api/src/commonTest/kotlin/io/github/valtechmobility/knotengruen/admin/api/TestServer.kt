package io.github.valtechmobility.knotengruen.admin.api

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.seconds

val testConfig = AdminConfig(DirectoryAssetSource(TestPaths.EDITOR_CLIENT), DirectoryAssetSource(TestPaths.NODES))

class ServerScope(val base: String, val client: HttpClient, val runtime: FakeRuntime, val server: AdminServer)

/** Runs [block] against a real CIO admin server on a free port, with a CIO client (works on JVM, Android and JS). */
fun withAdminServer(
    config: AdminConfig = testConfig,
    runtime: FakeRuntime = FakeRuntime(),
    block: suspend ServerScope.() -> Unit,
) = runTest(timeout = 60.seconds) {
    withContext(Dispatchers.Default) {
        val server = AdminServer(runtime, config)
        val port = server.start(port = 0, host = "127.0.0.1")
        runtime.start()
        val client = HttpClient(CIO) {
            install(WebSockets)
            followRedirects = false
            expectSuccess = false
        }
        try {
            val root = config.adminRoot.trimEnd('/')
            ServerScope("http://127.0.0.1:$port$root", client, runtime, server).block()
        } finally {
            client.close()
            server.stop()
        }
    }
}
