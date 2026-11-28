package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.DirectoryAssetSource
import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.Done
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNode
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeType
import io.github.valtechmobility.knotengruen.core.model.Send
import io.github.valtechmobility.knotengruen.core.model.invoke
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.KnotengruenConfig
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

val testAdminConfig =
    KnotengruenAdminConfig(DirectoryAssetSource(TestPaths.EDITOR_CLIENT), DirectoryAssetSource(TestPaths.NODES))

/** A host node type with credentials that warns on every input. */
class SecretNode(env: NodeEnv) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        warn("careful: " + msg["payload"].toJsString())
        done()
    }

    companion object {
        val type = NodeType(
            "secret",
            "acme/secret",
            credentials = mapOf("user" to CredentialDef(), "password" to CredentialDef("password"))
        ) { SecretNode(it) }
    }
}

/** An editor websocket connection collecting `{topic, data}` messages. */
class CommsClient(private val messages: Channel<KgObject>, val send: suspend (String) -> Unit) {
    val received = mutableListOf<KgObject>()

    /** Waits until a message matching [predicate] has been received and returns it. */
    suspend fun await(timeout: Duration = 10.seconds, predicate: (topic: String, data: KgValue) -> Boolean): KgObject =
        withTimeoutOrNull(timeout) { next(predicate) }
            ?: throw AssertionError(
                "no matching comms message; received: " + received.joinToString {
                    KgJson.stringify(it)
                }
            )

    /** The next matching message within [timeout], or null. */
    suspend fun poll(timeout: Duration, predicate: (topic: String, data: KgValue) -> Boolean): KgObject? =
        withTimeoutOrNull(timeout) { next(predicate) }

    private suspend fun next(predicate: (String, KgValue) -> Boolean): KgObject {
        received.firstOrNull { predicate((it["topic"] as KgString).value, it["data"]) }?.let {
            received.remove(it)
            return it
        }
        while (true) {
            val m = messages.receive()
            if (predicate((m["topic"] as KgString).value, m["data"])) return m
            received += m
        }
    }
}

class AdminScope(
    val knotengruen: Knotengruen,
    val admin: KnotengruenAdmin,
    val base: String,
    val client: HttpClient,
    val scope: CoroutineScope,
) {
    suspend fun postFlows(flows: String, type: String = "full", rev: String? = null): HttpResponse =
        client.post("$base/flows") {
            header("Node-RED-API-Version", "v2")
            header("Node-RED-Deployment-Type", type)
            contentType(ContentType.Application.Json)
            setBody("""{"flows":$flows${rev?.let { ",\"rev\":\"$it\"" } ?: ""}}""")
        }

    /** Opens `/comms` and subscribes to [topics] (replays retained messages). */
    suspend fun comms(vararg topics: String): CommsClient {
        val session = client.webSocketSession(base.replace("http://", "ws://") + "/comms")
        val channel = Channel<KgObject>(Channel.UNLIMITED)
        scope.launch {
            for (frame in session.incoming) {
                if (frame is Frame.Text) {
                    (
                        KgJson.parse(
                            frame.readText()
                        ) as io.github.valtechmobility.knotengruen.core.model.KgArray
                        ).items.forEach {
                        channel.send(it as KgObject)
                    }
                }
            }
        }
        closers += { session.close() }
        topics.forEach { session.send("""{"subscribe":"$it"}""") }
        return CommsClient(channel) { session.send(it) }
    }

    internal val closers = mutableListOf<suspend () -> Unit>()
}

/**
 * Runs [block] with a started [Knotengruen] (configured by [configure]) and a started [KnotengruenAdmin] on a free
 * port.
 */
fun adminTest(
    configure: KnotengruenConfig.() -> Unit,
    adminConfig: KnotengruenAdminConfig = testAdminConfig,
    startFlows: Boolean = true,
    block: suspend AdminScope.() -> Unit,
) = runTest(timeout = 60.seconds) {
    withContext(Dispatchers.Default) {
        val knotengruen = Knotengruen(configure)
        if (startFlows) knotengruen.start()
        val admin = KnotengruenAdmin(knotengruen, adminConfig)
        val port = admin.start(port = 0, host = "127.0.0.1")
        val client = HttpClient(CIO) {
            install(WebSockets)
            expectSuccess = false
        }
        val root = adminConfig.adminRoot.trimEnd('/')
        val scope =
            AdminScope(knotengruen, admin, "http://127.0.0.1:$port$root", client, CoroutineScope(coroutineContext))
        try {
            scope.block()
        } finally {
            scope.closers.forEach { runCatching { it() } }
            client.close()
            admin.stop()
            knotengruen.close()
        }
    }
}

fun json(text: String): KgValue = KgJson.parse(text)

fun str(value: KgValue): String = (value as KgString).value

const val INJECT_CHANGE_DEBUG = """[
    {"id":"t1","type":"tab","label":"Flow 1"},
    {"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hello","payloadType":"str","wires":[["chg"]]},
    {"id":"chg","type":"change","z":"t1","rules":[{"t":"set","p":"payload","pt":"msg","to":"world","tot":"str"}],"wires":[["dbg"]]},
    {"id":"dbg","type":"debug","z":"t1","name":"out","active":true,"tosidebar":true,"complete":"payload","tostatus":true,
     "statusType":"auto","wires":[]}
]"""
