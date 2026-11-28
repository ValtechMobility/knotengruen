# Embedding Knotengruen

How to run flows compatible with Node-RED® 5.0.8 inside your own application with Knotengruen. Start with
[getting-started-android-jvm.md](getting-started-android-jvm.md); this guide connects the other pieces, the API details live in
the module READMEs and KDoc:

| Topic | Reference |
|---|---|
| Kotlin embedding API (`Knotengruen { }`, lifecycle, observability, DI, OkHttp client) | [`runtime-embed/README.md`](../../runtime-embed/README.md) |
| Android background service (production shape) | [`samples/android-service/README.md`](../../samples/android-service/README.md) |
| Android app with the stock editor | [`samples/android-demo/README.md`](../../samples/android-demo/README.md) |
| Consumer toolchain check | [`samples/android-compat-consumer/README.md`](../../samples/android-compat-consumer/README.md) |
| Node.js packages | [`nodejs.md`](nodejs.md) |
| Migration from a port or older embedding | [`migration.md`](migration.md) |
| Node.js runtime package | [`host-node-runtime/README.md`](../../host-node-runtime/README.md) |
| Node.js editor/admin package + CLI | removed, not part of the repository for now (see [`nodejs.md`](nodejs.md)) |
| What differs from Node-RED | [`compatibility.md`](../reference/compatibility.md) |
| Node-RED API item → Knotengruen API (for hosts migrating from a hand-written port) | [`api-mapping.md`](../reference/api-mapping.md) |
| Design decisions (Dxx) | [`DECISIONS.md`](../project/DECISIONS.md) |

Maven group `io.github.valtechmobility`, Kotlin packages `io.github.valtechmobility.knotengruen.*`. Artifacts are named
`knotengruen-<module>` (e.g. `io.github.valtechmobility:knotengruen-runtime-embed`): `runtime-embed` (API, pulls in
`core-runtime` + `core-model`), node modules `nodes-common`, `nodes-function`, `nodes-sequence`, `nodes-network`
(opt-in), `nodes-host` (host bridge), `nodes-extra` (Knotengruen's own node types, e.g. `start`; opt-in, D46),
`nodes-contrib` (ports of community node packages: `throttle`, `counter`; opt-in, D47), `admin-embed`
(editor/admin HTTP API, demo/dev use only, D15), `runtime-embed-testing` (test support for your flows: virtual time,
the `test` node type; a test dependency, see [section 1b](#1b-time-runtime-clock-tests-in-virtual-time)).

**Editor:** `admin-embed` (Android/JVM) serves the unmodified Node-RED® 5.0.8 editor, mainly for development and
debugging (the Node.js admin `knotengruen-admin` is not part of the repository for now). It is not rebranded, so it
shows the Node-RED name and logo; Knotengruen is not affiliated with
the Node-RED project (see the [disclaimer](../../README.md#disclaimer)).

Runtime artifacts contain no editor content (D48, enforced by `runtimeArtifactsCheck`): node definitions, help, icons
and editor scripts of the non-core node sets live in `nodes-host-editor`, `nodes-extra-editor` and
`nodes-contrib-editor` (`HostNodeSet`, `ExtraNodeSet`, `ContribNodeSet` in the packages
`io.github.valtechmobility.knotengruen.nodes.<family>.editor`), which only `admin-embed` pulls in. Texts (errors,
warnings, log records, status) live in message catalogs, see [section 1a](#1a-message-catalogs).

## 1. Flow storage, context, and lifecycle

The minimal service setup is in [getting-started-android-jvm.md](getting-started-android-jvm.md#2-android-service-embedding); this section describes the options around it.

- **Flow storage** (D18, D19, D23): optional. With `FileFlowStorage`, `start()` runs the last stored flows and every
  `setFlows` saves them first; files are byte-compatible with Node-RED's localfilesystem storage, credentials are
  stored **unencrypted** — protect the directory (app-private storage). Without storage the host keeps the flows and
  calls `setFlows` after each start.
- **Context**: `localfilesystem` writes `<userDir>/context/...` (Node-RED layout); writes are cached and flushed every
  30 s and on `close()`. A normal deploy (`setFlows`) runs Node-RED's context `clean`: contexts of nodes and flows that
  are no longer deployed are removed (memory and files), **global context is kept**. Hosts that load completely new
  flows and want no old state call `knotengruen.clearContext()` while flows are not running (before the first `start()` or
  after `stop()`, otherwise `IllegalStateException`): it removes node, flow **and** global context in every configured
  store, including the `localfilesystem` files and pending writes, and resets global context to
  `functionGlobalContext`:
  ```kotlin
  knotengruen.stop(); knotengruen.clearContext(); knotengruen.setFlows(newFlows); knotengruen.start()
  ```
  Custom nodes that must persist a value at once (not after up to 30 s) call `context.flush()` (or
  `flush("<store>")`) after `set` — a Knotengruen extension (R-CTX-13); it writes the pending changes of that cached
  `localfilesystem` store and does nothing for `memory` or uncached stores. Custom `ContextStore`s may override
  `flush()` (default: no-op).
  Several keys can be read or written with one call, like Node-RED's array keys (R-CTX-14):
  `context.flow.get(listOf("a", "b"), "file")` returns the values in key order,
  `context.flow.set(listOf("a", "b"), listOf(v1, v2), "file")` sets them (missing values become `null`). As in
  Node-RED, array keys are plain property expressions: the store comes from the `store` argument only (a
  `#:(store)::` prefix or `$parent.` in a key is not interpreted). Custom `ContextStore`s may override
  `get(scope, keys)` / `set(scope, keys, values)` to handle all keys in one step (default: one call per key); a store
  that delegates with `by` and overrides the single-key `get`/`set` must override these too.
- **Extra nodes** (`nodes-extra`, D46): `nodes(…, ExtraNodes())` registers Knotengruen's own types; `admin-embed`
  then serves their editor sets (module `knotengruen-extra`) automatically. `start` sends one
  message 100 ms after the first start and remembers that in its node context (`started`, default store, flushed at
  once): with a `localfilesystem` default store it fires once per installation (until the node is deleted from the
  flows); with `memory` once per process — and without any `contextStorage` setting again after every flow restart,
  because Node-RED deletes node context on close then. Its message is built from `props` like inject's (typed
  inputs `{p, v, vt}`), except that an empty `p` is `payload` and a missing `vt` is a timestamp in ms from
  `KnotengruenConfig.clock`: `[{}]` sends `{payload: <now>}`; without `props` the message is `{_msgid}` only.
  `datetime_switch` routes by the current local time: the runtime's clock (`KnotengruenConfig.clock`, see
  "1b. Time") in the `KnotengruenTimeZone` of `ExtraNodes(timeZone)` (default: the system time zone, looked up for every message
  so a device time-zone change applies at once).
  `location_switch` routes by the current position from a `LocationProvider` (`fun interface` with
  `suspend fun getLocation(): Location?`, `Location(lat, lng)` in WGS 84 degrees), passed as
  `ExtraNodes(locationProvider = { … })` (Node.js: option `locationProvider`, a function returning `{lat, lng}`,
  `null` or a Promise of these). It is called once per message on the runtime dispatcher — switch to another
  dispatcher for blocking work; messages wait in arrival order while it suspends, and closing the flows cancels a
  pending call. Return `null` without a position fix (the message is dropped, debug log only); NaN or out-of-range
  coordinates count as no fix; a thrown exception goes to catch nodes. A slow provider delays every message of that
  node, so return the last known position quickly (e.g. from a cached fused-location callback) instead of waiting
  for a new fix. Without a provider, `location_switch` nodes fail to start. Its editor map loads tiles from OpenStreetMap by default (the
  browser needs network access); hosts set their own tile server with `KnotengruenAdminConfig(locationSwitchMapTiles =
  MapTiles(urlTemplate, attribution, maxZoom))` (`io.github.valtechmobility.knotengruen.nodes.extra.editor.MapTiles`),
  recommended for more than occasional editing (OpenStreetMap tile usage policy).
- **Contrib nodes** (`nodes-contrib`, D47): `nodes(…, ContribNodes())` registers ports of community packages,
  behaviour-identical to the published versions: `throttle` (node-red-contrib-throttle 0.1.7) and `counter`
  (node-red-contrib-counter 0.1.6). `admin-embed` serves the packages' unchanged editor HTML
  and icons as node sets of the original modules, so flows exported from Node-RED with these packages deploy
  unchanged.
  The throttle time mode reads `Date.now()` from the runtime's clock (`KnotengruenConfig.clock`, "1b. Time").
- **Node state in context** (Knotengruen extension, off by default): `nodes(FunctionNodes(filterStateInContext
  = true), ContribNodes(counterStateInContext = true))` keeps the filter (`rbe`) node's last values (node context
  keys `previous` + `previousConfig`) and the counter's count (`count` + `countConfig`) in node context of the
  default store instead of in memory. The editors are unchanged; the host decides per node type. The state survives
  restarts only with a persistent default store (`contextStorage` default `localfilesystem`, written by the store's
  `flushInterval` and on `close()`, not per message: a hard kill can lose up to `flushInterval` seconds of changes);
  without a configured store Node-RED deletes node context on every stop. The state is discarded exactly when
  Node-RED's deploy diff counts the node as changed (any property except position and wires, also the name;
  `KgNode.configChange`), so an edit behaves like Node-RED's fresh node while restarts keep the state;
  `msg.reset` and removing the node start over too. Node.js: options `filterStateInContext` /
  `counterStateInContext`, CLI `--filter-state-in-context` / `--counter-state-in-context`. Divergences:
  [compatibility.md](../reference/compatibility.md) "Nodes".
- **Unknown node types**: `setFlows` throws `MissingTypesException` and leaves the running flows untouched (D21);
  report the problem to your backend.
- **http request / OkHttp** (D27, D32): Android/JVM use OkHttp 4.x (strictly `[4.9.3,4.13)`, prefers 4.12.0;
  an app's 4.9.3–4.12.x is kept). Pass the app's own
  client with `NetworkNodes(transport = HttpTransports.okHttp(appClient))` to get its network binding, DNS, trust
  store, pinning and interceptors (`HttpTransports.okHttp(appClient, HttpRequestLimits(…))` changes the concurrency
  caps).
  **Security:** the app's interceptors and authenticator then run for *every* request a flow makes, to any URL a flow
  author enters — scope token interceptors to their hosts or pass a dedicated client. Cleartext `http://` needs the
  app's network security config. The node sets no `User-Agent` of its own: the app's interceptors decide,
  else OkHttp sends `okhttp/<version>` (Node.js: none); `msg.headers` can still set one. Details: runtime-embed
  README and [compatibility.md](../reference/compatibility.md) "Android host".
- **Host-supplied HTTP transport** (Knotengruen extension): `NetworkNodes(transport = HttpTransport { request
  -> HttpTransportResponse(status, headers, body) })` makes the http request node's requests through the host (own
  HTTP stack, rewriting, caching, test doubles, no network). `HttpTransport` is a `fun interface` with one
  `suspend fun exchange(request: HttpTransportRequest): HttpTransportResponse` (package
  `io.github.valtechmobility.knotengruen.nodes.network.http`); `HttpTransports.default` is the platform default
  (OkHttp on Android/JVM, Node's http/https on Node.js; created on first use, shared, thread-safe) and can be wrapped:
  ```kotlin
  NetworkNodes(transport = HttpTransport { r ->
      if (r.url.endsWith("/cached")) HttpTransportResponse(200, listOf("Content-Type" to "text/plain"), "hi".encodeToByteArray())
      else HttpTransports.default.exchange(r)        // rewrite with r.copy(url = …, headers = …) if needed
  })
  ```
  `HttpTransportRequest` has `method`, `url` (final, no credentials or fragment), `headers` (send order, repeated names
  allowed), `body` (`ByteArray?`), `timeoutMillis` (informational), `copy(…)` and `header(name)`;
  `HttpTransportResponse` has `status`, `headers` (any case, decoded text), `body` (raw bytes). The node keeps all
  Node-RED semantics (URL building, headers, body encoding, basic/bearer/digest auth, cookies, redirects, timeout,
  mapping to `msg`); a transport is one wire exchange.
  - **Must:** send method, URL, headers and body as given (it may send the body's real length instead of a flow-set
    `Content-Length`); return the status, all header lines and the raw body; return 3xx (with `Location`) and 401
    (with `WWW-Authenticate`) as-is; be thread-safe and non-blocking (blocking work in `withContext(Dispatchers.IO)`).
    Do not modify `request.body` (shared across redirect hops and the digest retry). The node has already checked
    header names (not an HTTP token: `ERR_INVALID_HTTP_TOKEN`) and values (`ERR_INVALID_CHAR`) like Node.js, so
    invalid headers never reach the transport.
  - **Must not:** follow redirects (with Ktor: `followRedirects = false`, no `HttpRedirect` plugin), keep cookies,
    retry (or hide failures), cache, decompress or add `Accept-Encoding` (Ktor: no `ContentEncoding` plugin), add
    authentication from the URL.
  - **Threading and cancellation:** one instance serves all nodes of all runtimes using the module, called
    concurrently from `Dispatchers.Default` threads (Node.js: the event loop). The node wraps every exchange (each
    redirect hop and the digest retry) in its own timeout (`httpRequestTimeout` / `msg.requestTimeout`) and cancels
    the exchange on timeout and when the node is closed or redeployed: abort the underlying call and let the
    `CancellationException` propagate. A transport that ignores cancellation delays the timeout until it returns.
    A `CancellationException` from the host's own timeout or scope (node still active) is a transport failure
    (`HttpTransportException.ETIMEDOUT` for a timeout).
  - **Errors:** throw `HttpTransportException(code, message?, cause?)` with a Node.js code (constants in its
    companion: `ECONNREFUSED`, `ECONNRESET`, `EHOSTUNREACH`, `ENOTFOUND`, `ETIMEDOUT`, `EPROTO`, certificate codes);
    the node shapes it like Node-RED's error output (`msg.statusCode` = code, `msg.payload`, catch-node error), and
    `ETIMEDOUT` like its own timeout ("no response from server"). `UnsupportedFeatureException` fails the message as
    `unsupported:`; any other exception becomes a `RequestError` (JVM `IOException`s are mapped to their codes).
    `HttpTransports.default` throws `HttpTransportException` too, so a wrapper can catch it and answer itself.
    When wrapping `HttpTransports.default`, return its response unchanged (on Node.js its header values are Latin-1
    byte strings), and note that if you rewrite the URL before calling it, its error messages name the rewritten host.
  - **Limits:** `tls-config` (custom CA, client certificates, no verification), `http proxy`,
    `msg.rejectUnauthorized = false` and GET/HEAD bodies stay `unsupported:` even with a custom transport. Wire
    behaviour (TLS, proxy, `User-Agent`, header encoding) is the host's then. `HttpUrlExpander` is separate: it
    rewrites the configured URL before the node sees it, a URL rewrite inside a transport is invisible to the node
    (`responseUrl`, redirect resolution, cookie domain).
  - Bodies are fully buffered in both directions. Node.js: no `createRuntime` option yet (follow-up); Kotlin/JS
    embedders can use `NetworkNodes(transport = …)`.
- **Host placeholders in http request URLs** (Knotengruen extension): `NetworkNodes(urlExpander =
  HttpUrlExpander { url, msg -> … })` (combinable with `transport = …`; Node.js option `httpUrlExpander: (url, msg)
  => string | Promise<string>`) gets the node's **configured** URL once per message and returns the URL to use.
  Order: configured URL → hook → `{{…}}` mustache on the result (a hook may produce placeholders) → "No url
  specified" if empty → non-http schemes rejected → `http://` added. `msg.url` never goes through the hook; `msg` is
  a copy. Threading: called on the runtime dispatcher, may suspend (calls for several messages can overlap); switch
  dispatcher for blocking work. A thrown exception is a node error with its message (no request, catch nodes receive
  it). The request timeout does not cover the hook: bound slow work yourself (e.g. `withTimeout`, whose timeout is
  then a node error too). Without a hook the behaviour is Node-RED's.
- **No Ktor on Android/JVM**: `runtime-embed`, `core-*`, `nodes-*` and the `*-messages` artifacts have no
  Ktor dependency on Android/JVM (http request talks to OkHttp directly; `noKtorRuntimeCheck` in the build), so the
  app may use any Ktor version. `admin-embed` (editor/admin API) uses Ktor 2.1.3 and works next to a Ktor 2.1.3 host. The http request
  transport is chosen only via `NetworkNodes(transport = …)` (`HttpTransports.default`,
  `HttpTransports.okHttp(appClient, limits)` or your own `HttpTransport`; the earlier client-factory API is
  gone, see [migration.md](migration.md)).
- **Admin in a host's Ktor application** (`adminModule`): it installs Ktor's `IgnoreTrailingSlash` plugin
  application-wide (Ktor 2.1.3's tail-card routes never match a trailing slash otherwise; the admin routes then behave
  like Express' non-strict routing, e.g. `/flows/` = `/flows`), and adds `Connection: close` to responses of requests
  offering a protocol upgrade it does not perform (e.g. the JDK HttpClient's `Upgrade: h2c`): Ktor 2.1.3's CIO server
  would not answer another request on such a connection.
- **Threading** (D8): each `Knotengruen` runs its flows on `KnotengruenConfig.dispatcher` (default `Dispatchers.Default`)
  wrapped with `limitedParallelism(1)`, so any dispatcher is safe — flows never run on two threads at once; a test
  `StandardTestDispatcher` keeps its virtual time. Dispatchers that never dispatch (`Dispatchers.Unconfined`, `UnconfinedTestDispatcher`) are
  rejected by the setter with an `IllegalArgumentException` naming `KnotengruenConfig.dispatcher`. All suspending API
  functions may be called from any thread. Logger callbacks run on the runtime thread and must not block. Custom nodes
  must not block either — use `nodeScope` and `withContext(Dispatchers.IO)` for blocking work. The library itself only
  leaves the runtime dispatcher for: `FileFlowStorage` file I/O (its `ioContext`, default `Dispatchers.Default`; pass
  `Dispatchers.IO` on Android/JVM), `http request` network I/O (`Dispatchers.Default`, results are handled back on the
  runtime dispatcher) and, with `admin-embed`, the Ktor server threads (handlers switch to the runtime dispatcher).
  `localfilesystem` context file I/O is blocking and runs **on** the runtime thread (with `cache`, the default: at
  load, flush and close; with `cache: false`: on every `get`/`set`/`keys`). Observability flows (`events`, `statuses`, `debugMessages`,
  `logs()`, `uncaughtErrors`) are hot and drop the oldest items after 1024 unread ones.
- **Lifecycle**: `start()` / `stop()` / `close()`. Like Node-RED's runtime `stop()`, `stop()` stops the
  flows and then closes the context stores; `start()` opens them again before the flows run:
  - `localfilesystem` writes its pending changes on `stop()` and reads its files again on `start()` (so the
    context survives stop/start and a process that is killed while stopped loses nothing);
  - a configured `memory` store (`contextStorage` with `module: "memory"`) is created anew on `start()`, so its
    context is gone after stop/start, as in Node-RED;
  - without any `contextStorage` setting the default memory store is kept: flow and global context survive,
    node context does not (Node-RED deletes it when a node closes).

  `stopFlows()` (Node-RED's "Stop flows") leaves the stores open: everything survives `stopFlows()`/`startFlows()`.
  As in Node-RED (whose admin API stays reachable after `RED.stop()`), context written while stopped (admin context
  sidebar, `advanced.withRuntime`) goes to the closed stores: a `localfilesystem` store does not write it, and
  `start()` reads the files again, so the change is lost. A host that needs to change context while flows are paused
  uses `stopFlows()`; `clearContext()` after `stop()` works (it opens, clears and closes the stores again). Await `close()` (e.g. from `Service.onDestroy` in a scope you then
  cancel) so the context store is flushed before a new instance uses the same directory. After `close()` every call
  except `close()` fails. `close()` always ends `CLOSED` with all runtime timers cancelled, also if it throws or the
  caller is cancelled; stopping and flushing are not cancellable, so it takes up to about `nodeCloseTimeout`
  (default 15 s) plus the flush — set `nodeCloseTimeout` below your deadline (the samples use 5 s with a 10 s wait).
  A deploy in progress is awaited first (worst case about 2 × `nodeCloseTimeout` plus I/O), so cancel your own work
  (backend sync) before closing; if the wait is cancelled before the lock is free, the runtime is cancelled without
  flushing.
- **Flow run state** (Node-RED's "Stop flows"/"Start flows"): `stopFlows()` stops the flows but not the
  runtime (`state` stays `STARTED`, the deployed flows stay, deploys only save), `startFlows()` runs them again;
  `flowState` (`STARTED`/`STOPPED`) observes it. The state is persisted through the `FlowStorage`
  (`FileFlowStorage`: `runtimeFlowState` in `<directory>/.config.runtime.json`, like Node-RED), so a restarted service
  loads the flows without starting them until `startFlows()` — e.g. a "pause automations" switch that survives a
  reboot. Custom storages implement `getRuntimeFlowState`/`saveRuntimeFlowState`, otherwise the state lives in memory
  only. The editor's Deploy menu offers the same with the runtime setting `runtimeState: {enabled: true, ui: true}`
  (`setting("runtimeState", mapOf("enabled" to true, "ui" to true))` or `KnotengruenAdminConfig.runtimeState`).
- **Failures and recovery** (always-on services): never let an exception escape a service coroutine — on Android it
  kills the process and `START_STICKY` restarts it into the same failure. Give the scope a `CoroutineExceptionHandler`
  and catch `Exception` (rethrow `CancellationException`) around `start()`, `setFlows()` and backend calls, report,
  and keep running (see `KnotengruenService`):

  | Call | Exception | Cause | Recovery |
  |---|---|---|---|
  | `start()`, `reload()` | `MissingTypesException` | stored flows use unregistered types | report; the next successful `setFlows`/`reload` starts the flows (Node-RED's "waiting for types") |
  | `start()` | `ContextStoreException` | invalid `<userDir>/context/**.json` (Node-RED fails too) | report; delete `<userDir>/context` (or the file) and call `start()` again |
  | `start()`, `reload()` | `UnsupportedFeatureException` | encrypted `flows_cred.json` (D19) | report; deploy flows with plain credentials |
  | `start()`, `setFlows()`, `reload()` | kotlinx-io `IOException` | storage not readable/writable (disk full, permissions) | report; retry later (the flows were not deployed) |
  | `setFlows()` | `MissingTypesException`, `IllegalArgumentException` | unknown types (D21), invalid flow JSON | report to the backend; running flows stay |
  | `setFlows()`, `reload()` after a failed `start()` | `ContextStoreException` | the flows were deployed but could not start | report; fix the context and call `start()` |
  | `close()` | kotlinx-io `IOException` and others | flushing the context failed | report (never let it escape `onDestroy`); the runtime is closed anyway |
  | all | `IllegalStateException` | called after `close()` | create a new `Knotengruen` |
- **Logger callbacks** that throw are isolated: the record still reaches the other loggers and `logs()`, and the first
  failure of each logger is reported as a WARN record on `logs()`.
- **Several runtimes per process** (D36) are supported: one `HostNodes()` per runtime, separate storage and `userDir`
  directories, separate admin ports. See the runtime-embed README.



## 1a. Message catalogs

Runtime and node code refer to texts by key (`red.t("<namespace>:<key>")`); the en-US texts are data in separate
modules (D48): `core-runtime-messages` (Node-RED 5.0.8's `node-red` and `runtime` texts that the runtime can emit),
`nodes-host-messages`, `nodes-extra-messages` and `nodes-contrib-messages` (namespace = node set id, e.g.
`node-red-contrib-throttle/throttle`; contrib texts keep the packages' wording). Node modules declare theirs as
`NodeModule.messages`.

**What the core catalogs contain**: an app built from the runtime carries no editor-only texts. The build
takes `messages.json` / `runtime.json` from the `@node-red/nodes` / `@node-red/runtime` npm tarballs and keeps the
texts Node-RED's runtime code refers to (`RED._("…")` in the node implementations, `log._("…")` / `i18n._("…")` in
`@node-red/runtime`), which include every text our Kotlin code uses (checked by `CatalogKeySelectionTest`): `node-red`
121 of 866 texts (about 6.8 KB of 45 KB; labels, placeholders, help and tips are left out), `runtime` 91 of 141 (about
6 KB of 11.5 KB; left out are the Node.js server, registry, palette-install and editor-API texts). Texts are unchanged.
The editor is not affected: the admin serves `/locales/node-red` from `@node-red/nodes` itself. Sizes of a default
build with all node modules, full → trimmed catalogs: `samples:android-service` release APK (R8) 744 130 → 733 362
bytes, `classes.dex` 1 192 116 → 1 147 860 bytes; `host-node-runtime` production JS 4 392 704 → 4 347 054 bytes (gzip
684 211 → 673 857). A custom node that calls `red.t("node-red:…")` with an editor-only key gets the key
([compatibility.md](../reference/compatibility.md#3-behavioural-divergences)).

- **Default** — `Knotengruen { … }` (= `Knotengruen(KnotengruenMessages.Default) { … }`) registers Node-RED's catalogs and those of
  the registered node modules; `runtime-embed` and the node modules depend on the catalog modules, so nothing else is
  needed and every text reads exactly as in Node-RED. The npm package `knotengruen-runtime` is such a default build.
- **Without catalogs** — `Knotengruen(KnotengruenMessages.None) { … }`: every text is its key without namespace (i18next
  fallback, as Node-RED shows a key whose catalog is missing), e.g. `nodes.flows.starting-flows`,
  `host.errors.no-channel`, `throttle.errors.time-limit-nan`. Nothing on this path refers to the catalogs, so
  Android with R8 (`isMinifyEnabled`) and Kotlin/JS production builds drop them by dead-code elimination — measured
  once (full core catalogs then) with all node modules: `samples:android-service` release APK (R8) 744 094 → 727 486 bytes,
  `classes.dex` 1 191 768 → 1 129 228 bytes; `host-node-runtime` production JS 4 391 751 → 4 323 947 bytes (gzip
  684 159 → 667 692); no catalog text was left in either (texts of every catalog checked). A plain JVM app can
  exclude the artifacts, which are then never loaded (verified by `:runtime-embed:jvmTestWithoutMessages`):
  ```kotlin
  configurations.all {
      exclude(group = "io.github.valtechmobility", module = "knotengruen-core-runtime-messages")
      exclude(group = "io.github.valtechmobility", module = "knotengruen-nodes-host-messages")   // likewise -extra-, -contrib-messages
  }
  ```
  On Android rely on R8 rather than excluding them (excluding would need `-dontwarn` rules for the catalog classes
  the unused default path refers to).
- Node module catalogs come from `NodeModule.messages` of the modules passed to `nodes(…)`; node types registered
  one by one with `nodeTypes(…)` bring no catalog (their texts are keys unless a custom `KnotengruenMessages` adds it).
- **Own catalogs** — implement `KnotengruenMessages` (`fun interface`, `catalogs(modules)`), e.g. another language:
  `Knotengruen(KnotengruenMessages { modules -> KnotengruenMessages.Default.catalogs(modules) + myCatalogs }) { … }`; a later
  catalog replaces one with the same namespace.

## 1b. Time (runtime clock, tests in virtual time)

Each runtime has one wall clock, Node-RED's `Date.now()`: `KnotengruenConfig.clock`, a `KnotengruenClock`
(`fun interface` with `nowMillis(): Long`, milliseconds since the epoch; default `KnotengruenClock.System`,
R-EMBED-19). The typed input `date`, inject crontab schedules, debug timestamps and status throttling,
`datetime_switch`, the `throttle` time mode, cookie expiry of http request and `LogEvent.timestamp` read it; nodes get
it as `red.clock`. It is our own type so that the API needs neither `kotlin.time.Clock` (Kotlin 2.1.20+) nor
`kotlinx.datetime.Clock` (deprecated since kotlinx-datetime 0.7). Timers (inject intervals, delay, trigger, timeouts)
are coroutine `delay`s on `KnotengruenConfig.dispatcher`.

Local time (inject crontabs, `datetime_switch`, `date` formats, `String(date)`) uses a `KnotengruenTimeZone`
(D61): the system zone by default, or one a host passes (`InjectNode.type(timeZone)`, `ExtraNodes(timeZone)`):
`KnotengruenTimeZone.of("Europe/Berlin")` (IANA ids, `UTC`, fixed offsets like `+01:00`; `IllegalArgumentException`
for unknown ids), `KnotengruenTimeZone.UTC`, `KnotengruenTimeZone.systemDefault()`. Its rules come from `java.time`
(Android/JVM) and from JS `Date`/`Intl` (Node.js); Knotengruen does not depend on kotlinx-datetime, so the host may use
any version of it.

A host's tests run flows in virtual time by giving the runtime a `StandardTestDispatcher` and a clock that follows the
same scheduler, so `advanceTimeBy` moves timers and wall time together. The test artifact
`io.github.valtechmobility:knotengruen-runtime-embed-testing` (jvm, android, js; add it as `testImplementation` /
`commonTest` dependency — it brings `kotlinx-coroutines-test` 1.7.3) has the pieces:

- `KnotengruenConfig.virtualTime(scheduler, startMillis)`: `dispatcher = StandardTestDispatcher(scheduler)` and
  `clock = scheduler.asKnotengruenClock(startMillis)` (`KnotengruenClock { startMillis + scheduler.currentTime }`);
- `TestNodes()`: the node type `test` for test flows — `send(id, msg)` sends from the test node `id` into its wires,
  `messages(id)` / `awaitMessages(id, count)` return what the test node `id` received, `clear()` forgets it; register
  one instance per runtime (`TestNodes(type = "…")` renames the type);
- `TestCoroutineScheduler.runAtCurrentTime { … }`: runs runtime calls (`setFlows`, `start`, `close`, …) to completion
  with only the tasks due now (`runCurrent()`), so virtual time does not move meanwhile; it fails with an
  `IllegalStateException` if the call waits for a later time or another thread (file storage I/O, network: await such
  calls directly).

```kotlin
@Test
fun `the night channel gets the evening messages`() = runTest {
    val testNodes = TestNodes()
    val knotengruen = Knotengruen {
        nodes(CommonNodes, testNodes, ExtraNodes(KnotengruenTimeZone.UTC))
        virtualTime(testScheduler, startMillis = 1_710_239_400_000) // 2024-03-12T10:30:00Z
    }
    try {
        knotengruen.setFlows(flows) // inject every hour -> datetime_switch -> test nodes "day" and "night"
        knotengruen.start()
        advanceTimeBy(3.hours)
        assertEquals(2, testNodes.messages("night").size) // the 12:30 and 13:30 messages
    } finally {
        knotengruen.close()
    }
}
```

**Pitfall — `runTest` drains its scheduler:** when the test body returns *or throws*, `runTest` runs every task left
on its scheduler until none is left. A runtime still running a repeating timer (an inject node with an interval, a
`delay` loop) never gets there: the test hangs (at 100 % CPU) instead of passing or failing. Close the runtime in the
test body, in a `finally` block as above. For the same reason `advanceUntilIdle()` never returns while such a flow
runs (use `advanceTimeBy`), and awaiting a call directly in the body lets `runTest` run the next timers (moving virtual
time) whenever the body waits — `runAtCurrentTime { }` keeps the time where it is.

`KnotengruenConfig.dispatcher` rejects dispatchers that never dispatch (`Dispatchers.Unconfined`,
`UnconfinedTestDispatcher`) with an `IllegalArgumentException`. (The acceptance scenario "A host test moves wall time
and timers together in virtual time" runs such a test; this repository's own node tests use the unpublished `testkit`
(`NodeTestHelper`, conformance runner). On Node.js the `createRuntime` option `clock: () => number` sets the clock,
R-NODEJS-19.)

## 2. Host channels

`nodes-host` adds the bridge nodes `host in` / `host out` (D17a). Register `HostNodes()` (one instance per runtime) and
use `knotengruen.host.channel(name)`:

```kotlin
knotengruen.host.channel("signals").send(KgObject().also { it["payload"] = KgNumber(speed) }) // -> `host in` nodes
knotengruen.host.channel("alerts").messages.collect { msg -> show(msg["payload"].toJsString()) } // <- `host out` nodes
```

`send` returns how many `host in` nodes received the message (0 if none runs); the object is handed over, don't
modify it afterwards. During a deploy, `start()` or `stop()`, `send` waits until it has finished and then reaches
the `host in` nodes running afterwards (don't call it from a node's `onClose`). Closing the runtime completes the
`messages` collectors and releases the `HostNodes` instance, which may then be registered with a new runtime;
registering two `HostNodes` instances with one runtime makes `knotengruen.host` fail. `messages` is hot: only messages arriving while it is collected; buffer size and overflow
policy come from `HostNodes(bufferCapacity, onBufferOverflow)`.

## 3. Custom node types and config nodes

A node type is a `NodeType(type, nodeSet, credentials, adminRoutes) { env -> MyNode(env) }` whose node extends
`KgNode` (D17b). Register it with `nodeTypes(...)`; a later registration with the same name replaces the earlier one.

```kotlin
class AssetServerNode(env: NodeEnv) : KgNode(env) {                 // config node: used without x/y/wires in flows
    val baseUrl = config.string("url") ?: ""
    val token = config.credentials["token"].toJsString()
    companion object {
        val type = NodeType("asset-server", "acme/assets", credentials = mapOf("token" to CredentialDef("password"))) {
            AssetServerNode(it)
        }
    }
}

class AssetNode(env: NodeEnv, private val cache: AssetCache) : KgNode(env) {
    private val server = config.string("server")?.let { red.getNode(it) as? AssetServerNode }
    override suspend fun onInput(msg: KgObject, send: Send, done: Done) {
        val s = server ?: return done("missing asset-server config")
        msg["payload"] = KgString(cache.path(s.baseUrl, msg["topic"].toJsString()))
        send(msg)
        done()
    }
    override suspend fun onClose(removed: Boolean) { /* release resources */ }
}
```

- Config nodes are nodes without `x`/`y` in the flow JSON (like Node-RED); they start before the nodes that reference
  them, so `red.getNode(id)` in a constructor finds them. Credentials declared in `NodeType.credentials` come from the
  node's `credentials` object in `setFlows` (or the `credentials` argument) and are available as `config.credentials`.
- Use `red.util.evaluateNodeProperty` for typed inputs, `context` for node/flow/global context, `status(...)`,
  `error(...)`/`done(err)` for catch-node routing, `nodeScope` for timers (cancelled after `onClose`).
- Without editor resources a host type shows as an unknown node in the editor (it still deploys and runs).

**Typed configuration**: `config.decode<T>()` decodes the node's configuration into a
kotlinx-serialization class (the host applies the `kotlinx-serialization` plugin; `core-model` brings
`kotlinx-serialization-json` as an API dependency), `config.decodeCredentials<T>()` its credentials — separately, as
in Node-RED, where a node gets `config` and `this.credentials` apart:

```kotlin
@Serializable data class AssetServerConfig(val name: String = "", val url: String, val retries: Int = 3)
@Serializable data class AssetServerCredentials(val token: String)

class AssetServerNode(env: NodeEnv) : KgNode(env) {
    private val settings = config.decode<AssetServerConfig>()             // id, type, z, x, y, wires … are ignored
    private val token = config.decodeCredentials<AssetServerCredentials>().token
}
```

- The default `Json` is `NodeConfig.defaultJson` (`ignoreUnknownKeys = true`, `isLenient = true`): editor fields the
  class does not declare are ignored, and unquoted numbers and booleans also decode into `String` properties. Numbers
  or booleans the editor stored as strings (`"5"`, `"true"`) decode into `Int`/`Double`/`Boolean` properties with any
  `Json`; an empty editor field (`""`) does not — declare such properties as `String` or nullable. Pass your own `Json` (`config.decode<T>(myJson)`) or a deserializer
  (`config.decode(MyConfig.serializer())`) for other rules.
- The configuration is converted like `JSON.stringify` first (undefined properties are left out, NaN/Infinity are
  `null`, integral numbers have no `.0`, so they decode into `Int`/`Long`).
- A mismatch throws `NodeConfigException` (an `IllegalArgumentException`) with `nodeId`, `nodeType` and a message
  that names the property (only names of the target class and list indices; map keys are data and not shown) but
  never a value, e.g. `Invalid configuration of node n1 (asset-server): missing 'url'`
  or `Invalid credentials of node n1 (asset-server): invalid value at $.token`. It has no cause, because
  kotlinx-serialization quotes the input in its messages and both credentials and `${ENV}`-substituted values may
  be secrets. Thrown from a constructor, it fails the node like any constructor exception (an ERROR log record, the
  node does not start).

## 4. Host-side DI without Koin

The library has no DI framework (D34). `Knotengruen` is a plain object and `NodeType` factories are lambdas, so the host's
own DI (Koin, Hilt, manual) creates the runtime and passes services into node constructors:
`NodeType("asset", "acme/assets") { env -> AssetNode(env, assetCache) }`. Example with the app's Koin: runtime-embed
README "Dependency injection". Do not keep runtime objects in globals — several runtimes may coexist (D36).

## 5. Inspecting flows before deploying (D35)

There is no `beforeDeploy` hook. The host inspects the flow JSON itself before `setFlows` (or before `start()` with
stored flows, via `FileFlowStorage.getFlows()`), e.g. to pre-download assets described by custom config nodes:

```kotlin
val flows = KgJson.parse(json) as KgArray
val servers = flows.items.filterIsInstance<KgObject>().filter { it["type"] == KgString("asset-server") }
servers.forEach { assetCache.prefetch(it["url"].toJsString()) }   // host code, may suspend / retry
knotengruen.setFlows(flows)                                           // deploy only when everything is in place
```

`knotengruen.nodeTypes` lists the registered types if you want to check for missing types up front.

To work with flows or messages as kotlinx-serialization JSON, convert with `KgValue.toJsonElement()` and
`JsonElement.toKgValue()` (`core-model`, next to `KgJson`). `toJsonElement()` maps like
`JSON.stringify`: undefined object properties are left out, `undefined` in arrays and NaN/±Infinity become `null`,
a `KgBuffer` becomes `{"type":"Buffer","data":[…]}`, a `KgDate` its ISO string, a `KgOpaque` (host objects such as
`req`/`res`) `{}`, and numbers carry `JSON.stringify`'s text (`5`, `1e+21`); a top-level `undefined` gives `JsonNull`.
`toKgValue()` is `JSON.parse` (= `KgJson.fromJsonElement`): a serialised buffer stays an object. JSON values round-trip
unchanged; the special values above do not, exactly as with `JSON.parse(JSON.stringify(v))`.

## 6. Advanced API and runtime internals (D37)

`Knotengruen` and `Knotengruen.advanced` (`red`, `storage`, `runtime`, `withRuntime { }`, `setFlowsAllowingMissingTypes`) are
the supported embedding surface. Inside `withRuntime { }` the stable `KnotengruenRuntime` members are `settings`, `red`,
`started`, `flows`, `missingTypes`, `getNode(id)` and `eachNode { }`. Everything else on `KnotengruenRuntime` (its
constructor, `setFlows`/`start`/`stop`/`startFlows`/`close`/`clearContext`, `credentials`, `contextProvider`, `comms`,
`events`, `log`, `registry`, `linkTargets`, `typedInput`, `evaluator`, `translator`, `observer`, `envOf`) is still public
but marked `@InternalKnotengruenApi`: using it is a compile error unless you opt in with
`@OptIn(InternalKnotengruenApi::class)`. These members can change without notice and bypass what `Knotengruen` maintains
(lifecycle state, flow storage, saved credentials). `admin-embed` and the `testkit` opt in. Custom context stores
(`ContextStoreFactory` in `contextStorage`, `ContextStore`) stay public without opt-in.
