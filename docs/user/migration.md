# Migration guide

For hosts that move to Knotengruen from an existing port or library of the Node-RED® 5.0.8 runtime (for example a
hand-written Kotlin port), or from an earlier Knotengruen snapshot. It lists the toolchain a host can keep, the
fixes a consumer build needs, how to read the API mapping, and a step-by-step path. Knotengruen is provided as is,
without a support commitment (see the [disclaimer](../../README.md#disclaimer)).

## 1. Consumer baseline

Published Android/JVM artifacts work in a library or app built with **Kotlin 2.0.21, AGP 7.4.0, Gradle 8.4, Java 8
bytecode, compileSdk 33, minSdk 31** and raise none of its dependencies (D59;
Knotengruen is built with this toolchain and the JS klibs follow the same baseline):

| dependency | version our jvm/android artifacts ask for |
|---|---|
| kotlin-stdlib | 2.0.21 (built with Kotlin 2.0.21) |
| kotlinx-coroutines | 1.7.3 |
| kotlinx-serialization | 1.7.3 |
| kotlinx-io | 0.3.5 |
| KotlinCrypto hash | 0.5.1 |
| OkHttp (`nodes-network`) | strictly `[4.9.3,4.13)` (prefers 4.12.0) |

They work next to Ktor 2.1.3, Koin 3.5.6 and OkHttp 4.9.3–4.12.x; the Android/JVM runtime artifacts have no Ktor
dependency, only the admin artifacts (`admin-api`, `admin-embed`; the editor server, development use, jvm + android only) use
Ktor 2.1.3 and work next to a Ktor 2.1.3 host. The
`compatConsumerCheck` build (`samples/android-compat-consumer`, see its [README](../../samples/android-compat-consumer/README.md))
verifies this stack: it fails if a pinned version is raised or a class is newer than Java 8. Newer versions of the
kotlinx libraries in the host win (Gradle picks the highest); only the versions above are verified. The JS variants
of the klibs use the same versions; `samples/js-compat-consumer` verifies them in a Kotlin 2.0.21 JS build
([getting-started-kmp-js.md](getting-started-kmp-js.md)).

## 2. Fixes a consumer build needs

- **kotlinx-datetime: any version.** Knotengruen does not depend on kotlinx-datetime (it needed 0.6.x
  before, as 0.7 moved `Instant` and `Clock` to `kotlin.time`). The public API uses its own `KnotengruenClock` and
  `KnotengruenTimeZone` (section 3): replace `kotlinx.datetime.TimeZone` arguments (`ExtraNodes(timeZone)`,
  `InjectNode.type(timeZone)`, the JS date helpers) with `KnotengruenTimeZone.of("Europe/Berlin")`,
  `KnotengruenTimeZone.UTC` or `KnotengruenTimeZone.systemDefault()`.
- **Lint noise:** AGP 7.4's `lintVitalRelease` prints non-fatal `e: ... incompatible version of Kotlin` lines for every
  library with Kotlin 1.9+ metadata (kotlin-stdlib 2.0.21 included); the build succeeds.
- **OkHttp:** an app on OkHttp 4.13+ or 5.x cannot use `nodes-network` (strictly `[4.9.3,4.13)`; 4.9.3–4.12.x are kept). To reuse the app's
  client configuration, pass it with `HttpTransports.okHttp(appClient)`
  ([embedding.md](embedding.md#1-flow-storage-context-and-lifecycle)).

## 3. Clock API

One wall clock per runtime, Node-RED's `Date.now()`: `KnotengruenConfig.clock`, a `KnotengruenClock` (`fun interface`
with `nowMillis(): Long`, default `KnotengruenClock.System`). Nodes read it as `Red.clock`; the node modules take no
clock parameters. A host's tests run in virtual time with a `StandardTestDispatcher` and a clock that follows the same
scheduler (`KnotengruenClock { start + testScheduler.currentTime }`); see
[embedding.md](embedding.md#1b-time-runtime-clock-tests-in-virtual-time). On Node.js the `createRuntime` option is
`clock: () => number`.

## 4. Reading the API mapping

[api-mapping.md](../reference/api-mapping.md) lists every public Node-RED 5.0.8 API item (the `RED` object, the node
API, `RED.util`, runtime APIs, storage and context plugins, settings keys, Admin API routes) with its Knotengruen
counterpart. The Status column says `same`, `renamed`, `differs` or `missing`: start from the rows your port uses,
look at the counterpart, and read the note for `differs` and `missing`. Behavioural differences of the runtime itself
(as opposed to the API) are in [compatibility.md](../reference/compatibility.md), and the per-feature status of the
nodes in [features.md](../reference/features.md).

## 5. Step by step

1. **Dependencies.** Maven artifacts only (D56): `io.github.valtechmobility:knotengruen-runtime-embed` plus the node
   modules you use (`knotengruen-nodes-common`, `-function`, `-sequence`, `-network`, `-host`; opt-in `-extra`,
   `-contrib`). Check the baseline above, see [getting-started-android-jvm.md](getting-started-android-jvm.md).
2. **Configuration.** Replace the port's runtime setup with `Knotengruen { nodes(...); userDir = ...; storage = ...;
   logger(...) }`. Settings keys keep Node-RED's names (`setting("<key>", value)`); see the settings rows of the API
   mapping.
3. **Flows.** `setFlows(json)` deploys, `start()` / `stop()` / `close()` run the lifecycle; with `FileFlowStorage` the
   files are byte-compatible with Node-RED's `flows.json` / `flows_cred.json` (credentials unencrypted, D19).
4. **Channels.** Feed messages in and take messages out with `host in` / `host out` nodes and
   `knotengruen.host.channel(name)` ([embedding.md](embedding.md#2-host-channels)).
5. **Custom nodes.** Kotlin classes extending `KgNode`, registered with `nodeTypes(...)`; JS node modules and
   `RED.nodes.registerType` do not exist ([embedding.md](embedding.md#3-custom-node-types-and-config-nodes)).
6. **Editor and admin (D48).** Runtime artifacts carry no editor content. The unmodified Node-RED editor is served by
   `admin-embed` (Android/JVM only, Ktor 2.1.3, development use). There is no editor for the JS target: the Node.js
   admin (npm package `knotengruen-admin`) is removed for now (not part of the repository).
7. **Tests.** Move host tests to virtual time (section 3) and run the stored flows of the old port through the new
   runtime; the conformance corpus in `conformance/` shows how behaviour is compared with the reference runtime.

## 6. Verification checklist

- The consumer build resolves with the baseline above, `compatConsumerCheck`-style
  (`samples/android-compat-consumer/verify.sh` is a working example).
- Every row of the API mapping your port used has a counterpart or a documented `missing`.
- Flows deploy without `MissingTypesException` (all node types registered) and the `unsupported:` errors you meet
  correspond to rows in [compatibility.md](../reference/compatibility.md).
- Shutdown awaits `close()` so the context store is flushed.

Questions: use the issue tracker of the repository you obtained Knotengruen from; there is no support commitment.

## 7. API changes in earlier snapshots

Hosts that adopted an earlier snapshot of Knotengruen need these changes.

**HTTP transport:** the http request node takes a public `HttpTransport`
(see "http request / OkHttp" in [embedding.md](embedding.md#1-flow-storage-context-and-lifecycle)). The old API is **removed** (not deprecated):
`HttpClients.okHttp(c)` → `HttpTransports.okHttp(c)` (same `HttpRequestLimits` parameter), `HttpClients.default` →
`HttpTransports.default`, `NetworkNodes(httpClient = …)` → `NetworkNodes(transport = …)` (also with `urlExpander`);
`HttpClientFactory` no longer exists. New: `NetworkNodes(transport = HttpTransport { request -> response })` for hosts
that make the requests themselves.

**Context stores on stop:** `Knotengruen.stop()` (Node.js `stop()`) now also closes the context stores,
like Node-RED's runtime `stop()`, and `start()` opens them again ([embedding.md](embedding.md#1-flow-storage-context-and-lifecycle),
"Lifecycle"). `localfilesystem` context is written on `stop()` (before, only by its timer or on `close()`); a
configured `memory` store is empty after `stop()`/`start()` (before, its values survived); without `contextStorage`
nothing changes. Hosts that relied on a configured memory store surviving `stop()` use `stopFlows()`/`startFlows()`
or drop the `memory` entry from `contextStorage`. Custom `ContextProvider`s now get `close()` on every `stop()` and
`load()` on the next start; a `ContextStoreFactory` is called again on every start after `stop()` (a factory that
returns the same instance sees `open()` after `close()`). New (additive): `NodeConfig.decode<T>()` / `decodeCredentials<T>()`
with `NodeConfigException`, `KgValue.toJsonElement()` / `JsonElement.toKgValue()`; `core-model` now exposes
`kotlinx-serialization-json` as an API dependency (same 1.7.3 baseline).

**Runtime clock:** one runtime clock (`KnotengruenConfig.clock`, [embedding.md](embedding.md#1b-time-runtime-clock-tests-in-virtual-time))
replaces the clock parameters of the node modules — `ExtraNodes(clock, timeZone, locationProvider)` →
`ExtraNodes(timeZone, locationProvider)` (pass the location provider by name: `ExtraNodes(locationProvider = …)`),
`ContribNodes(clock)` / the internal `ContribNodes(clock, counterStateInContext)` → `ContribNodes(counterStateInContext)`,
`InjectNode.type(clock, timeZone)` → `InjectNode.type(timeZone)`, `DebugNode.type(clock)` → `DebugNode.type`, and
the `KnotengruenRuntime` constructor takes a `KnotengruenClock`. Nodes read the time through `Red.clock` (custom
`Red` implementations add it).

**Editor modules (D48):** the editor descriptors moved to the editor modules —
`io.github.valtechmobility.knotengruen.nodes.host.HostNodeSet` → `io.github.valtechmobility.knotengruen.nodes.host.editor.HostNodeSet` (`nodes-host-editor`),
`…nodes.extra.ExtraNodeSet` → `…nodes.extra.editor.ExtraNodeSet` (`nodes-extra-editor`),
`…nodes.contrib.ContribNodeSet` → `…nodes.contrib.editor.ContribNodeSet` (`nodes-contrib-editor`); the set names a
runtime needs are constants of the node modules (`HostNodes.SET_ID`, `ExtraNodes.LOCATION_SWITCH_ID`,
`ContribNodes.THROTTLE_ID`, …). Hosts using `admin-embed` need no change (it depends on the editor modules). In
core-runtime, `I18n.enUS` is gone (catalogs: `I18n(CoreRuntimeMessages.catalogs)` from `core-runtime-messages`) and
`LocalFileSystemContextStore` / the internal `KnotengruenRuntime` constructor take their `translator` explicitly.
