package io.github.valtechmobility.knotengruen.samples.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import io.github.valtechmobility.knotengruen.core.model.KgNumber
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Long-running service that embeds the Knotengruen runtime (DECISIONS D14).
 *
 * System-app case: the app is a system app started by a system component in the user context (e.g. a
 * `persistent` app or a bound service), so it neither needs a foreground notification nor an exported service. This
 * sample runs as a regular app and therefore uses a foreground service to stay alive.
 *
 * Lifecycle: [onCreate] builds the runtime with flows persisted in `files/flows` ([FileFlowStorage]) and a
 * `localfilesystem` context store in the same user directory, starts the stored flows, then asks the [FlowBackend]
 * for newer flows. Commands are processed one at a time in [commands]. [onDestroy] closes the runtime (stops the
 * flows and flushes the context store) before the service goes away.
 *
 * Failures (stored flows that cannot start, a corrupt context file, a full disk, an unreachable backend) are logged
 * and the service keeps running, so a later backend sync can repair the state: an exception escaping a coroutine
 * would kill the process and `START_STICKY` would restart it into the same failure (crash loop).
 *
 * adb commands (see README): `--es action sync|signal|simulate` with `--ef speed <km/h>` / `--ez enabled <bool>`.
 */
class KnotengruenService : Service() {
    // last line of defence: report instead of letting the default handler kill the process (crash loop)
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "unexpected failure, service keeps running", e) }
    )
    private val commands = Channel<Intent>(Channel.UNLIMITED)
    private lateinit var knotengruen: Knotengruen
    private lateinit var backend: FlowBackend
    private var simulator: Job? = null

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
            contextStorage =
                KgObject().also { it["default"] = KgObject().also { s -> s["module"] = KgString("localfilesystem") } }
            storage = FileFlowStorage(userDir, ioContext = Dispatchers.IO)
            nodeCloseTimeout = NODE_CLOSE_TIMEOUT_MS // below CLOSE_TIMEOUT_MS: a slow node cannot outlast the wait
            logger(LogLevel.INFO) { Log.println(priorityOf(it.level), TAG_RUNTIME, it.message) }
        }
        backend = FlowBackend(this)
        scope.launch { run() }
        Log.i(TAG, "service created, user dir $userDir")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground() // every start-foreground-service call must be answered
        if (intent != null) commands.trySend(intent)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.i(TAG, "service destroyed, closing runtime")
        simulator?.cancel()
        // Closing flushes the localfilesystem context store; block briefly so a quick restart never sees two
        // runtimes on the same files (onDestroy runs on the main thread, below the 20 s service timeout). Cancel the
        // work first so no backend deploy holds the lifecycle lock; close() then takes at most about nodeCloseTimeout
        // plus the flush and always ends CLOSED, even if this wait expires or close() throws.
        scope.cancel()
        try {
            val closed = runBlocking { withTimeoutOrNull(CLOSE_TIMEOUT_MS) { knotengruen.close() } }
            if (closed == null) Log.w(TAG, "runtime did not close within $CLOSE_TIMEOUT_MS ms")
        } catch (e: Exception) {
            Log.e(TAG, "closing the runtime failed (e.g. context flush)", e) // closed anyway; never crash here
        }
        super.onDestroy()
    }

    private suspend fun run() {
        val host = knotengruen.host
        // Subscribe before the flows start so no message is dropped (UNDISPATCHED subscribes synchronously).
        collect(host.channel("alerts").messages) { Log.w(TAG, "ALERT ${it["payload"].toJsString()}") }
        collect(host.channel("telemetry").messages) { Log.i(TAG, "telemetry ${it["payload"].toJsString()}") }
        collect(host.channel("heartbeat").messages) { Log.i(TAG, "heartbeat ${it["payload"].toJsString()}") }
        collect(knotengruen.uncaughtErrors) { Log.e(TAG, "flow error in ${it.nodeType} ${it.nodeId}: ${it.message}") }

        start()
        sync()
        setSimulator(true)
        for (intent in commands) {
            try {
                handle(intent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "command ${intent.getStringExtra(EXTRA_ACTION)} failed", e) // keep serving commands
            }
        }
    }

    /** Starts the stored flows; a failure is reported and the service waits for the backend's flows. */
    private suspend fun start() {
        try {
            knotengruen.start() // the flows deployed last time, from files/flows/flows.json
            Log.i(TAG, "runtime started with stored flows, revision ${knotengruen.getFlows().revision}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: MissingTypesException) {
            // remembered by the runtime: the next successful setFlows starts the flows
            Log.e(TAG, "stored flows use unknown node types ${e.types}; waiting for the backend")
        } catch (e: Exception) {
            // e.g. ContextStoreException (corrupt context file), IOException; a real host reports this
            Log.e(TAG, "runtime failed to start; waiting for the backend", e)
        }
    }

    private suspend fun handle(intent: Intent) {
        when (intent.getStringExtra(EXTRA_ACTION)) {
            null -> Unit
            "sync" -> sync()
            "signal" -> sendSpeed(intent.getFloatExtra("speed", 0f).toDouble())
            "simulate" -> setSimulator(intent.getBooleanExtra("enabled", true))
            else -> Log.w(TAG, "unknown action ${intent.getStringExtra(EXTRA_ACTION)}")
        }
    }

    /** Deploys the backend's flows if they changed since the last successful deploy. */
    private suspend fun sync() {
        try {
            val flows = backend.fetch()
            if (flows.version == backend.deployedVersion) {
                Log.i(TAG, "backend flows unchanged (version ${flows.version.take(VERSION_PREFIX)})")
                return
            }
            val revision = knotengruen.setFlows(flows.json)
            backend.deployedVersion = flows.version
            Log.i(
                TAG,
                "deployed backend flows from ${flows.source} " +
                    "(version ${flows.version.take(VERSION_PREFIX)}, revision $revision)"
            )
            // after missing types the deploy started the flows; other start failures get another chance here
            if (knotengruen.state.value == Knotengruen.State.CREATED) start()
        } catch (e: MissingTypesException) {
            // D21: nothing is deployed or saved; a real host reports this to its backend
            Log.e(TAG, "backend flows rejected: missing node types ${e.types}")
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "backend flows rejected: ${e.message}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "backend sync failed", e) // I/O, storage: retried with the next sync
        }
    }

    private suspend fun sendSpeed(speed: Double) {
        val receivers = knotengruen.host.channel("vehicle.speed").send(
            KgObject().also {
                it["topic"] = KgString("vehicle.speed")
                it["payload"] = KgNumber(speed)
            }
        )
        if (receivers == 0) Log.w(TAG, "no running 'host in' node for vehicle.speed")
    }

    private fun setSimulator(enabled: Boolean) {
        simulator?.cancel()
        simulator = if (enabled) scope.launch { VehicleSignalSimulator.speeds().collect { sendSpeed(it) } } else null
        Log.i(TAG, "simulator ${if (enabled) "on" else "off"}")
    }

    private fun <T> collect(flow: Flow<T>, action: (T) -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { action(it) } }
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Knotengruen runtime", NotificationManager.IMPORTANCE_LOW)
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Knotengruen runtime")
            .setContentText("Flows are running")
            .setOngoing(true)
            .build()
        // targetSdk 33: no foreground service type (FOREGROUND_SERVICE_TYPE_SPECIAL_USE needs API 34)
        startForeground(NOTIFICATION_ID, notification)
    }

    companion object {
        const val TAG = "KnotengruenService"
        const val TAG_RUNTIME = "Knotengruen"
        const val EXTRA_ACTION = "action"
        private const val CHANNEL_ID = "knotengruen"
        private const val NOTIFICATION_ID = 1
        private const val CLOSE_TIMEOUT_MS = 10_000L
        private const val NODE_CLOSE_TIMEOUT_MS = 5_000

        /** Starts (or sends a command to) the service. */
        fun start(context: Context, action: String? = null) {
            val intent = Intent(context, KnotengruenService::class.java)
            if (action != null) intent.putExtra(EXTRA_ACTION, action)
            context.startForegroundService(intent)
        }

        private fun priorityOf(level: LogLevel) = when (level) {
            LogLevel.FATAL, LogLevel.ERROR -> Log.ERROR
            LogLevel.WARN -> Log.WARN
            LogLevel.INFO -> Log.INFO
            else -> Log.DEBUG
        }
    }
}

/** Characters of a flow version hash shown in log lines. */
private const val VERSION_PREFIX = 12

/** A fixed position for `location_switch` (a real app would ask the platform's location service). */
private val FAKE_LOCATION = LocationProvider { Location(lat = 48.137, lng = 11.575) }
