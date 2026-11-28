# Knotengruen features — compatibility with Node-RED® 5.0.8 flows

What works, what works differently and what is not available, feature by feature. Details and the exact Node-RED vs
Knotengruen behaviour of every difference are in [docs/reference/compatibility.md](compatibility.md) (linked as
"COMPAT"); option-level test coverage of the nodes is in [conformance/coverage-matrix.md](../../conformance/coverage-matrix.md).

Status: **yes** = supported like Node-RED · **differs** = supported with a documented divergence · **no** = not
available (fails with an `unsupported: …` error or is absent, as described in COMPAT; not planned ones are listed in [DECISIONS.md](../project/DECISIONS.md) "Not planned") · **deferred** = not available,
planned for later ([DECISIONS.md](../project/DECISIONS.md) "Deferred").

## Platforms and packaging
| Feature | Status | Notes |
|---|---|---|
| Android (embedded in an app or background service, Kotlin API `Knotengruen`) | yes | consumer toolchain Kotlin 2.0.21 / AGP 7.4.0 / Gradle 8.4 / Java 8 / compileSdk 33 / minSdk 31 without raising coroutines 1.7.3, serialization 1.7.3, kotlinx-io 0.3.5, KotlinCrypto 0.5.1, OkHttp 4.9.3–4.12.x; no kotlinx-datetime dependency, so any host version incl. 0.7+ — [COMPAT Android host](compatibility.md#android-host) |
| Node.js ≥ 18 (`knotengruen-runtime` npm package; the `knotengruen-admin` package and CLI `knotengruen` are not part of the repository for now) | differs | own JS API instead of `RED.init` — [COMPAT Node.js package](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red) |
| Unmodified Node-RED 5.0.8 editor (for development and debugging; shows the Node-RED name and logo) | yes | Admin API + `/comms` websocket; on Android served from APK assets ([samples/android-demo](../../samples/android-demo)) |
| Several runtimes in one process | yes | [COMPAT §1](compatibility.md#1-supported-scope) |
| Headless builds without editor content (runtime artifacts, `knotengruen-runtime`, a service app: no node HTML, help, icons, editor files; those live in `nodes-*-editor`, used by the admin artifacts) | yes | D48, checked by `runtimeArtifactsCheck` — [docs/user/embedding.md](../user/embedding.md) |
| Message catalogs separate from the logic (`*-messages` modules, included by default: texts as in Node-RED) | yes | core catalogs carry only runtime texts, no editor-only texts ([COMPAT](compatibility.md#3-behavioural-divergences)); leaving them out (`KnotengruenMessages.None`) shows keys — [docs/user/embedding.md](../user/embedding.md#1a-message-catalogs) |
| JS-implemented nodes / npm node modules (`RED.nodes.registerType`) | no | custom node types in Kotlin only — [COMPAT §2](compatibility.md#2-unsupported-features) |
| Native targets (linuxX64, …) | deferred | |

## Nodes
| Node | Options and message properties | Status | Notes |
|---|---|---|---|
| inject | properties (`str num bool json bin date env msg flow global`), legacy payload/topic, repeat interval, crontab (seconds, `L`/`W`/`#`, aliases, DST), once/onceDelay, inject button | yes | crontab after wall-clock jumps and never-matching crontabs: differs (improvement); `close` without context cleanup: differs — [COMPAT Nodes](compatibility.md#nodes) |
| inject | property type `jsonata` | deferred | |
| debug | active, sidebar, console, node status (auto/msg/counter), complete msg or property, `debugMaxLength`/`debugStatusLength`, pop-out window | yes | |
| debug | runtime WARN/ERROR records in the sidebar | differs | only while an editor admin is attached — [COMPAT Nodes](compatibility.md#nodes) |
| debug | JSONata output expression; `debugUseColors` | deferred / no | [COMPAT §2](compatibility.md#2-unsupported-features) |
| complete, catch, status | scope all / selected nodes / group, catch uncaught, `msg.error`, `msg.status` | yes | |
| link in / out / call | links across tabs, return mode, static and dynamic `link call`, timeout | yes | |
| comment, junction, unknown, global-config (env, credentials) | | yes | |
| switch | 19 rules + otherwise, property types, stop after first match, recreate message sequences, regex flags | yes | regex corner cases: differs — [COMPAT Runtime](compatibility.md#runtime) |
| switch | JSONata property, rule values and expression rule | deferred | |
| change | set / change / delete / move, regex replace, all non-JSONata value types | yes | `env` value resolved at the first message: differs — [COMPAT Nodes](compatibility.md#nodes) |
| change | JSONata value | deferred | |
| range | scale / clamp / roll / drop, rounding | yes | |
| template | mustache and plain text, output string / parsed JSON, `msg.template`, `flow`/`global`/`env` in the view | yes | send ordering with several messages at once: differs (no microtask queue) — [COMPAT Runtime](compatibility.md#runtime) |
| template | YAML output beyond a flat subset; mustache lambdas | deferred / no | [COMPAT §2](compatibility.md#2-unsupported-features) |
| delay | delay (fixed / `msg.delay` / random), rate limit (all / per topic, drop, queue, timed, burst), `msg.reset` / `flush` / `toFront` / `rate` | yes | drop-mode window with a changing `msg.rate`: differs — [COMPAT Nodes](compatibility.md#nodes) |
| trigger | send / wait / extend / resend, all value types, per topic, second output, `msg.reset` / `msg.delay` | yes | |
| filter (rbe) | block unless changed (+ ignore initial), deadband / narrowband (+ equal), per topic, `msg.reset` | yes | |
| filter (rbe) | last values kept in node context, surviving restarts with a persistent context store (Knotengruen extension) | differs | off by default; `FunctionNodes(filterStateInContext = true)`, Node.js `filterStateInContext`, CLI `--filter-state-in-context` — [COMPAT Nodes](compatibility.md#nodes) |
| http request | GET / POST / PUT / DELETE / HEAD / `msg.method`, URL templates, `msg.url`, return text / buffer / JSON, query from payload, basic / digest / bearer auth, headers, cookies, redirects, `msg.requestTimeout`, multipart, HTTPS with public CAs, `httpRequestTimeout` | yes | User-Agent, keep-alive, env proxy variables, concurrency caps, header encoding and order on Android/JVM, query regrouping on Node.js: differs — [COMPAT Nodes](compatibility.md#nodes), [Android host](compatibility.md#android-host) |
| http request | GET/HEAD with a body (all platforms); `insecureHTTPParser` on Node.js (Android/JVM always parse leniently); Latin-1 header values on Android/JVM | no | [COMPAT §2](compatibility.md#2-unsupported-features) |
| http request | `tls-config` (custom CA, client certificates, no verification), `http proxy` | no | not planned (D49); config nodes load (inert), requests using them fail with `unsupported:` |
| split | string / buffer / fixed length / array / object, streaming, `msg.parts` | yes | empty binary delimiter: differs — [COMPAT Nodes](compatibility.md#nodes) |
| join | automatic, manual (string / buffer / array / object / merged object, count, timeout, `msg.complete`, accumulate) | yes | |
| join | reduce mode (JSONata) | deferred | |
| sort | message property or sequence, ascending / descending, numeric | yes | sort algorithm for inconsistent comparators: differs — [COMPAT Nodes](compatibility.md#nodes) |
| sort | JSONata key | deferred | |
| batch | by count (overlap), by interval (empty messages), concatenate sequences by topic | yes | |
| host in / host out | bridge between flows and the host app (not in Node-RED) | yes | [docs/user/embedding.md](../user/embedding.md) |
| start (`nodes-extra`, not in Node-RED) | one message 100 ms after the first start ever, built from `props` like inject's (empty `p` = payload, missing `vt` = timestamp; no `props` = empty message); flag in node context, reset when the node is removed | yes | needs a persistent default context store — [nodes-extra spec](../superpowers/specs/nodes-extra.md) |
| datetime_switch (`nodes-extra`, not in Node-RED) | routes by the current local time with "between" rules on partial ISO dates/times (repeating ranges, overnight / New-Year wrap) and "otherwise" | yes | time zone injectable (`ExtraNodes(timeZone)`), time from the runtime clock (`KnotengruenConfig.clock`) — [nodes-extra spec](../superpowers/specs/nodes-extra.md) |
| location_switch (`nodes-extra`, not in Node-RED) | routes by the current position (host `LocationProvider`) with "inside" rules on GeoJSON polygons (holes, MultiPolygon) drawn on a map, and "otherwise" | yes | needs `ExtraNodes(locationProvider = …)` / Node.js option `locationProvider`; map tiles need internet; tile server configurable (`KnotengruenAdminConfig.locationSwitchMapTiles`; default OpenStreetMap) — [nodes-extra spec](../superpowers/specs/nodes-extra.md) |
| throttle (`nodes-contrib`, node-red-contrib-throttle 0.1.7) | by time / count / block size / reset, `locked`, `msg.reset`; editor set and icon of the npm package | yes | opt-in `ContribNodes()`; `Date.now()` from the runtime clock (`KnotengruenConfig.clock`) — [nodes-contrib spec](../superpowers/specs/nodes-contrib.md) |
| counter (`nodes-contrib`, node-red-contrib-counter 0.1.6) | init / step / increment or decrement, `msg.increment` / `msg.decrement` / `msg.reset`, lower / upper limits with flags, single or split output; editor set and icon of the npm package | yes | opt-in `ContribNodes()` — [nodes-contrib spec](../superpowers/specs/nodes-contrib.md) |
| counter (`nodes-contrib`) | count kept in node context, surviving restarts with a persistent context store (Knotengruen extension) | differs | off by default; `ContribNodes(counterStateInContext = true)`, Node.js `counterStateInContext`, CLI `--counter-state-in-context` — [COMPAT Nodes](compatibility.md#nodes) |
| function, exec | | no | not planned (D49) |
| mqtt, http in / response, websocket, tcp, udp | | no | not planned (D49) |
| csv, html, json, xml, yaml, file, file in, watch | | no | not planned (D49) |

## Expressions and typed inputs
| Feature | Status | Notes |
|---|---|---|
| Typed inputs `str num bool json bin date re env msg flow global` (incl. context store prefixes, `date` formats) | yes | flows use the process time zone as in Node-RED; Kotlin hosts may pass a named `KnotengruenTimeZone` (also on Node.js) — [COMPAT Node.js package](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red) |
| Message property expressions (`a.b[0]["c"]`, nested `[msg.x]`) | yes | |
| JSONata (`jsonata` typed input and node options) | deferred | behaves like an invalid expression, text `unsupported: jsonata` |
| Message values | differs | JSON values, Buffer, Date, RegExp; no typed arrays, BigInt, functions; sparse indices ≥ 2^20 unsupported — [COMPAT Runtime](compatibility.md#runtime), [§2](compatibility.md#2-unsupported-features) |
| Error texts | differs | Node-RED catalog texts identical, third-party library texts not (D26) — [COMPAT §3](compatibility.md#3-behavioural-divergences) |

## Runtime
| Feature | Status | Notes |
|---|---|---|
| Flows, disabled nodes/tabs, config nodes, groups (nested, env), junctions | yes | malformed group nesting is tolerated instead of hanging — [COMPAT Runtime](compatibility.md#runtime) |
| Subflows (env, status output, nested, credentials) | yes | published subflow modules: no; recursive subflows are refused — [COMPAT §2](compatibility.md#2-unsupported-features) |
| Full and partial deploys (`full`, `nodes`, `flows`, reload), revisions | yes | deploy while stopped logs no "Updated flows" — [COMPAT Runtime](compatibility.md#runtime) |
| catch / status / complete routing, `done`, `node.error`, `node.status` | yes | |
| Env vars (`NR_NODE_*`, `NR_FLOW_*`, `NR_GROUP_*`, `NR_SUBFLOW_*`, `$parent.`, `${VAR}`, `global-config` env) | yes | Kotlin hosts get no process environment by default — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red) |
| Credentials | differs | stored unencrypted (D19), encrypted files rejected |
| Context: memory and `localfilesystem` stores (cache, flush interval, Node-RED file layout), `$parent`, store prefixes | yes | blocking file I/O on the runtime thread, unsafe scope ids rejected — [COMPAT Context](compatibility.md#context) |
| CLI `--context-store memory\|localfilesystem` (parked with the Node.js admin, which is not part of the repository for now; default `memory`; `localfilesystem` keeps node/flow/global context in `<userDir>/context`) | differs | stands in for the settings file's `contextStorage` default store; no named/custom stores — [COMPAT Node.js package](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red) |
| Context multi-key `get`/`set` (array keys: `get(keys, store)`, `set(keys, values, store)`) | yes | |
| `RED.util` (cloneMessage, get/setMessageProperty, evaluateNodeProperty, encodeObject, …) for Kotlin nodes | yes | |
| Hooks (`RED.hooks`), metrics (`node.metric()`) | no | [COMPAT §2](compatibility.md#2-unsupported-features) |
| Runtime message language (`lang`, `LANG`) | no | always en-US |

### Settings (`settings.js` keys)
| Setting | Status | Notes |
|---|---|---|
| `functionGlobalContext`, `exportGlobalContextKeys`, `contextStorage`, `envVarExcludes`, `runtimeSyncDelivery`, `debugMaxLength`, `debugStatusLength`, `httpRequestTimeout`, `flowFile`, `flowFilePretty`, `userDir` | yes | |
| `nodeCloseTimeout` | differs | a timed-out close is cancelled — [COMPAT Runtime](compatibility.md#runtime) |
| `nodeMessageBufferMaxLength` | differs | read once per node — [COMPAT Runtime](compatibility.md#runtime) |
| `logging` | differs | Kotlin: `logger(level, handler)` / `logs()`; Node.js: `log` events |
| `apiMaxLength`, `httpAdminRoot` | yes | as admin options (`KnotengruenAdminConfig`) |
| `credentialSecret` | no | D19 |
| `editorTheme`, `paletteCategories`, `nodeDefaults`, `httpAdminCors`, `debugUseColors`, `lang` | no | [COMPAT §2](compatibility.md#2-unsupported-features) |
| `adminAuth`, `httpNodeAuth`, `https`, `httpServerOptions`, `httpAdminMiddleware`, `httpNodeMiddleware`, `httpStatic`, `uiHost`/`uiPort` (use admin `host`/`port`) | no | [COMPAT Node.js package](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red) |
| `runtimeState` (`enabled`, `ui`: stop/start flows from the editor) | yes | runtime setting or `KnotengruenAdminConfig.runtimeState`; the stopped state is persisted by `FileFlowStorage` — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red) |
| `runtimeMetricInterval`, `httpRequestTimingLog`, `diagnostics`, `safeMode`, `telemetry` | no | |
| `functionTimeout`, `functionExternalModules`, `externalModules`, `nodesDir`, `execMaxBufferSize`, `fileWorkingDirectory`, settings of out-of-scope network nodes | no | the nodes are deferred |

## Admin API and editor
| Feature | Status | Notes |
|---|---|---|
| Flows API (`/flows` v1/v2, `/flow/:id`, deploy types, revision conflict `409`) | yes | `GET /flow/<phantom tab>` is `404` — [COMPAT Admin](compatibility.md#admin-api--editor) |
| Node sets, icons, locales, settings, user settings, credentials, debug/inject admin routes | yes | user settings persisted with `FileAdminSettingsStore` |
| Icons and static editor files of third-party node sets (`EditorNodeSet.icons` / `files`, bundled via the `knotengruen.editor-assets` build convention, third-party files from their npm tarballs) | yes | only declared files — [COMPAT Admin](compatibility.md#admin-api--editor) |
| `/comms` (status, debug, runtime events, notifications, keep-alive) | yes | |
| Request size limit (`apiMaxLength`), `Host`/`Origin` checks (`allowedHosts`) | differs | stricter than Node-RED — [COMPAT Admin](compatibility.md#admin-api--editor) |
| Failed-deploy log, audit log, nested form bodies | differs | [COMPAT Admin](compatibility.md#admin-api--editor) |
| Context Data sidebar (`/context`: node/flow/global context per store, refresh, delete, store selector, typed-input key completion `keysOnly`) | yes | custom `ContextProvider` not inspectable — [COMPAT Admin](compatibility.md#admin-api--editor) |
| Stop/start flows (Deploy menu "Stop flows"/"Start flows", `GET/POST /flows/state`, `runtimeState` in `/settings`) | yes | with `runtimeState.enabled`; `404` body differs — [COMPAT Admin](compatibility.md#admin-api--editor) |
| Palette manager, library (read and save), `/diagnostics`, projects, authentication, multiplayer, editor plugins, themes | no | [COMPAT §2](compatibility.md#2-unsupported-features) |

## Embedding (not part of Node-RED)
| Feature | Status | Notes |
|---|---|---|
| Kotlin `Knotengruen` API: `setFlows`/`getFlows`/`start`/`stop`/`reload`/`close`, `clearContext`, events, statuses, debug messages, logs, uncaught errors | yes | flows with unknown types are rejected (D21) — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red) |
| Optional `FileFlowStorage` (Node-RED file format) | yes | no fsync, host-chosen file name |
| Flow run state from the host (`Knotengruen.flowState`, `stopFlows()`/`startFlows()`; JS `flowState`, `stopFlows()`/`startFlows()`), kept across restarts | differs | persisted only by storages implementing `saveRuntimeFlowState` (`FileFlowStorage`: `.config.runtime.json`) — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red) |
| Host-registered Kotlin node types, `host in`/`host out` channels | yes | [docs/user/embedding.md](../user/embedding.md) |
| Context flush on demand (`ContextScope.flush`) | yes | [COMPAT Context](compatibility.md#context) |
| `stop()` closes the context stores and `start()` opens them again, like Node-RED's runtime `stop()`/`start()` (`localfilesystem` flushed on stop; a configured `memory` store starts empty) | yes | [embedding.md §1](../user/embedding.md#1-flow-storage-context-and-lifecycle) |
| Typed node configuration (`NodeConfig.decode<T>()`, `decodeCredentials<T>()`, kotlinx-serialization) and `KgValue` ↔ `JsonElement` conversion (`toJsonElement()`, `toKgValue()`) | yes | Knotengruen extension, [embedding.md §3](../user/embedding.md#3-custom-node-types-and-config-nodes) |
| Deploy-diff signal for custom nodes with persisted state (`KgNode.configChange`, `NodeConfig.diffedProperties`, `keepsStoredState`) | yes | Knotengruen extension — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red) |
| Host-supplied `OkHttpClient` for http request (Android/JVM, `HttpTransports.okHttp`) | yes | [COMPAT Android host](compatibility.md#android-host) |
| Host-supplied HTTP transport for http request (`NetworkNodes(transport = HttpTransport { … })`): the host makes the requests itself | yes | Knotengruen extension — [COMPAT Android host](compatibility.md#android-host) |
| Host URL expander for http request (`NetworkNodes(urlExpander = …)`, Node.js `httpUrlExpander`): host placeholders in configured URLs, expanded per message before mustache | yes | Knotengruen extension — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red) |
| No Ktor in the Android/JVM runtime artifacts (host apps may use any Ktor version; `admin-api` / `admin-embed` are jvm + android only on Ktor 2.1.3, usable next to a Ktor 2.1.3 host) | yes | D53, `noKtorRuntimeCheck`; [docs/user/embedding.md](../user/embedding.md) |
| One runtime wall clock (`KnotengruenConfig.clock`: `KnotengruenClock`, Node.js option `clock`) for `Date.now()` of all nodes; host tests in virtual time with a `StandardTestDispatcher` and a clock bound to its scheduler | yes | Knotengruen extension — [COMPAT Embedding API](compatibility.md#embedding-api-not-part-of-node-red), [embedding.md §1b](../user/embedding.md#1b-time-runtime-clock-tests-in-virtual-time) |
| Test support for hosts: published `runtime-embed-testing` (jvm, android, js) with `virtualTime(scheduler, start)`, `runAtCurrentTime { }` and the `test` node type (`TestNodes`: send into a flow, record what arrives) | yes | Knotengruen extension — [embedding.md §1b](../user/embedding.md#1b-time-runtime-clock-tests-in-virtual-time) |
| Local time zone for crontabs, `datetime_switch`, date formats: `KnotengruenTimeZone` (system default, IANA id, fixed offset; also named zones on Node.js), no kotlinx-datetime dependency | yes | Knotengruen extension — [COMPAT Node.js package](compatibility.md#nodejs-package-knotengruen-runtime-vs-embedding-requirenode-red), [embedding.md §1b](../user/embedding.md#1b-time-runtime-clock-tests-in-virtual-time) |
| `KnotengruenConfig.dispatcher` fails fast (`IllegalArgumentException`) for dispatchers that never dispatch (`Dispatchers.Unconfined`) | yes | [embedding.md](../user/embedding.md#1-flow-storage-context-and-lifecycle) |
