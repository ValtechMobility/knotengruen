# runtime-embed

Kotlin API to run flows compatible with Node-RED® 5.0.8 inside an application, without the HTTP admin API (DECISIONS D14, D17, D18).
Maven `io.github.valtechmobility:knotengruen-runtime-embed`; Kotlin package `io.github.valtechmobility.knotengruen.runtime.embed`.

- `Knotengruen { ... }` — builder: node modules (opt-in), custom `NodeType`s, settings, optional `FlowStorage`, loggers.
- Lifecycle: `start()`, `stop()` (stops the flows and closes the context stores like Node-RED; `start()` opens them
  again), `close()`; flows: `setFlows(json)`, `getFlows()`, `reload()`; `clearContext()`
  (all node/flow/global context, flows stopped).
- Flow run state (Node-RED's "Stop/Start flows"): `stopFlows()` / `startFlows()` stop and start the flows of a started
  runtime without undeploying them; `flowState` observes it; the state is kept by the `FlowStorage`
  (`FileFlowStorage`: `runtimeFlowState` in `.config.runtime.json`), so a restart keeps stopped flows stopped.
- Observability (hot `Flow`s): `events`, `statuses`, `debugMessages`, `logs(level)`, `uncaughtErrors`, `state`.
- `FileFlowStorage(dir)` — `flows.json` / `flows_cred.json` (plain credentials, D19) compatible with Node-RED; like the
  Node-RED runtime, files are indented only if the `flowFilePretty` setting is true (or `pretty = true` is passed), D23.
- Host bridge nodes `host in` / `host out` live in `:nodes-host` (`knotengruen.host.channel("x")`).
- Texts come from message catalogs (D48): `Knotengruen { }` uses Node-RED's en-US runtime texts (`core-runtime-messages`) and
  those of the node modules; `Knotengruen(KnotengruenMessages.None) { }` keeps them out of the app (texts are keys) — see
  docs/user/embedding.md section 1a.

All suspending functions may be called from any thread; flows run on `KnotengruenConfig.dispatcher` limited to
parallelism 1 (D8), so a host may pass any dispatcher. Runtime internals reachable through `advanced` need
`@OptIn(InternalKnotengruenApi::class)` (D37, docs/user/embedding.md section 6).

## Several runtimes in one process

Several `Knotengruen` instances may run side by side (DECISIONS D36); nothing is shared between them except the default
`OkHttpClient` of `http request` and the transport of the default `http request` node type (thread-safe, never
closed by nodes). The host must give each runtime

- its own node module instances where they hold state: **one `HostNodes()` per runtime** (`CommonNodes` etc. are
  stateless objects and may be reused);
- its own directories: separate `FileFlowStorage(dir)` and `userDir` (the `localfilesystem` context store writes to
  `<userDir>/context`);
- its own admin port if `admin-embed` is used.

Each runtime has its own single-threaded view of its dispatcher (two runtimes given the same single-threaded
dispatcher, e.g. the main thread, share that thread), so on Android/JVM a CPU-bound node in one runtime does not delay
another runtime; on Node.js all runtimes share the event loop. See `MultiRuntimeTest`.

## Usage in a long-running service

Condensed from `samples/android-service` (`KnotengruenService`); docs/user/embedding.md section 1 explains each point.

```kotlin
class FlowService(private val dataDir: String, private val backend: FlowBackend) {
    // a failure must never escape: on Android it kills the process and a sticky restart loops into it again
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> report("unexpected", e) }
    )
    private val knotengruen = Knotengruen {
        nodes(CommonNodes, FunctionNodes, SequenceNodes, NetworkNodes, HostNodes())
        nodeTypes(VehicleSignalNode.type)                       // host-specific node type
        userDir = dataDir                                       // localfilesystem context store
        contextStorage = KgJson.parse("""{"default":{"module":"localfilesystem"}}""") as KgObject
        storage = FileFlowStorage(dataDir, ioContext = Dispatchers.IO) // last deployed flows survive restarts
        nodeCloseTimeout = 5_000                                // below the close wait in onDestroy
        logger(LogLevel.WARN) { log.warn("node-red: ${it.message}") }
    }

    fun onCreate() {
        // subscribe synchronously (UNDISPATCHED) before start(), so early messages (inject "once") are not lost
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            knotengruen.uncaughtErrors.collect { report(it.nodeId, it.message) }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            knotengruen.host.channel("alerts").messages.collect { msg -> showAlert(msg["payload"].toJsString()) }
        }
        scope.launch {
            try {
                knotengruen.start()                                 // runs the stored flows
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {                            // MissingTypes, ContextStore, I/O: keep running
                report("start failed", e)                       // after MissingTypes the next setFlows starts
            }
            backend.flowUpdates().collect { json ->             // flows pushed by the cloud backend
                try {
                    knotengruen.setFlows(json)                      // validates, saves, deploys
                } catch (e: CancellationException) {
                    throw e
                } catch (e: MissingTypesException) {
                    backend.reject("missing node types: ${e.types}")
                } catch (e: Exception) {                        // invalid JSON, I/O (e.g. disk full)
                    backend.reject(e.message ?: e.toString())
                }
            }
        }
    }

    fun onSignal(speed: Double) = scope.launch {
        knotengruen.host.channel("signals").send(KgObject().also { it["payload"] = KgNumber(speed) })
    }

    // await close (flushes the context store) so a restarted instance never shares unflushed files; cancel the work
    // first so no deploy holds the lifecycle lock, and never let a close failure crash the host
    fun onDestroy() {
        scope.cancel()
        try {
            runBlocking { withTimeoutOrNull(10_000) { knotengruen.close() } }
        } catch (e: Exception) {
            report("close failed", e)                           // the runtime is closed anyway
        }
    }
}
```

`FlowBackend`, `VehicleSignalNode`, `report`, `showAlert` and `log` stand for host code.

## Dependency injection

The library has no DI framework (DECISIONS D34): `Knotengruen` is a plain object and a `NodeType`'s factory is a plain
lambda, so a host binds both with its own DI and passes its services to custom nodes through the factory, e.g. with
Koin in the app:

```kotlin
class VehicleSignalNode(env: NodeEnv, private val signals: SignalService) : KgNode(env) {
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        msg["payload"] = KgNumber(signals.speed())
        send(msg)
        done()
    }
}

val appModule = module {                                        // the app's DI (here Koin), not Knotengruen's
    single { SignalService() }
    single {
        val signals = get<SignalService>()
        Knotengruen {
            nodes(CommonNodes, FunctionNodes)
            nodeTypes(NodeType("vehicle signal", "vehicle/signal") { env -> VehicleSignalNode(env, signals) })
        }
    }
}
```

## http request with the app's own OkHttpClient (Android/JVM)

On Android/JVM the `http request` node runs on **OkHttp 4.x** (DECISIONS D27; the published `nodes-network`
artifacts require `com.squareup.okhttp3:okhttp` strictly `[4.9.3,4.13)`, preferring 4.12.0, D32). By default it uses its own `OkHttpClient()`; an app
can pass its own client instead, so flows use the app's network binding, interceptors, TLS settings and trust store:

```kotlin
val appClient = OkHttpClient.Builder()
    .socketFactory(network.socketFactory)                       // bound to an android.net.Network
    .dns(object : Dns { override fun lookup(hostname: String) = network.getAllByName(hostname).toList() })
    .addInterceptor(languageInterceptor)
    .connectionSpecs(listOf(ConnectionSpec.RESTRICTED_TLS, ConnectionSpec.CLEARTEXT))
    .sslSocketFactory(appSslSocketFactory, appTrustManager)    // custom trust store
    .build()

val knotengruen = Knotengruen {
    nodes(CommonNodes, FunctionNodes, SequenceNodes, NetworkNodes(transport = HttpTransports.okHttp(appClient)), HostNodes())
}
```

The node derives its client once with `appClient.newBuilder()` (shared dispatcher threads and connection pool) and
changes only what Node-RED's semantics need: no automatic redirects (the node follows them itself), no retries, no
OkHttp timeouts (`httpRequestTimeout` / `msg.requestTimeout` apply per request), no cookie jar (the node keeps cookies
per request), no response cache, no transparent gzip, no empty body on DELETE/OPTIONS, and its own request queue
(flow requests do not occupy the app's `Dispatcher` queue) capped at 256 requests in flight in total and 64 per host
per `HttpTransports.okHttp(…)` call instead of OkHttp's 64 / 5; change the caps with
`HttpTransports.okHttp(appClient, HttpRequestLimits(…))`. Requests above a cap wait, and the wait counts toward the
request timeout. TLS, trust, certificate pinning, proxy, DNS, socket factory, interceptors and authenticator stay as
the app configured them. The client is never closed by knotengruen. The node sets no `User-Agent` of its own:
an app interceptor may set one, otherwise OkHttp sends `okhttp/<version>`; a `User-Agent` in `msg.headers` is sent as
given.

To make the requests yourself instead (own HTTP stack, rewriting, caching, test doubles) pass any
`HttpTransport`: `NetworkNodes(transport = HttpTransport { request -> … })`; the rules a transport must follow are in
[embedding.md](../docs/user/embedding.md) ("http request / OkHttp").

## Host placeholders in http request URLs

`NetworkNodes(urlExpander = HttpUrlExpander { url, msg -> … })` (optionally with `transport = …`) passes the
**configured** URL of every `http request` node to the host once per message, before Node-RED's mustache rendering,
e.g. to fill in a backend address the flow author cannot know:

```kotlin
val knotengruen = Knotengruen {
    nodes(NetworkNodes(urlExpander = { url, _ -> url.replace("{backend}", backendBaseUrl) }), /* … */)
}
```

Order per message: configured URL → hook → `{{…}}` mustache on the hook's result → "No url specified" if empty →
non-http schemes rejected → `http://` added. `msg.url` (used when no URL is configured) never goes through the hook.
`msg` is a copy (changes are ignored). The hook runs on the runtime dispatcher and may suspend; switch to another
dispatcher for blocking work. A thrown exception is a node error with the exception's message (no request; catch
nodes receive it), like "No url specified". The request timeout does not cover the hook: bound slow work yourself. Node.js: `createRuntime({ httpUrlExpander: (url, msg) => … })`.

The Android/JVM runtime artifacts do not depend on Ktor: http request uses OkHttp directly, so the app
may use any Ktor version; `admin-embed` uses Ktor 2.1.3 (works next to a Ktor 2.1.3 host).

**Security:** the app's interceptors and authenticator run for **every** request a flow makes, to any URL a flow
author enters. Scope auth-token interceptors to the hosts they belong to, or pass a dedicated client for Node-RED.
