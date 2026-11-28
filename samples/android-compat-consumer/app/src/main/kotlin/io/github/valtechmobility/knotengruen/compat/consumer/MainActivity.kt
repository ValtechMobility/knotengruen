package io.github.valtechmobility.knotengruen.compat.consumer

import android.app.Activity
import android.net.ConnectivityManager
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.Location
import io.github.valtechmobility.knotengruen.nodes.extra.LocationProvider
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.network.http.HttpTransports
import io.github.valtechmobility.knotengruen.nodes.network.http.okHttp
import io.github.valtechmobility.knotengruen.nodes.sequence.SequenceNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetAddress

/**
 * Consumer check: the baseline stack (Koin 3.5 provides the app's OkHttp 4.12 client,
 * a Ktor 2.1 client uses it) next to the Knotengruen runtime with all node modules. Runs [FLOWS] (http request over
 * public https and a cleartext request the network security config forbids) and logs every `host out` message under
 * the tag [TAG] (`adb logcat -s KnotengruenConsumer`).
 * http request traffic goes through the app's own OkHttp 4.12 client ([appHttpClient], D27): bound to the active
 * network (its DNS and socket factory), with an app interceptor and TLS 1.3 only for https.
 */
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var knotengruen: Knotengruen
    private lateinit var ktor: HttpClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "knotengruen consumer check: see logcat tag $TAG" })
        // the library's own DI (Koin 3.5) and HTTP stack (Ktor 2.1 on OkHttp 4.12), shared with Knotengruen
        val koin = startKoin { modules(module { single { appHttpClient() } }) }.koin
        val appClient: OkHttpClient = koin.get()
        ktor = HttpClient(OkHttp) { engine { preconfigured = appClient } }
        knotengruen = Knotengruen {
            nodes(
                CommonNodes,
                FunctionNodes,
                SequenceNodes,
                NetworkNodes(transport = HttpTransports.okHttp(appClient)),
                HostNodes(),
                ExtraNodes(locationProvider = FAKE_LOCATION),
                ContribNodes()
            )
            logger(LogLevel.INFO) { Log.i(TAG_RUNTIME, it.message) }
            // The runtime's wall clock (`Date.now()` of the flows); a library's tests pass a virtual one
            clock = KnotengruenClock { System.currentTimeMillis() }
            // Host options of the function / contrib node modules (no opt-in needed); later registrations win
            nodes(FunctionNodes(filterStateInContext = true), ContribNodes(counterStateInContext = true))
        }
        scope.launch {
            launch {
                val status = runCatching { ktor.get("https://example.com/").status.value }
                Log.i(TAG, "ktor2 statusCode=${status.getOrElse { it.toString() }}")
            }
            for (channel in listOf("https", "cleartext")) {
                launch(start = CoroutineStart.UNDISPATCHED) {
                    knotengruen.host.channel(channel).messages.collect { msg ->
                        Log.i(TAG, "$channel statusCode=${msg["statusCode"]?.toJsString()} payload=${msg["payload"]?.toJsString()?.take(80)}")
                    }
                }
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                knotengruen.uncaughtErrors.collect { Log.e(TAG, "flow error in ${it.nodeType}: ${it.message}") }
            }
            val revision = knotengruen.setFlows(FLOWS)
            knotengruen.start()
            Log.i(TAG, "flows deployed and started, revision ${revision.take(12)}, ${knotengruen.nodeTypes.size} node types")
        }
    }

    /** The app's client, as a production app would configure it (network binding, interceptors, connection specs). */
    private fun appHttpClient(): OkHttpClient {
        val network = getSystemService(ConnectivityManager::class.java).activeNetwork
        Log.i(TAG, "app client bound to network $network")
        val tls13 = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS).tlsVersions(TlsVersion.TLS_1_3).build()
        return OkHttpClient.Builder().apply {
            if (network != null) {
                socketFactory(network.socketFactory)
                dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
                })
            }
            connectionSpecs(listOf(tls13, ConnectionSpec.CLEARTEXT))
            addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("X-App-Language", "de-DE").build())
            }
            addNetworkInterceptor { chain ->
                val tls = chain.connection()?.handshake()?.tlsVersion?.javaName ?: "none"
                Log.i(TAG, "app interceptor: ${chain.request().method} ${chain.request().url} tls=$tls")
                chain.proceed(chain.request())
            }
        }.build()
    }

    override fun onDestroy() {
        runBlocking { knotengruen.close() }
        ktor.close()
        stopKoin()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val TAG = "KnotengruenConsumer"
        const val TAG_RUNTIME = "KnotengruenRuntime"

        private fun request(id: String, url: String, channel: String, y: Int) = """
            {"id":"i$id","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"","payloadType":"date","once":true,"onceDelay":"0.5","repeat":"","wires":[["r$id"]],"x":100,"y":$y},
            {"id":"r$id","type":"http request","z":"t1","method":"GET","ret":"txt","url":"$url","wires":[["o$id"]],"x":300,"y":$y},
            {"id":"o$id","type":"host out","z":"t1","channel":"$channel","wires":[],"x":500,"y":$y}
        """.trimIndent()

        val FLOWS = """
            [{"id":"t1","type":"tab","label":"consumer check"},
            ${request("1", "https://example.com/", "https", 40)},
            ${request("2", "http://example.com/", "cleartext", 100)}]
        """.trimIndent()
    }
}

/** A fixed position for `location_switch` (a real app would ask the platform's location service). */
private val FAKE_LOCATION = LocationProvider { Location(lat = 48.137, lng = 11.575) }
