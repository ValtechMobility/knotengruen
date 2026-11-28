package io.github.valtechmobility.knotengruen.samples.demo

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdmin
import io.github.valtechmobility.knotengruen.admin.embed.KnotengruenAdminConfig
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.MissingTypesException
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.Location
import io.github.valtechmobility.knotengruen.nodes.extra.LocationProvider
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.nodes.host.host
import io.github.valtechmobility.knotengruen.nodes.network.NetworkNodes
import io.github.valtechmobility.knotengruen.nodes.sequence.SequenceNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Runs the Knotengruen runtime and the editor/Admin API on `http://127.0.0.1:1880/` (loopback only) while the demo is
 * open. A foreground service keeps the server reachable when the editor is opened in an external browser (a cached
 * background app would be frozen).
 *
 * Runtime: all node modules + host nodes, flows in `files/flows/flows.json` ([FileFlowStorage]), `localfilesystem`
 * context. Editor: the stock 5.0.8 editor read directly from the APK assets ([AssetManagerAssetSource]). Messages
 * that flows send to the host channel `demo` (host out node) are logged with tag `KnotengruenDemo`.
 */
class EditorService : Service() {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "unexpected failure, service keeps running", e) }
    )
    private lateinit var knotengruen: Knotengruen
    private lateinit var admin: KnotengruenAdmin

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        val userDir = File(filesDir, "flows").apply { mkdirs() }.path
        knotengruen = Knotengruen {
            nodes(
                CommonNodes,
                FunctionNodes,
                SequenceNodes,
                NetworkNodes,
                HostNodes(),
                ExtraNodes(locationProvider = FAKE_LOCATION),
                ContribNodes()
            )
            this.userDir = userDir
            contextStorage = KgObject().also {
                it["default"] = KgObject().also { s -> s["module"] = KgString("localfilesystem") }
            }
            storage = FileFlowStorage(userDir, ioContext = Dispatchers.IO)
            nodeCloseTimeout = NODE_CLOSE_TIMEOUT_MS // below CLOSE_TIMEOUT_MS: a slow node cannot outlast the wait
            logger(LogLevel.INFO) { Log.println(priorityOf(it.level), TAG_RUNTIME, it.message) }
        }
        admin = KnotengruenAdmin(
            knotengruen,
            KnotengruenAdminConfig(
                editorClient = AssetManagerAssetSource(assets, "editor/editor-client"),
                nodes = AssetManagerAssetSource(assets, "editor/nodes"),
                settingsStore = PrefsAdminSettingsStore(getSharedPreferences("editor", MODE_PRIVATE))
            )
        )
        scope.launch { run() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.i(TAG, "service destroyed, closing editor and runtime")
        url.value = null
        // Closing flushes the localfilesystem context store (onDestroy runs on the main thread; bounded wait). The
        // admin server is stopped first so no editor deploy holds the lifecycle lock; close() always ends CLOSED.
        scope.cancel()
        try {
            val closed = runBlocking {
                withTimeoutOrNull(CLOSE_TIMEOUT_MS) {
                    admin.stop()
                    knotengruen.close()
                }
            }
            if (closed == null) Log.w(TAG, "runtime did not close within $CLOSE_TIMEOUT_MS ms")
        } catch (e: Exception) {
            Log.e(TAG, "closing the editor or runtime failed", e) // closed anyway; never crash in onDestroy
        }
        super.onDestroy()
    }

    private suspend fun run() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            knotengruen.host.channel(HOST_CHANNEL).messages.collect {
                Log.i(TAG, "host out '$HOST_CHANNEL': ${it["payload"].toJsString()}")
            }
        }
        try {
            knotengruen.start()
            Log.i(TAG, "runtime started, revision ${knotengruen.getFlows().revision}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: MissingTypesException) {
            Log.e(TAG, "stored flows use unknown node types ${e.types}") // a deploy from the editor starts new flows
        } catch (e: Exception) {
            Log.e(TAG, "runtime failed to start", e) // keep the editor up so the flows can be fixed
        }
        val port = try {
            admin.start(PORT, "127.0.0.1")
        } catch (e: java.io.IOException) {
            Log.e(TAG, "editor server failed to start on port $PORT", e)
            return
        }
        url.value = "http://127.0.0.1:$port/"
        Log.i(TAG, "editor ready at ${url.value}")
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Knotengruen editor demo", NotificationManager.IMPORTANCE_LOW)
        )
        val activity = Intent(this, MainActivity::class.java)
        val open = PendingIntent.getActivity(this, 0, activity, PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Knotengruen editor demo")
            .setContentText("http://127.0.0.1:$PORT/")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        // targetSdk 33: no foreground service type (FOREGROUND_SERVICE_TYPE_SPECIAL_USE needs API 34)
        startForeground(NOTIFICATION_ID, notification)
    }

    companion object {
        const val TAG = "KnotengruenDemo"
        const val TAG_RUNTIME = "Knotengruen"
        const val PORT = 1880
        const val HOST_CHANNEL = "demo"
        private const val CHANNEL_ID = "knotengruen-editor"
        private const val NOTIFICATION_ID = 1
        private const val CLOSE_TIMEOUT_MS = 10_000L
        private const val NODE_CLOSE_TIMEOUT_MS = 5_000

        private val url = MutableStateFlow<String?>(null)

        /** The editor URL once the server is listening; null while starting or stopped. */
        val editorUrl: StateFlow<String?> get() = url

        fun start(context: Context) {
            context.startForegroundService(Intent(context, EditorService::class.java))
        }

        private fun priorityOf(level: LogLevel) = when (level) {
            LogLevel.FATAL, LogLevel.ERROR -> Log.ERROR
            LogLevel.WARN -> Log.WARN
            LogLevel.INFO -> Log.INFO
            else -> Log.DEBUG
        }
    }
}

/** A fixed position for `location_switch` (a real app would ask the platform's location service). */
private val FAKE_LOCATION = LocationProvider { Location(lat = 48.137, lng = 11.575) }
