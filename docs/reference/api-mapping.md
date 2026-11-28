# Node-RED® 5.0.8 API to Knotengruen API

For users and hosts moving from Node-RED® (or from a hand-written port of its runtime) to Knotengruen: every public
API item of Node-RED 5.0.8 with its Knotengruen counterpart, or the statement that there is none. Behaviour
differences are in [compatibility.md](compatibility.md); this page is the lookup table. Embedding guide:
[embedding.md](../user/embedding.md); features: [features.md](features.md).

**Status** (per item):
**same** = same name and behaviour (possibly Kotlin types instead of JS values) ·
**renamed** = same behaviour under another name or in another place ·
**differs** = a counterpart exists, but its shape or behaviour is different (see the note) ·
**missing** = no counterpart; the note says what to do instead.

**Layers.** *Kotlin* = the library API: `runtime-embed` (`Knotengruen { }`), the node authoring API in `core-model`
(`KgNode`, `Red`, `KgUtil`) and `admin-embed`/`admin-api` for the editor. *Node.js* = the facade packages
`knotengruen-runtime` (`createRuntime`) (`createRuntime`); custom node types are
Kotlin-only. "—" = no counterpart in that layer; "— (parked)" = the Node.js admin (`startAdmin`, CLI `knotengruen`) is
not part of the repository for now.

The tables are checked against the reference sources by `ApiMappingTest` (module `conformance-tests`): it lists the
items from the Node-RED 5.0.8 packages (`tools/reference`) and fails when a row is missing or stale
([section 8](#8-keeping-this-page-current)).

## 1. From a hand-written port: where things went

| In your port | In Knotengruen |
|---|---|
| create the runtime from settings | `Knotengruen { nodes(…); userDir = …; setting("name", value) }` (Node.js: `createRuntime(options)`) |
| load flows from your backend | `setFlows(json, credentials)`; unknown node types are rejected (`MissingTypesException`, D21) |
| start, stop, shut down | `start()` / `stop()` / `close()`; `stopFlows()` / `startFlows()` for "Stop flows" |
| feed messages in, take messages out | `host in` / `host out` nodes and `knotengruen.host.channel(name)` ([embedding.md §2](../user/embedding.md#2-host-channels)) |
| watch node status, debug output, logs, errors | `statuses`, `debugMessages`, `logs(level)`, `uncaughtErrors`, `events` (Flows); `logger(level) { }` in the builder |
| write a custom node | subclass `KgNode`, register with `NodeType(…)` ([embedding.md §3](../user/embedding.md#3-custom-node-types-and-config-nodes)) |
| keep context across restarts | `contextStorage` with `localfilesystem` (`context.flush()` for an immediate write) |
| pass credentials | `setFlows(flows, credentials)`; a node reads `config.credentials` |
| read a node's configuration as a typed object | `config.decode<MyConfig>()` / `config.decodeCredentials<MyCredentials>()` with kotlinx-serialization ([embedding.md §3](../user/embedding.md#3-custom-node-types-and-config-nodes)) |
| convert values to and from kotlinx-serialization JSON | `KgValue.toJsonElement()`, `JsonElement.toKgValue()` (mapped like `JSON.stringify` / `JSON.parse`) |
| change the wall clock or run in virtual time | `KnotengruenConfig.clock` and `dispatcher` ([embedding.md §1b](../user/embedding.md#1b-time-runtime-clock-tests-in-virtual-time)) |
| show the editor | `admin-embed` (`KnotengruenAdmin`, jvm and Android); development use only |

## 2. Embedding and runtime API

### 2.1 The `RED` object of an embedding application (`require("node-red")`)

<!-- api-area: red-embedding -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.init` | `Knotengruen { … }` (`KnotengruenConfig`) | `createRuntime(options)` | differs | settings become builder properties / `setting(name, value)` / options; no HTTP server argument, function-valued settings are ignored ([COMPAT Node.js](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red)) |
| `RED.start` | `Knotengruen.start()` | `runtime.start()` | differs | loads the stored flows; with unknown node types it throws `MissingTypesException` but remembers the start, the next successful deploy runs the flows ([COMPAT Embedding](compatibility.md#embedding-api-not-part-of-node-red)); the editor server is separate (`KnotengruenAdmin.start`) |
| `RED.stop` | `Knotengruen.stop()` (`close()` ends the runtime for good) | `runtime.stop()`, `close()` | same | like Node-RED, `stop()` stops the flows and closes the context stores (`localfilesystem` writes its cache; `start()` opens them again, a configured `memory` store then starts empty); `stopFlows()` keeps them open; `close()` also cancels all timers |
| `RED.log` | `KnotengruenConfig.logger(level) { }`, `Knotengruen.logs(level)` | `runtime.on("log", …)` | differs | see [log](#43-redlog) |
| `RED.util` | `KgUtil`, `MessageProperty`, `Red.util` | — | differs | see [util](#42-redutil) |
| `RED.nodes` | `Knotengruen.nodeTypes`, `nodeModules` | `runtime.nodeTypes` | differs | registry internals are not public; see [node API](#41-the-red-object-of-a-node-module) |
| `RED.events` | `Knotengruen.events` (`Flow<RuntimeEvent>`) for hosts; `Red.events` for nodes | `runtime.on("runtime", …)` | differs | see [events](#44-redevents) |
| `RED.hooks` | — | — | missing | [COMPAT §2](compatibility.md#2-unsupported-features) (hooks API); see [hooks](#45-redhooks) |
| `RED.settings` | `KnotengruenConfig.settings`, `setting(name, value)` | `createRuntime(options)` | differs | read-only after creation; see [settings](#46-redsettings) |
| `RED.version` | — | — | missing | the editor learns `5.0.8` from `GET /settings` (`AdminConfig.version`) |
| `RED.httpAdmin` | `KnotengruenAdmin` (own Ktor server) or `adminModule` in the host's Ktor application | — (parked) | differs | no Express app to mount routes on; nodes add routes with `NodeType.adminRoutes` |
| `RED.httpNode` | — | — | missing | no http in/response nodes (D49) |
| `RED.server` | — | — | missing | the runtime has no HTTP server; the editor server is `KnotengruenAdmin` |
| `RED.runtime` | `Knotengruen`, `Knotengruen.advanced` | the runtime object | differs | see [2.2](#22-redruntime-the-runtime-api) |
| `RED.auth` | — | — | missing | no authentication; bind the editor to a trusted interface ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `RED.diagnostics` | — | — | missing | `GET /diagnostics` answers `404` |

### 2.2 `RED.runtime`: the runtime API

<!-- api-area: runtime-api -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.runtime.init` | `Knotengruen { … }` | `createRuntime(options)` | differs | no `httpServer` / `adminApi` arguments |
| `RED.runtime.start` | `Knotengruen.start()` | `start()` | differs | see `RED.start` (missing types) |
| `RED.runtime.stop` | `Knotengruen.stop()`, `close()` | `stop()`, `close()` | same | stops the flows and closes the context stores, see `RED.stop` |
| `RED.runtime.comms` | — | — | missing | the `/comms` WebSocket is served by the admin modules only |
| `RED.runtime.flows` | `getFlows`, `setFlows`, `reload`, `stopFlows`, `startFlows` on `Knotengruen` | same names, Promises | differs | members below |
| `RED.runtime.library` | — | — | missing | members below |
| `RED.runtime.nodes` | `Knotengruen.nodeTypes` | `nodeTypes` | differs | members below |
| `RED.runtime.settings` | `KnotengruenConfig`; `AdminSettingsStore` for editor user settings | options | differs | members below |
| `RED.runtime.projects` | — | — | missing | projects feature is off ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `RED.runtime.context` | `Knotengruen.clearContext()`; node `context`; `AdminRuntime.getContext` for the editor | — | differs | members below |
| `RED.runtime.plugins` | — | — | missing | no runtime or editor plugins ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `RED.runtime.isStarted` | `Knotengruen.state` (`StateFlow`, `State.STARTED`) | `runtime.state` (`"started"`) | renamed | |
| `RED.runtime.version` | — | — | missing | see `RED.version` |
| `RED.runtime.diagnostics` | — | — | missing | |
| `RED.runtime.storage` | `FlowStorage`, `KnotengruenConfig.storage`, `FileFlowStorage` | `fileStorage: true` | differs | see [storage](#51-storage-plugin-api) |
| `RED.runtime.events` | `Knotengruen.events` | `on("runtime", …)` | differs | `FlowsStarted`, `FlowsStopped`, `Deployed(revision)`, `MissingTypes(types)` instead of `runtime-event` objects |
| `RED.runtime.hooks` | — | — | missing | |
| `RED.runtime.util` | `KgUtil`, `MessageProperty`, `Red.util` | — | differs | see [util](#42-redutil) |
| `RED.runtime.httpNode` | — | — | missing | |
| `RED.runtime.httpAdmin` | `KnotengruenAdmin` | — (parked) | differs | |
| `RED.runtime.server` | — | — | missing | |
| `RED.runtime._` | `Knotengruen.advanced` (`withRuntime { }`, `red`, `storage`) | — | differs | only a small stable subset; the rest of `KnotengruenRuntime` is `@InternalKnotengruenApi` ([embedding.md §6](../user/embedding.md#6-advanced-api-and-runtime-internals-d37)) |

Members of the runtime API objects (what the Admin API calls internally; the HTTP routes are in [section 6](#6-admin-http-api)):

<!-- api-area: runtime-sub-apis -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.runtime.flows.getFlows` | `Knotengruen.getFlows()` → `DeployedFlows(flows, revision)` | `getFlows()` → `{flows, rev}` | same | credentials are not part of the result |
| `RED.runtime.flows.setFlows` | `setFlows(flows, credentials, type: DeployType)` | `setFlows(flows, credentials?, type?)` | differs | positional arguments, returns the revision; flows with unknown node types are rejected (D21, [COMPAT Embedding](compatibility.md#embedding-api-not-part-of-node-red)) |
| `RED.runtime.flows.addFlow`, `RED.runtime.flows.getFlow`, `RED.runtime.flows.updateFlow`, `RED.runtime.flows.deleteFlow` | — | — | missing | one flow at a time only over HTTP (`/flow`); in code: `getFlows()`, edit the array, `setFlows(…, DeployType.FLOWS)` |
| `RED.runtime.flows.getNodeCredentials` | — | — | missing | credentials are write-only through the API; the editor gets masked values from `GET /credentials/:type/:id` |
| `RED.runtime.flows.getState` | `Knotengruen.flowState` (`StateFlow<FlowState>`) | `flowState` (`"start"` / `"stop"`) | renamed | [COMPAT Embedding](compatibility.md#embedding-api-not-part-of-node-red) (flow run state) |
| `RED.runtime.flows.setState` | `stopFlows()`, `startFlows()` | `stopFlows()`, `startFlows()` | renamed | persisted through `FlowStorage`; the editor needs `runtimeState.enabled` |
| `RED.runtime.nodes.getNodeInfo`, `RED.runtime.nodes.getNodeConfig`, `RED.runtime.nodes.getNodeConfigs`, `RED.runtime.nodes.getModuleInfo`, `RED.runtime.nodes.getModuleCatalogs`, `RED.runtime.nodes.getModuleCatalog`, `RED.runtime.nodes.getIconList`, `RED.runtime.nodes.getIcon`, `RED.runtime.nodes.getModuleResource` | — | — | missing | editor-facing node information exists only as HTTP routes of the admin modules (`/nodes…`, `/icons…`, `/resources…`) |
| `RED.runtime.nodes.getNodeList` | `Knotengruen.nodeTypes` | `nodeTypes` (names) | differs | registered node types, no editor metadata |
| `RED.runtime.nodes.addModule`, `RED.runtime.nodes.removeModule`, `RED.runtime.nodes.setModuleState`, `RED.runtime.nodes.setNodeSetState` | — | — | missing | palette manager is off; node sets are chosen with `nodes(…)` / `nodeTypes(…)` ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `RED.runtime.settings.getRuntimeSettings` | — | — | missing | `GET /settings` is built by `admin-api` |
| `RED.runtime.settings.getUserSettings`, `RED.runtime.settings.updateUserSettings` | `AdminSettingsStore.getUserSettings`, `saveUserSettings` (`FileAdminSettingsStore`, `InMemoryAdminSettingsStore`) | — (parked) | renamed | editor user settings only |
| `RED.runtime.settings.getUserKeys`, `RED.runtime.settings.getUserKey`, `RED.runtime.settings.generateUserKey`, `RED.runtime.settings.removeUserKey` | — | — | missing | SSH keys belong to projects |
| `RED.runtime.library.getEntry`, `RED.runtime.library.saveEntry` | — | — | missing | listings are empty, saving answers `unsupported` ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `RED.runtime.context.getValue`, `RED.runtime.context.delete` | `AdminRuntime.getContext`, `deleteContext` (`admin-api`) | — | differs | the editor's Context Data sidebar only; hosts use `clearContext()` or a custom `ContextStore` |
| `RED.runtime.plugins.getPlugin`, `RED.runtime.plugins.getPluginInfo`, `RED.runtime.plugins.getPluginsByType`, `RED.runtime.plugins.getPluginList`, `RED.runtime.plugins.getPluginConfigs`, `RED.runtime.plugins.getPluginConfig`, `RED.runtime.plugins.getPluginCatalogs` | — | — | missing | |
| `RED.runtime.comms.addConnection`, `RED.runtime.comms.removeConnection`, `RED.runtime.comms.subscribe`, `RED.runtime.comms.unsubscribe`, `RED.runtime.comms.receive` | — | — | missing | the admin modules implement the `/comms` WebSocket themselves (`CommsHub`) |
| `RED.runtime.diagnostics.get` | — | — | missing | |
| `RED.runtime.projects.available`, `RED.runtime.projects.listProjects`, `RED.runtime.projects.createProject`, `RED.runtime.projects.initialiseProject`, `RED.runtime.projects.getActiveProject`, `RED.runtime.projects.setActiveProject`, `RED.runtime.projects.getProject`, `RED.runtime.projects.updateProject`, `RED.runtime.projects.deleteProject`, `RED.runtime.projects.getStatus`, `RED.runtime.projects.getBranches`, `RED.runtime.projects.getBranchStatus`, `RED.runtime.projects.setBranch`, `RED.runtime.projects.deleteBranch`, `RED.runtime.projects.commit`, `RED.runtime.projects.getCommit`, `RED.runtime.projects.getCommits`, `RED.runtime.projects.abortMerge`, `RED.runtime.projects.resolveMerge`, `RED.runtime.projects.getFiles`, `RED.runtime.projects.getFile`, `RED.runtime.projects.stageFile`, `RED.runtime.projects.unstageFile`, `RED.runtime.projects.revertFile`, `RED.runtime.projects.getFileDiff`, `RED.runtime.projects.getRemotes`, `RED.runtime.projects.addRemote`, `RED.runtime.projects.removeRemote`, `RED.runtime.projects.updateRemote`, `RED.runtime.projects.pull`, `RED.runtime.projects.push` | — | — | missing | projects (git integration) are off |

## 3. Settings (`settings.js`)

Node-RED reads a settings file; Knotengruen takes the same keys as builder settings (`setting(name, value)` or a typed
property of `KnotengruenConfig`) or, on Node.js, as `createRuntime` options. A key without a counterpart is ignored:
the feature behind it does not exist.

<!-- api-area: settings-keys -->
| Node-RED setting | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `flowFile` | `FileFlowStorage(directory, flowFile = "flows.json")` | option `flowFile` | renamed | needs `fileStorage: true` on Node.js; no default `<hostname>` file name |
| `credentialSecret` | — | — | missing | credentials are stored unencrypted, encrypted files are rejected (D19) |
| `flowFilePretty` | `setting("flowFilePretty", true)` or `FileFlowStorage(pretty = …)` | option | same | default `false` like the runtime |
| `userDir` | `KnotengruenConfig.userDir` | option `userDir` | same | no default `~/.node-red`; relative paths resolve against the working directory (use absolute paths on Android) |
| `nodesDir` | — | — | missing | no JS nodes ([COMPAT §2](compatibility.md#2-unsupported-features)); Kotlin nodes via `nodeTypes(…)` |
| `adminAuth` | — | — | missing | no authentication |
| `https`, `httpsRefreshInterval`, `requireHttps` | — | — | missing | the editor server speaks plain HTTP, loopback by default |
| `httpNodeAuth`, `httpStaticAuth`, `httpNodeRoot`, `httpNodeCors`, `httpNodeMiddleware`, `httpStatic`, `httpStaticRoot`, `httpStaticCors` | — | — | missing | no http in/response nodes (D49), no static file server |
| `uiPort`, `uiHost` | `KnotengruenAdmin.start(port, host)` | — (parked) | renamed | default bind is `127.0.0.1` ([COMPAT Admin](compatibility.md#admin-api--editor)) |
| `apiMaxLength` | `KnotengruenAdminConfig.apiMaxLength` | — (parked) | same | default 5 MB, also limits WebSocket frames |
| `httpServerOptions`, `httpAdminMiddleware`, `httpAdminCookieOptions`, `httpAdminCors` | — | — | missing | no Express; cross-origin editors are rejected by the `Origin` check (D41) |
| `httpAdminRoot` | `KnotengruenAdminConfig.adminRoot` | — (parked) | renamed | |
| `proxyOptions` | — | — | missing | no proxy support in http request (D12) |
| `lang` | — | — | missing | runtime texts are always en-US ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `diagnostics` | — | — | missing | reported disabled |
| `runtimeState` | `setting("runtimeState", mapOf("enabled" to true, "ui" to true))`, `KnotengruenAdminConfig.runtimeState` | option `runtimeState` (`createRuntime`) | same | |
| `telemetry` | — | — | missing | no update check runs |
| `logging` | `KnotengruenConfig.logger(level) { }`, `Knotengruen.logs()` | option `logLevel`, event `log` | differs | handler objects and audit/metric handlers are not supported ([COMPAT Node.js](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red)) |
| `contextStorage` | `KnotengruenConfig.contextStorage` (`memory`, `localfilesystem`, or a `ContextStoreFactory` in a `KgOpaque`) | option `contextStorage` (built-in stores only) | same | [COMPAT Context](compatibility.md#context) |
| `exportGlobalContextKeys` | `setting("exportGlobalContextKeys", false)` | option | same | default `true` like the runtime (Node-RED's `settings.js` template sets `false`): `functionGlobalContext` keys are then listed by `keys()` and the admin context listing of every store |
| `externalModules` | — | — | missing | palette manager is off |
| `disableEditor` | do not start `KnotengruenAdmin` | — (parked) | renamed | |
| `editorTheme`, `paletteCategories`, `nodeDefaults` | — | — | missing | `/settings` reports fixed defaults ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `fileWorkingDirectory`, `functionExternalModules`, `globalFunctionTimeout`, `functionTimeout`, `execMaxBufferSize` | — | — | missing | function and exec nodes are not planned (D49) |
| `functionGlobalContext` | `KnotengruenConfig.functionGlobalContext` | option (JSON-like values) | same | no JS functions or modules as values |
| `nodeMessageBufferMaxLength` | `KnotengruenConfig.nodeMessageBufferMaxLength` | option | same | read per node, not per process ([COMPAT Runtime](compatibility.md#runtime)) |
| `debugUseColors` | — | — | missing | console output is never coloured ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `debugMaxLength` | `KnotengruenConfig.debugMaxLength` | option | same | |
| `debugStatusLength` | `setting("debugStatusLength", 32)` | option | same | |
| `httpRequestTimeout` | `setting("httpRequestTimeout", millis)` | option | same | |
| `mqttReconnectTime`, `serialReconnectTime`, `socketReconnectTime`, `socketTimeout`, `tcpMsgQueueSize`, `inboundWebSocketTimeout`, `webSocketNodeVerifyClient` | — | — | missing | the nodes using them are not planned (D49) |
| `tlsConfigDisableLocalFiles` | — | — | missing | `tls-config` is inert ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `nodeCloseTimeout` | `KnotengruenConfig.nodeCloseTimeout` | option | differs | a close that exceeds it is cancelled, not left running ([COMPAT Runtime](compatibility.md#runtime)) |
| `envVarExcludes` | `setting("envVarExcludes", listOf("SECRET"))` | option | same | |
| `runtimeSyncDelivery` | `setting("runtimeSyncDelivery", true)` | option | same | |
| `runtimeMetricInterval`, `httpRequestTimingLog` | — | — | missing | no metrics ([COMPAT §2](compatibility.md#2-unsupported-features), hooks and metrics) |
| `storageModule` | `KnotengruenConfig.storage = FlowStorage` | — | renamed | custom storage is Kotlin-only; `FileFlowStorage` is the file-compatible implementation |
| `nodesExcludes`, `nodesIncludes` | `nodes(CommonNodes, …)`, `nodeTypes(…)` | — | differs | node sets are chosen by registering modules, not by file filters |
| `webSocketKeepAliveTime` | — | — | missing | `AdminConfig.webSocketKeepAlive` (15 s) exists in `admin-api`, `KnotengruenAdminConfig` does not expose it |
| `autoInstallModulesRetry` | — | — | missing | no module installation |

## 4. Node authoring API

Custom nodes are Kotlin classes (D17b); JS node modules and `RED.nodes.registerType` do not exist ([COMPAT §2](compatibility.md#2-unsupported-features), Node.js package). Recipe: [embedding.md §3](../user/embedding.md#3-custom-node-types-and-config-nodes).

### 4.1 The `RED` object of a node module

Kotlin: the `Red` interface (`KgNode.red`); a `NodeType` replaces the module function.

<!-- api-area: red-node-api -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.nodes` | `Red.getNode`, `NodeType`, `Red.linkTargets` | — | differs | members below |
| `RED.log` | `KgNode.log`, `warn`, `error`, `debug`, `trace` | — | differs | node-scoped only, see [log](#43-redlog) |
| `RED.settings` | `Red.settings` (`Settings.get`, `has`) | — | differs | read-only, see [settings](#46-redsettings) |
| `RED.events` | `Red.events` (`Events.on`, `emit`) | — | differs | see [events](#44-redevents) |
| `RED.hooks` | — | — | missing | |
| `RED.util` | `Red.util` (`RedUtil`), `KgUtil`, `MessageProperty` | — | differs | see [util](#42-redutil) |
| `RED.version` | — | — | missing | |
| `RED.require`, `RED.import` | — | — | missing | no Node.js module loading; a Kotlin node uses its own dependencies |
| `RED.comms` | `Red.comms` | — | same | `publish(topic, data, retain)` |
| `RED.plugins` | — | — | missing | no plugin system |
| `RED.library` | — | — | missing | no library registry |
| `RED.httpNode` | — | — | missing | no http in/response nodes (D49) |
| `RED.httpAdmin` | `NodeType.adminRoutes` (`AdminRoute(method, path, permission, handler)`) | — | differs | routes for the editor (inject button, debug toggle); served by the admin modules only, no Express |
| `RED.server` | — | — | missing | |
| `RED._` | `Red.t(key, params)` | — | renamed | keys `namespace:key` from the message catalogs ([embedding.md §1a](../user/embedding.md#1a-message-catalogs)); params replace `__name__` |
| `RED.nodes.createNode` | subclass `KgNode(env)`; the runtime creates the instance | — | differs | no `RED.nodes.createNode(this, config)` call; `config` is `KgNode.config` (`NodeConfig`) |
| `RED.nodes.getNode` | `Red.getNode(id)` → `KgNode?` | — | same | |
| `RED.nodes.eachNode` | `Knotengruen.advanced.withRuntime { eachNode { } }` | — | differs | receives the node configuration objects of the deployed flows |
| `RED.nodes.addCredentials`, `RED.nodes.getCredentials`, `RED.nodes.deleteCredentials` | — | — | missing | a node reads its own `config.credentials`; the credential store is internal |
| `RED.nodes.registerType` | `NodeType(type, nodeSet, credentials, adminRoutes) { env -> … }`, `Knotengruen { nodeTypes(…) }` | — | differs | `opts.credentials` = `credentials = mapOf("name" to CredentialDef("password"))`; `opts.settings` has no counterpart; a later registration of a type replaces the earlier one |
| `RED.nodes.registerSubflow` | — | — | missing | subflows come from the flow JSON; published subflow modules are unsupported |
| `RED.nodes.linkcallTargets` | `Red.linkTargets` (`LinkTargets.register`, `remove`, `getTargetNode`) | — | renamed | |
| `RED.comms.publish` | `Red.comms.publish(topic, data, retain)` | — | same | |
| `RED.plugins.registerPlugin`, `RED.plugins.get`, `RED.plugins.getByType` | — | — | missing | |
| `RED.library.register` | — | — | missing | |

Not generated (hand-maintained, same status words): node-side events, credentials, config nodes and timers.

| Node-RED | Knotengruen (Kotlin) | Status | Notes |
|---|---|---|---|
| `node.on("input", (msg, send, done) => …)` | `override suspend fun onInput(msg: KgObject, send: Send, done: Done)` | renamed | call `done()` once (`done(err)` routes to catch nodes); a thrown exception counts as `node.error(err, msg)`; each message runs in its own coroutine |
| `node.on("close", (removed, done) => …)` | `override suspend fun onClose(removed: Boolean)` | renamed | `suspend` instead of a `done` callback; `nodeScope` coroutines are cancelled after it |
| `node.credentials.x` | `config.credentials["x"]` (declare in `NodeType.credentials`) or `config.decodeCredentials<T>()` | renamed | |
| `config.x` in the node constructor `function MyNode(config)` | `config["x"]`, `config.string("x")`, or typed: `config.decode<T>()` (kotlinx-serialization, editor fields ignored) | renamed | decode failures throw `NodeConfigException` (node id/type and property, no values) |
| config node | a `NodeType` whose flow object has no `x`/`y`; users call `red.getNode(id)` | same | config nodes start first |
| `setTimeout` / `setInterval` in a node | `nodeScope.launch { delay(…) }` | renamed | never `GlobalScope`; cancelled on close |

### 4.2 `RED.util`

<!-- api-area: util -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.util.encodeObject` | `EncodeObject.encode(msg, maxLength)` (`nodes-common`) | — | renamed | the debug sidebar encoding |
| `RED.util.ensureString` | `KgUtil.ensureString` | — | same | |
| `RED.util.ensureBuffer` | `KgUtil.ensureBuffer` | — | same | |
| `RED.util.cloneMessage` | `KgUtil.cloneMessage` | — | same | keeps `req` / `res` by reference like Node-RED |
| `RED.util.compareObjects` | `KgUtil.compareObjects` | — | same | |
| `RED.util.generateId` | `Red.util.generateId()`, `KgUtil.generateId()` | — | same | |
| `RED.util.getMessageProperty` | `MessageProperty.get`, `KgUtil.getMessageProperty` | — | same | a missing parent throws like a JS `TypeError` |
| `RED.util.setMessageProperty` | `MessageProperty.set`, `KgUtil.setMessageProperty` | — | same | |
| `RED.util.getObjectProperty` | `KgUtil.getObjectProperty` | — | same | |
| `RED.util.setObjectProperty` | `KgUtil.setObjectProperty` | — | same | |
| `RED.util.evaluateNodeProperty` | `Red.util.evaluateNodeProperty(value, type, node, msg)` | — | differs | `suspend`, returns the value instead of taking a callback; `jsonata` throws `UnsupportedFeatureException` ([COMPAT §2](compatibility.md#2-unsupported-features), Expressions) |
| `RED.util.normalisePropertyExpression` | `KgUtil.normalisePropertyExpression`, `MessageProperty.normalise` | — | differs | `MessageProperty.normalise` returns typed `PathPart`s and cannot hold a nested `[msg.x]` part without a message ([COMPAT Embedding](compatibility.md#embedding-api-not-part-of-node-red)) |
| `RED.util.normaliseNodeTypeName` | `KgUtil.normaliseNodeTypeName` | — | same | |
| `RED.util.prepareJSONataExpression`, `RED.util.evaluateJSONataExpression` | — | — | missing | JSONata is not supported ([COMPAT §2](compatibility.md#2-unsupported-features)) |
| `RED.util.parseContextStore` | `KgUtil.parseContextStore` | — | same | returns a `ContextStoreKey` |
| `RED.util.getSetting` | `NodeEnv.getSetting(name)` (`env` of `KgNode`) | — | differs | the group, flow, subflow, global env chain of the node; no `(node, name, flow)` arguments |

### 4.3 `RED.log`

<!-- api-area: log -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.log.FATAL`, `RED.log.ERROR`, `RED.log.WARN`, `RED.log.INFO`, `RED.log.DEBUG`, `RED.log.TRACE`, `RED.log.AUDIT`, `RED.log.METRIC` | `LogLevel.FATAL` … `LogLevel.METRIC` (`LogLevel.level` = 10 … 99) | levels as strings (`"fatal"` … `"metric"`) | same | same numbers |
| `RED.log.init` | — | — | missing | handlers are set in the builder |
| `RED.log.addHandler` | `KnotengruenConfig.logger(level) { event -> }`, `Knotengruen.logs(level)` | `on("log", listener)` | renamed | gets a `LogEvent` (level, message, node id/type/name, flow id, cause, timestamp), not Node-RED's message object |
| `RED.log.removeHandler` | cancel the collector of `logs()` | the remover returned by `on` | renamed | builder loggers live as long as the runtime |
| `RED.log.log`, `RED.log.info`, `RED.log.warn`, `RED.log.error`, `RED.log.trace`, `RED.log.debug` | `KgNode.log`, `warn`, `error`, `debug`, `trace` | — | differs | only inside a node (the record carries the node); no free-standing logger |
| `RED.log.metric`, `RED.log.audit` | — | — | missing | no metric or audit records ([COMPAT §2](compatibility.md#2-unsupported-features), [COMPAT Admin](compatibility.md#admin-api--editor)) |

### 4.4 `RED.events`

Events the runtime emits on `Red.events`: `runtime-event`, `flows:starting`, `flows:started`, `flows:stopping`, `flows:stopped`, `nodes-started`, `nodes-stopped`, `node-status`; the link nodes use `node:<id>`. (`comms` and `event-log` exist only on the admin modules' internal relay bus, not on `Red.events`.)

<!-- api-area: events -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.events.on`, `RED.events.addListener` | `Red.events.on(event, listener)` → `Subscription` | — | differs | the payload is a `KgValue`; synchronous; `Subscription.cancel()` replaces `removeListener` |
| `RED.events.once` | — | — | missing | cancel the `Subscription` in the listener |
| `RED.events.emit` | `Red.events.emit(event, value)` | — | differs | exactly one `KgValue` payload, returns nothing |
| `RED.events.removeListener`, `RED.events.off` | `Subscription.cancel()` | — | renamed | |

### 4.5 `RED.hooks`

<!-- api-area: hooks -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.hooks.has`, `RED.hooks.clear`, `RED.hooks.add`, `RED.hooks.remove`, `RED.hooks.trigger` | — | — | missing | [COMPAT §2](compatibility.md#2-unsupported-features) (hooks API). Observe a runtime with `statuses`, `debugMessages`, `logs()`, `uncaughtErrors`, `events`; per-message tracing has no counterpart |
| `onSend`, `onReceive`, `postReceive`, `onComplete` | — | — | missing | message routing hooks |
| `preRoute`, `preDeliver`, `postDeliver` | — | — | missing | message routing hooks |
| `preInstall`, `postInstall`, `preUninstall`, `postUninstall` | — | — | missing | module installation does not exist |

### 4.6 `RED.settings`

<!-- api-area: settings-api -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `RED.settings.get` | `Red.settings[name]` (`Settings.get`, `has`) | — | same | returns a `KgValue` (`KgUndefined` when unset) |
| `RED.settings.set`, `RED.settings.delete` | — | — | missing | settings are fixed when the runtime is created (`KnotengruenConfig.setting`); persisted runtime settings are only the flow state and the editor user settings |
| `RED.settings.available` | — | — | missing | |
| `RED.settings.registerNodeSettings`, `RED.settings.exportNodeSettings`, `RED.settings.enableNodeSettings`, `RED.settings.disableNodeSettings` | — | — | missing | no node-defined settings (`opts.settings` of `registerType`) |
| `RED.settings.getUserSettings`, `RED.settings.setUserSettings` | `AdminSettingsStore` (editor only) | — (parked) | differs | not reachable from a node |

### 4.7 Node instance (`this` in a node, `node` in a handler)

<!-- api-area: node-instance -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `node.id`, `node.type`, `node.z`, `node.g`, `node.name` | `KgNode.id`, `type`, `z`, `g`, `name` | — | same | `name` is `null` for an empty name; what `msg.status`/`msg.error`/`msg.complete` `source.name` and `NR_NODE_NAME` report is `KgNode.nodeName` (`KgValue`; default: the configured name if truthy, as Node-RED's base `Node`; debug, delay, template and http proxy override it with `config["name"]` like their `this.name = n.name`) |
| `node.wires` | `config.wires` | — | renamed | `List<List<String>>` of target ids |
| `node.credentials` | `config.credentials` | — | renamed | |
| `node.updateWires` | — | — | missing | runtime-internal |
| `node.context` | `KgNode.context` (`NodeContext`: `get`, `set`, `keys`, `flow`, `global`, `flush`) | — | differs | a property, `suspend` instead of callbacks; `flush` is a Knotengruen-only member ([COMPAT Context](compatibility.md#context)); multi-key `get`/`set` as in Node-RED |
| `node.on`, `node.emit`, `node.removeListener`, `node.removeAllListeners` | override `onInput` / `onClose` | — | differs | a node is not an event emitter; see the table above |
| `node.on("input")`, `node.on("close")` | `onInput`, `onClose` | — | renamed | see the table above |
| `node.close` | runtime-internal; the runtime calls `onClose(removed)` | — | missing | nodes cannot be closed from outside |
| `node.send` | `KgNode.send(output: KgValue)`, the `send` of `onInput` | — | same | message, array of messages per output, nested arrays, `null` entries as in Node-RED |
| `node.receive` | `KgNode.receive(msg)` | — | same | |
| `node.log`, `node.warn`, `node.debug`, `node.trace` | `KgNode.log`, `warn`, `debug`, `trace` | — | same | the message is `Any` |
| `node.error` | `KgNode.error(error, msg)` | — | same | with `msg` it goes to catch nodes |
| `node.metric` | — | — | missing | no metrics |
| `node.status` | `KgNode.status(NodeStatus(fill, shape, text))`, `NodeStatus.Clear` | — | differs | takes a `NodeStatus`, not a string or object; hosts observe it with `Knotengruen.statuses` |

## 5. Storage and context

### 5.1 Storage plugin API

The flow storage of Node-RED is a module with `getFlows`, `saveFlows`, credentials, settings, sessions and library functions. Knotengruen has `FlowStorage` for flows, credentials and the flow run state only ([embedding.md §1](../user/embedding.md#1-flow-storage-context-and-lifecycle)).

<!-- api-area: storage-plugin -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `storage.init` | `FlowStorage.init(settings, log)` | — | differs | gets `Settings` and a log function, no runtime object |
| `storage.getFlows` | `FlowStorage.getFlows(): KgArray` | `fileStorage: true` | same | empty array when nothing is stored |
| `storage.saveFlows` | `FlowStorage.saveFlows(flows)` | `fileStorage: true` | same | `FileFlowStorage` writes Node-RED's file format ([COMPAT Embedding](compatibility.md#embedding-api-not-part-of-node-red): no `fsync`) |
| `storage.getCredentials`, `storage.saveCredentials` | `FlowStorage.getCredentials`, `saveCredentials` | `fileStorage: true` | same | plain JSON, never encrypted (D19) |
| `storage.getSettings`, `storage.saveSettings` | `FlowStorage.getRuntimeFlowState`, `saveRuntimeFlowState` (`runtimeFlowState` only); `AdminSettingsStore` | — | differs | the other runtime settings are not persisted |
| `storage.getSessions`, `storage.saveSessions` | — | — | missing | no authentication, no sessions |
| `storage.getLibraryEntry`, `storage.saveLibraryEntry` | — | — | missing | |
| `storage.projects` | — | — | missing | |

### 5.2 Context store plugin API

A custom store implements `ContextStore` (`core-runtime`) and is passed as a `ContextStoreFactory` wrapped in a `KgOpaque` in `contextStorage.<name>.module`. Node.js has the built-in `memory` and `localfilesystem` only.

<!-- api-area: context-store -->
| Node-RED | Knotengruen (Kotlin) | Node.js | Status | Notes |
|---|---|---|---|---|
| `store.open` | `ContextStore.open()` | — | same | `suspend` |
| `store.close` | `ContextStore.close()` | — | same | `suspend` |
| `store.get` | `ContextStore.get(scope, key)`, `get(scope, keys)` | — | same | `suspend` instead of a callback; the multi-key variant has a default |
| `store.set` | `ContextStore.set(scope, key, value)`, `set(scope, keys, values)` | — | same | |
| `store.keys` | `ContextStore.keys(scope)` | — | same | |
| `store.delete` | `ContextStore.delete(scope)` | — | same | |
| `store.clean` | `ContextStore.clean(activeNodes)` | — | same | |

Not in Node-RED: `ContextStore.flush()` and `ContextScope.flush(store)` write a cached store now ([COMPAT Context](compatibility.md#context)).

## 6. Admin HTTP API

The routes the stock editor uses, served by `admin-embed` (`KnotengruenAdmin`). Conformance against the reference runtime: `conformance/admin`. Routes are written in Express syntax; `USE` is `app.use` (all methods below the path). The parked Node.js admin served the same routes.

<!-- api-area: admin-routes -->
| Node-RED route | Knotengruen | Status | Notes |
|---|---|---|---|
| `GET /flows`, `POST /flows` | same | same | API versions v1 and v2, deployment types `full`, `nodes`, `flows`, `reload` |
| `GET /flows/state` | same | same | |
| `POST /flows/state` | same | same | only while `runtimeState.enabled` |
| `GET /flow/:id` | same | differs | `404` for the id of a missing tab that nodes reference ([COMPAT Admin](compatibility.md#admin-api--editor)) |
| `POST /flow`, `PUT /flow/:id`, `DELETE /flow/:id` | same | same | |
| `GET /nodes` | same | differs | lists only registered node sets ([COMPAT Admin](compatibility.md#admin-api--editor), Palette) |
| `GET /nodes/messages`, `GET /nodes/:id/messages`, `GET /nodes/:module`, `GET /nodes/:module/:set` | same | same | `:id` of the messages route is `<module>/<set>` |
| `POST /nodes`, `PUT /nodes/:module`, `DELETE /nodes/:module`, `PUT /nodes/:module/:set` | `400 unsupported` | missing | palette manager is off ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `GET /context/:scope(global)`, `GET /context/:scope(global)/*`, `GET /context/:scope(node\|flow)/:id`, `GET /context/:scope(node\|flow)/:id/*` | same | same | Context Data sidebar ([COMPAT Admin](compatibility.md#admin-api--editor)) |
| `DELETE /context/:scope(global)/*`, `DELETE /context/:scope(node\|flow)/:id/*` | same | same | |
| `GET /settings` | same | differs | omits settings of unsupported features ([COMPAT Admin](compatibility.md#admin-api--editor)) |
| `GET /plugins`, `GET /plugins/messages` | empty list (HTML request: empty body), `{}` | differs | no plugins exist |
| `GET /plugins/:module`, `GET /plugins/:module/:set` | `404` (Express page) | differs | Node-RED answers the module info of an installed node module here (like `/nodes/:module`), or a JSON error ([COMPAT Admin](compatibility.md#admin-api--editor)) |
| `GET /diagnostics` | `404` | missing | |
| `GET /auth/login` | `{}` | same | no `adminAuth` |
| `GET /auth/strategy`, `POST /auth/token`, `POST /auth/revoke` | `404` | missing | no authentication ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `GET /` | the editor page | same | |
| `GET /icons`, `GET /icons/:module/:icon`, `GET /icons/:scope/:module/:icon` | same | same | |
| `GET /resources/:module/:path` | same | same | |
| `GET /locales/:namespace` | same | same | |
| `GET /library/:library/:type/*` | empty listings; a file path answers `400 unexpected_error` | differs | local library read is not available ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `POST /library/:library/:type/*` | `400 unsupported` | missing | |
| `GET /credentials/:type/:id` | same | same | passwords are masked |
| `GET /settings/user`, `POST /settings/user` | same | same | persisted with `FileAdminSettingsStore` / `userDir` |
| `USE /theme` | fixed defaults | differs | `editorTheme` is not configurable ([COMPAT §2](compatibility.md#2-unsupported-features), Admin API) |
| `GET /settings/user/keys`, `GET /settings/user/keys/:id`, `POST /settings/user/keys`, `DELETE /settings/user/keys/:id` | `404` | missing | SSH keys belong to projects |
| `GET /projects`, `POST /projects`, `PUT /projects/:id`, `GET /projects/:id`, `DELETE /projects/:id`, `GET /projects/:id/status`, `GET /projects/:id/files`, `GET /projects/:id/files/:treeish/*`, `DELETE /projects/:id/files/_/*` | `404` | missing | projects are off |
| `POST /projects/:id/stage/*`, `POST /projects/:id/stage`, `DELETE /projects/:id/stage/*`, `DELETE /projects/:id/stage`, `POST /projects/:id/commit`, `GET /projects/:id/diff/:type/*`, `GET /projects/:id/commits`, `GET /projects/:id/commits/:sha` | `404` | missing | |
| `POST /projects/:id/push/?*`, `POST /projects/:id/pull/?*`, `DELETE /projects/:id/merge`, `POST /projects/:id/resolve/*` | `404` | missing | |
| `GET /projects/:id/branches`, `POST /projects/:id/branches`, `DELETE /projects/:id/branches/:branchName`, `GET /projects/:id/branches/remote`, `GET /projects/:id/branches/remote/*/status` | `404` | missing | |
| `GET /projects/:id/remotes`, `POST /projects/:id/remotes`, `DELETE /projects/:id/remotes/:remoteName`, `PUT /projects/:id/remotes/:remoteName` | `404` | missing | |
| `WS /comms` | same | same | WebSocket of the editor: heartbeat, debug, status and notifications |

Endpoints that node types add with `RED.httpAdmin` are served from `NodeType.adminRoutes`: `POST /inject/:id` (inject button), `POST /debug/:id/:state` (activate or deactivate; `/debug/:state` for all) and `GET /debug/view/*` (the debug view). A host node type can add its own the same way; the editor has no UI for it without editor resources.

## 7. Gaps worth closing

Candidates for follow-up work, in order of benefit to a host migrating from a hand-written port. None is planned yet; each needs a decision.

1. **Message-level observation** (`RED.hooks` `onSend` / `onReceive` / `onComplete`): a host cannot trace or audit messages between nodes. A small read-only observer in `KnotengruenConfig` would cover most uses (debugging, metrics, audit trail).
2. **Free-standing logger for nodes** (`RED.log.info` and friends, `RED.log.metric` / `audit`): a node can only log through `KgNode.log`; hooks and metrics are listed in COMPATIBILITY §2.
3. **Credentials of other nodes** (`RED.nodes.getCredentials` / `addCredentials` / `deleteCredentials`): config-node patterns that look up a credential of another node need a read accessor on `Red`.
4. **Single-flow API** (`addFlow`, `getFlow`, `updateFlow`, `deleteFlow`) on `Knotengruen`: today a host edits the whole array and calls `setFlows(…, DeployType.FLOWS)`.
5. **Runtime version** (`RED.version`): `Knotengruen` could expose the Node-RED version it is compatible with (`5.0.8`) next to the library version.
6. **Node-defined settings** (`RED.settings.registerNodeSettings`, `opts.settings` of `registerType`): nodes cannot export settings to the editor.
7. **Node.js custom nodes, storage and context stores**: `createRuntime` cannot register a node type, a `FlowStorage` or a `ContextStore`; all three are Kotlin-only (JS nodes are out of scope, D49, [COMPAT §2](compatibility.md#2-unsupported-features)).

## 8. Keeping this page current

`ApiMappingTest` (`:conformance-tests:jvmTest --tests '*ApiMappingTest*'`) reads the reference sources and checks that

- every item of each `<!-- api-area: … -->` table above exists as a backticked token in the first column (generated from `@node-red/util`, `@node-red/runtime`, `@node-red/registry`, `@node-red/editor-api` and the `node-red` package: `RED` members, node API, `RED.util`, `RED.log`, `RED.events`, `RED.hooks`, `RED.settings`, node instance members, runtime API members, storage and context store plugin functions, the keys of `settings.js`, Admin API routes);
- no row names an item the reference does not have;
- every row has a status (`same`, `renamed`, `differs`, `missing`), every link resolves, and README, embedding.md and migration.md link here.

After an upstream bump, run it, add or remove the rows it names, and update the matching COMPATIBILITY rows
(definition of done in .claude/CLAUDE.md). The "Not generated" table of 4.1, the hook ids' notes, the event list of 4.4 and
section 7 are maintained by hand.
