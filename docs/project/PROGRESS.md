# Progress

_Maintained by the orchestrator. Last update: 2026-11-24._

## Current status

The Node-RED 5.0.8 core node scope of
[PLAN.md](PLAN.md) is implemented on Android, JVM and Node.js: runtime engine, context stores, subflows and groups, the
common, function, sequence and network (http request) nodes, the contrib nodes throttle and counter, Knotengruen's own
nodes (`nodes-extra`), the Kotlin embedding API, the `knotengruen-runtime` npm package and the admin with the
unmodified editor (jvm and Android). What works, what differs from Node-RED and what is missing:
[features](../reference/features.md), [compatibility](../reference/compatibility.md). Items before `1.0`:
[BACKLOG § Towards 1.0](BACKLOG.md#towards-10).

## Open plans

| Plan | Status | Notes |
|---|---|---|
| [093 Node.js `createRuntime({ httpTransport })`](../superpowers/plans/093-node-http-transport-option.md) | ⏸ deferred | dropped for now (no plain-JS host needs it; Kotlin hosts have `HttpTransport`) |

## Open follow-ups

**CI**
- [ ] `nodes-network` `HttpRequestNodeTest` "should send HEAD request" (`jvmTestOkHttpMinimum`) failed once on a GitHub
      runner with `ECONNREFUSED localhost:<port>` (2026-11-24); the CI gate retries a failed batch once. Find the cause
      (test server bind address vs `localhost` resolution, or server lifecycle).

**Runtime and nodes**
- [ ] Ordering: Node-RED defers some sends to a Promise microtask (e.g. template mustache output); the runtime has no
      microtask queue (D8). Affects ordering only when several messages are injected at once (case
      `gaps/template/formats` allowlisted). Decide whether to add microtask semantics.
- [ ] `re` typed input is `KgOpaque(JsRegExp)`; a first-class regexp `KgValue` only if a node needs it (D9).
- [ ] `localfilesystem`: file I/O runs on the runtime dispatcher (only at flush with cache on); consider offloading
      writes (`Dispatchers.IO` on JVM/Android) if flushes cause latency. Align the compatibility row "localfilesystem
      I/O" ("only at flush") with docs/user/embedding.md ("at load, flush and close").
- [ ] Context stores created in a failed reload attempt are not closed; after a failed `load()` reads come from the
      previous default store until the next load.
- [ ] start node: no editor validator on its property list.
- [ ] location_switch: no bounding-box pre-check and no backpressure for a provider that never returns (documented);
      `GeometryCollection` ignored; the editor JS helpers have no committed tests.
- [ ] http request on Node.js: the message is copied twice when a URL expander hook is set (correct, minor cost).
- [ ] Embedding: `Dispatchers.setMain(UnconfinedTestDispatcher())` passes the dispatcher check and fails later
      (KDoc); JS `systemDefault()` builds an `Intl.DateTimeFormat` per call; JS time values beyond ±8.64e15 throw a
      platform exception; the decode/JSON helpers are Kotlin-only (no Node.js facade).

**Tests and build**
- [ ] golden.js supports only one catch/status/complete node per case; TLS/proxy http request variants have no
      conformance cases.
- [ ] No instrumented on-device http tests; `AssetManagerAssetSource` (demo app) has no host-side test (would need
      Robolectric).
- [ ] `MultiRuntimeTest`: the CPU-isolation case is timing-sensitive under heavy machine load; `link call` is not
      covered.
- [ ] No dedicated test for type replacement on re-registration (`NodeRegistry.register` overwrites); no tests for
      cross-thread `TestNodes.send` / `runAtCurrentTime`; no JDK HttpClient end-to-end test in admin-api (acceptance
      covers it).
- [ ] Test helpers: the Base64 decoder is stricter than Node's for malformed tokens; the default-host test checks via
      the Host check, not socket reachability; the conformance aggregate counts skipped cases coarsely.
- [ ] `coverageByLevel` is not compatible with isolated projects (like `detektCollect`); two acceptance assertions
      could be stronger (`requestTimeout` NaN warning, `POST /flow` id read-back).
- [ ] The full Gradle gate runs out of memory at 2 GB heap in one invocation: run in batches or raise
      `org.gradle.jvmargs` for CI.
- [ ] Publishing: no publish-time guard for the `knotengruen-` artifact id prefix; re-measure the npm package sizes
      before quoting them (D33).
