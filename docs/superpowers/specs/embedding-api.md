# Embedding API (`Knotengruen`)
- **Modules:** `runtime-embed` (`Knotengruen`, `KnotengruenConfig`, observability types, `storage.FlowStorage`/`FileFlowStorage`), `core-runtime` (`KnotengruenRuntime`, `@InternalKnotengruenApi`, `MissingTypesException`, `DeployType`, `EnvSource`)
- **Decisions:** D8, D14, D15, D18, D19, D21, D23, D34, D35, D36, D37

## Scope
The Kotlin API through which a host (Android background service, D14; the Node.js package wraps the same API) runs
Node-RED flows without the HTTP admin API: builder/configuration, lifecycle, deploying and reading flows, optional
flow storage, observability flows, threading/dispatcher, several runtimes per process, and the opt-in boundary to
runtime internals. Host channels and custom node types are in [host-integration.md](host-integration.md); context
semantics (incl. `clearContext`) in [context.md](context.md).

## Requirements
- **R-EMBED-1** `Knotengruen { … }` creates a runtime without starting it; node modules are opt-in (`nodes(...)`),
  custom types via `nodeTypes(...)`; settings via typed helpers (`userDir`, `contextStorage`, `functionGlobalContext`,
  `nodeMessageBufferMaxLength`, `nodeCloseTimeout`, `debugMaxLength`), `setting(name, value)`, `env`, `storage`,
  `dispatcher`, `logger(level) { }`. The library contains no DI framework (D34).
- **R-EMBED-2** Lifecycle `CREATED → STARTED ⇄ STOPPED → CLOSED` is exposed as `state: StateFlow`; `start()` and
  `stop()` are idempotent; `stop()` stops the flows and closes the context stores, `start()` loads them again (Node-RED's
  runtime `stop()`/`start()`, context R-CTX-16); `close()` is idempotent, stops flows, flushes/closes context stores and releases the
  dispatcher; afterwards every call except `close()` fails with `IllegalStateException`.
- **R-EMBED-2a** `close()` always ends in `CLOSED` with every runtime coroutine (node timers, context flush timer)
  cancelled, also when the caller is cancelled or stopping/flushing throws (the exception is rethrown afterwards).
  Once it holds the lifecycle lock, stopping the flows and flushing the context are not cancellable: `close()` returns
  after at most about `nodeCloseTimeout` (default 15 s) plus the flush, plus the wait for a lifecycle call in
  progress. If the caller is cancelled while another lifecycle call still holds the lock, `close()` does not wait: it
  cancels the runtime without flushing, the state never leaves `CLOSED` again, and node modules implementing
  `RuntimeClosedListener` are notified once on the runtime dispatcher when that call has finished.
- **R-EMBED-3** `setFlows(json | KgArray, credentials?, type = FULL)` validates, saves (with storage) and deploys the
  flows and returns Node-RED's revision (SHA-256 hex of `JSON.stringify(flows)`); with running flows it restarts them
  per deploy type, otherwise they start with `start()` (or right away after a failed `start()`, R-EMBED-6a). Invalid
  JSON or non-object entries fail with `IllegalArgumentException`. Credentials as in Node-RED's `flows.setFlows`: the
  `credentials` argument (`{nodeId: {...}}`) replaces the stored credentials **of the nodes it names**; credentials of
  other nodes still in the flows are kept, those of nodes no longer in the flows are removed.
- **R-EMBED-4** Flows using unregistered node types are rejected with `MissingTypesException(types)` and a
  `RuntimeEvent.MissingTypes` event; running flows stay untouched and nothing is saved (D21).
- **R-EMBED-5** `getFlows()` returns the deployed flows without credentials and the current revision.
- **R-EMBED-6** With a `FlowStorage`, the first `start()` without a prior `setFlows` loads and runs the stored flows
  and credentials (`MissingTypesException` if they use unknown types, nothing starts); every deploy saves flows, and
  credentials only when they changed; `reload()` redeploys what the storage holds and fails without storage.
- **R-EMBED-6a** A `start()` that fails with `MissingTypesException` is remembered like Node-RED's "started, waiting
  for types": the next successful `setFlows` or `reload()` starts the flows (`state` becomes `STARTED`) without a
  further `start()`; `stop()` cancels that request. Other start failures are not remembered.
- **R-EMBED-7** `FileFlowStorage(dir)` reads and writes `flows.json` / `flows_cred.json` byte-compatible with Node-RED
  5.0.8's localfilesystem storage: plain credentials (D19; encrypted files are rejected), `.backup` files, temp file +
  rename, BOM tolerated, empty file restores from backup, compact unless `flowFilePretty` (or `pretty = true`, D23),
  `flowFile` argument supported.
- **R-EMBED-8** Observability flows are hot and buffer 1024 items per collector (drop oldest): `events`
  (`FlowsStarted`, `FlowsStopped`, `Deployed(revision)`, `MissingTypes`), `statuses` (`NodeStatusUpdate`),
  `debugMessages` (exactly the debug-sidebar object), `logs(level)` (`LogEvent`), `uncaughtErrors` (errors no catch node
  handled, with message, `msg` and cause). `logger(level)` callbacks see every record synchronously, also before
  anyone collects. An exception thrown by a `logger` callback is isolated: the other loggers, the observability flows
  and the node or timer that logged are unaffected, and the failure is reported once per logger as a WARN record on
  `logs()`.
- **R-EMBED-9** A redeploy of running flows emits `FlowsStopped`, `FlowsStarted`, `Deployed(revision)` in this order.
- **R-EMBED-10** All suspending API functions may be called from any thread; lifecycle and deploy calls are
  serialised; flows run on `KnotengruenConfig.dispatcher` (default `Dispatchers.Default`) wrapped with
  `limitedParallelism(1)` (D8), so any host dispatcher is safe and a `StandardTestDispatcher` keeps virtual time.
  Dispatchers that never dispatch (`Dispatchers.Unconfined`, `UnconfinedTestDispatcher`) fail fast in the setter with
  an `IllegalArgumentException` naming `KnotengruenConfig.dispatcher`.
- **R-EMBED-11** Several `Knotengruen` instances per process are isolated (D36): engine, registry, context, comms, link
  targets, host channels, storage and observability are per runtime; on JVM/Android a CPU-bound node in one runtime
  does not stall another. Host rules: one `HostNodes()` per runtime, separate storage/`userDir`, separate admin ports.
- **R-EMBED-12** `Knotengruen.advanced` gives `red`, `storage`, `runtime`, `withRuntime { }` (runs on the runtime
  dispatcher) and `setFlowsAllowingMissingTypes` (Node-RED store-and-wait for the editor, D21). `KnotengruenRuntime`
  members that bypass `Knotengruen`'s lifecycle/storage or expose internals require `@OptIn(InternalKnotengruenApi::class)`
  (compile error otherwise, D37); `settings`, `red`, `started`, `flows`, `missingTypes`, `getNode`, `eachNode`,
  `withRuntime` stay unannotated.
- **R-EMBED-13** There is no `beforeDeploy` hook (D35); hosts inspect flows (and `nodeTypes`) before `setFlows`.
- **R-EMBED-14** `advanced.withRuntimeSerialized { }` runs a block on the runtime dispatcher after any lifecycle or
  deploy call in progress has finished and keeps such calls out while it runs (used by `HostChannel.send`). It must not
  be called from code a deploy waits for (a node's `onClose`).
- **R-EMBED-15** The KDoc, runtime-embed README and docs/user/embedding.md list the exceptions `start()`, `setFlows()`,
  `reload()` and `close()` can throw (`MissingTypesException`, `IllegalArgumentException`, `IllegalStateException`,
  `ContextStoreException`, `UnsupportedFeatureException`, kotlinx-io `IOException`) and show a service pattern that
  reports every failure and keeps running.

- **R-EMBED-16** Flow run state (Node-RED's `runtimeAPI.flows.setState`): `stopFlows()` stops the flows
  of a started runtime without stopping it (`state` stays `STARTED`, the deployed flows and revision stay, deploys save
  without starting), `startFlows()` starts them again; `flowState: StateFlow<FlowState>` (`STARTED`/`STOPPED`, Node-RED
  `flows.state()`) reports it. Before `start()` or after `stop()` both only set the state. The state is persisted
  through `FlowStorage.saveRuntimeFlowState` (default: not persisted) — `FileFlowStorage` writes `runtimeFlowState` into
  `<directory>/.config.runtime.json` like Node-RED (other keys kept) — and read on the first `start()`, so a restarted
  runtime loads the flows without starting them. A `runtimeFlowState` runtime setting takes precedence and is never
  written; a failure to save is logged as WARN.
- **R-EMBED-17** Node state in context is host configuration per node type, editors stay unmodified:
  `FunctionNodes(filterStateInContext = true)` (R-FUNCTION-15) and `ContribNodes(counterStateInContext = true)`
  (R-CONTRIB-6); the defaults (`FunctionNodes`, `ContribNodes()`) keep the in-memory state of Node-RED / the package.
  The state survives restarts only with a persistent default context store (`contextStorage` default
  `localfilesystem`, R-CTX-5); without a configured store Node-RED deletes node context when the flows stop.

- **R-EMBED-18** Hosts can expand their own placeholders in the configured URL of http request nodes
  before Node-RED's mustache rendering: `NetworkNodes(urlExpander = HttpUrlExpander { url, msg -> … })`
  (R-NETWORK-15; Node.js `httpUrlExpander`, R-NODEJS-18). Without it the behaviour is Node-RED's.

- **R-EMBED-19** One wall clock per runtime: `KnotengruenConfig.clock` (`KnotengruenClock`, a
  `fun interface` returning epoch milliseconds; default `KnotengruenClock.System`; Node.js option `clock`,
  R-NODEJS-19) is Node-RED's `Date.now()` for the typed input `date`, inject crontab schedules, debug timestamps and
  status throttling, `datetime_switch`, the `throttle` time mode, cookie expiry of http request and
  `LogEvent.timestamp`. Nodes read it through `Red.clock`; node modules take no clock of their own (`ExtraNodes`,
  `ContribNodes`, `InjectNode.type`, `DebugNode.type` lost theirs). Our own type keeps the public API free of
  `kotlin.time.Clock` (Kotlin 2.1.20+) and `kotlinx.datetime.Clock` (deprecated since kotlinx-datetime 0.7). For tests
  in virtual time a host passes `dispatcher = StandardTestDispatcher(scheduler)` and
  `clock = KnotengruenClock { start + scheduler.currentTime }` (`runtime-embed-testing`: `virtualTime(scheduler, start)`, R-EMBED-22), so
  `delay`-based timers and wall time move together.
- **R-EMBED-20** Typed node configuration and JSON conversion (`core-model`): `NodeConfig.decode(deserializer,
  json = NodeConfig.defaultJson)` / reified `decode<T>(json)` decode `raw` (credentials excluded, as Node-RED passes
  `config` and `this.credentials` apart), `decodeCredentials` the credentials; `defaultJson` is `Json {
  ignoreUnknownKeys = true; isLenient = true }`. Failures throw `NodeConfigException(nodeId, nodeType)`, an
  `IllegalArgumentException` whose message names the node and the property (missing names, JSON path or unknown
  key) but no value and that has no cause (kotlinx-serialization quotes the input; credentials and `${ENV}` values
  may be secret). `KgValue.toJsonElement()` maps like `JSON.stringify` (undefined properties left out, undefined in
  arrays and NaN/±Infinity → `null`, buffer → `{"type":"Buffer","data":[…]}`, date → ISO string, opaque → `{}`,
  numbers with `JSON.stringify`'s text; top-level undefined → `JsonNull`), `JsonElement.toKgValue()` is `JSON.parse`
  (`KgJson.fromJsonElement`). `core-model` exposes `kotlinx-serialization-json` as an API dependency.
- **R-EMBED-21** No kotlinx-datetime: the artifacts work next to any kotlinx-datetime version (0.7 moved
  `Instant`/`Clock` to `kotlin.time`). Local time uses `core-model`'s `KnotengruenTimeZone` (`of(id)` — IANA ids,
  `UTC`/`GMT`/`Z`, fixed offsets as `java.time.ZoneId.of` accepts them, `IllegalArgumentException` otherwise —,
  `UTC`, `systemDefault()`, `offsetMillisAt(epochMillis)`; equal by id) on `java.time` (Android/JVM), JS `Date` for
  the process zone and `Intl` for named zones (Node.js); the JS date helpers (`jsDateFields`, `jsDateMillis`,
  `jsLocalMillis`, `jsUtcFromLocal`, `formatJsDateString`) and `InjectNode.type(timeZone)`, `ExtraNodes(timeZone)`,
  `KnotengruenRuntime(timeZone)` take it. DST behaviour is unchanged (cron DST cases, JS date zone tests, datetime
  switch ranges on all platforms).
- **R-EMBED-22** Test support for hosts: the published module `runtime-embed-testing` (jvm, android, js;
  `api` on `runtime-embed` and `kotlinx-coroutines-test` only, so it adds no other library to a test classpath) with
  `TestCoroutineScheduler.asKnotengruenClock(startMillis)`, `KnotengruenConfig.virtualTime(scheduler, startMillis)`
  (StandardTestDispatcher + clock), `TestCoroutineScheduler.runAtCurrentTime { }` (runs a call with `runCurrent()`
  only; `IllegalStateException` if it still waits afterwards; rethrows the call's exception) and `TestNodes` (node type
  `test`, set `knotengruen-testing/test`: `send(id, msg)` from the running node on the runtime dispatcher,
  `IllegalStateException` without one; `messages(id)`, `awaitMessages(id, count)`, `clear()`; records across deploys).
  docs/user/embedding.md §1b documents the `runTest` drain pitfall (close the runtime in a `finally`). The conformance
  testkit stays unpublished.

## Acceptance criteria
- [ ] `./gradlew :runtime-embed:check :runtime-embed:koverVerify` green (jvm, android host, js node; ≥ 80 % line coverage).
- [ ] `KnotengruenTest`, `KnotengruenFlowStateTest` (R-EMBED-16), `KnotengruenStorageTest`, `KnotengruenClearContextTest`, `MultiRuntimeTest`, `FileFlowStorageTest` (ported localfilesystem storage index_spec/util_spec flow + credential cases), jvm `HostDispatcherTest` green.
- [ ] `StorageFixtures` (from `tools/reference/flow-storage-fixtures.js`) match byte-for-byte.
- [ ] core-runtime `EmbedSupportTest` (retained `runtime-deploy` also when not started, `LogEntry.sourceMsg`).
- [ ] KDoc on all public API; runtime-embed README and docs/user/embedding.md describe lifecycle, threading, storage, multi-runtime, advanced API.
- [ ] Android consumer `samples/android-compat-consumer/verify.sh` and Node.js consumer test stay green (android / nodejs-packages specs).

## Scenarios
```gherkin
Feature: Embedding API

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  @acceptance
  Scenario: Deployed flows run after start and their debug output is observable
    Given the host collects debugMessages
    And flows "inject (payload 'hello', once) -> debug (to sidebar)"
    When the host calls setFlows and then start
    Then debugMessages receives an object whose "msg" is "hello"
    And state is STARTED

  @acceptance
  Scenario: setFlows returns Node-RED's revision and getFlows hides credentials
    Given flows containing a node with a "credentials" object
    When the host calls setFlows
    Then the returned revision is the SHA-256 hex of the flow JSON as Node-RED computes it
    And getFlows returns that revision and the flows without the "credentials" object

  @acceptance
  Scenario: Flows with unknown node types are rejected and running flows keep running
    Given flows "host in 'in' -> host out 'out'" are deployed and the runtime is started
    And the runtime has a FileFlowStorage in a temporary directory
    When the host calls setFlows with flows using node types "mqtt in" and "exec"
    Then it fails with MissingTypesException listing "mqtt in" and "exec"
    And events receives MissingTypes ["mqtt in", "exec"]
    And sending on channel "in" still reaches channel "out"
    And the stored flows are unchanged

  @acceptance
  Scenario: A restarted host runs the flows and credentials it stored
    Given the runtime has a FileFlowStorage in a temporary directory
    And the host deployed flows with a node holding credentials and closed the runtime
    When a new runtime with the same storage directory is started without setFlows
    Then the stored flows run with their credentials
    And "flows.json" and "flows_cred.json" exist and the credentials file is plain JSON

  @acceptance
  Scenario: reload deploys what the storage holds
    Given the runtime has a FileFlowStorage and is started with flows A
    When another process writes flows B into the storage and the host calls reload
    Then flows B run and getFlows returns their revision
    And reload on a runtime without storage fails with IllegalStateException mentioning "FlowStorage"

  @acceptance
  Scenario: A redeploy emits lifecycle events in order
    Given flows are deployed and the runtime is started
    And the host collects events
    When the host calls setFlows with changed flows as a "nodes" deploy
    Then events receives FlowsStopped, FlowsStarted and Deployed with the new revision, in this order

  @acceptance
  Scenario: Lifecycle calls are idempotent and closed runtimes reject calls
    When the host calls start twice, stop twice and start again
    Then events receives FlowsStarted, FlowsStopped, FlowsStarted
    When the host calls close twice
    Then state is CLOSED
    And start, setFlows, getFlows, reload and advanced.withRuntime fail with IllegalStateException

  @acceptance
  Scenario: Errors that no catch node handles are reported to the host
    Given a host node type "fail" that calls done with the error "boom"
    And flows "host in 'in' -> fail" without a catch node
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then uncaughtErrors receives an error for the fail node with message "boom" and the sent msg
    And logs(ERROR) receives a record for the fail node

  @acceptance
  Scenario: Log records are filtered by level
    Given a logger registered for level WARN
    When a node logs at INFO, WARN and ERROR
    Then the logger receives the WARN and ERROR records only
    And logs(INFO) receives all three

  @acceptance
  Scenario: Two runtimes in one process stay isolated
    Given two Knotengruen runtimes with identical flows, node ids, link names and channel names
    And each has its own HostNodes, FileFlowStorage directory and userDir with localfilesystem context
    When the host sends different payloads on channel "in" of each runtime
    Then each runtime's channel "out" receives only its own payload
    And each runtime's statuses, debugMessages and logs carry only its own events
    And context and storage files are written only to each runtime's own directories

  @acceptance
  Scenario: The editor path stores flows with missing types without starting them
    Given the runtime has a FileFlowStorage
    When the host calls advanced.setFlowsAllowingMissingTypes with flows using an unknown type
    Then the flows are stored, a Deployed and a MissingTypes event are emitted
    And no node of those flows runs
    And a later reload of the stored flows fails with MissingTypesException

  @acceptance
  Scenario: An interrupted close still closes the runtime
    Given flows with a node that has a repeating timer and an onClose that never finishes
    And the runtime is started
    When the host starts close and cancels it while the node is closing
    Then state becomes CLOSED within the node close timeout
    And the node's timer does not fire any more

  @acceptance
  Scenario: A close that fails still closes the runtime
    Given the runtime is started and stopping the flows throws an exception
    When the host calls close
    Then close fails with that exception
    And state is CLOSED and start fails with IllegalStateException

  @acceptance
  Scenario: Flows deployed after a failed start run without another start
    Given the runtime has a FileFlowStorage whose stored flows use the unknown type "mqtt in"
    When the host calls start
    Then it fails with MissingTypesException and state is not STARTED
    When the host calls setFlows with valid flows "inject (once) -> host out 'out'"
    Then state is STARTED and channel "out" receives the injected message
    # implemented as: KnotengruenLifecycleTest `flows deployed after a start failed with missing types run without
    # another start` (in-memory FlowStorage, debug output instead of host out)

  @acceptance
  Scenario: A throwing logger does not break the runtime
    Given a logger that throws for every record
    And flows "host in 'in' -> a node that reports the error 'boom'"
    And the runtime is started
    When the host sends a message on channel "in"
    Then uncaughtErrors receives the error "boom"
    And logs(WARN) receives one record saying the logger failed
    And stop and close succeed
    # implemented as: KnotengruenLifecycleTest `a throwing logger does not break nodes, timers or the lifecycle`
    # (inject -> uppercase "empty payload" instead of host in -> "boom")

  @acceptance
  Scenario: setFlows credentials replace those of the named nodes only
    Given flows with nodes "a" and "b" deployed with credentials a={token:"a1"} and b={token:"b1"}
    When the host calls setFlows with the same flows and credentials {"a": {"token": "a2"}}
    Then node "a" has credentials {token:"a2"} and node "b" keeps {token:"b1"}
    When the host calls setFlows with flows without node "b"
    Then the credentials of "b" are removed

  @acceptance
  Scenario: The host stops the flows and a restarted runtime keeps them stopped
    Given the runtime has a FileFlowStorage in a temporary directory
    And flows "host in 'in' -> host out 'out'"
    And the runtime is started
    When the host calls stopFlows
    Then flowState is STOPPED and state is STARTED
    And sending on channel "in" returns 0
    When the host closes the runtime
    And a new runtime with the same storage directory is started without setFlows
    Then flowState is STOPPED and state is STARTED
    When the host calls startFlows
    Then flowState is STARTED and state is STARTED
    And sending {"payload": 1} on channel "in" delivers a message with payload 1 to channel "out"

  @acceptance
  Scenario: A host test moves wall time and timers together in virtual time
    Given the runtime runs on a StandardTestDispatcher with a clock bound to its scheduler
    And the local time is 2024-03-12T10:30:00
    # inject (every hour, payload Date.now()) -> datetime_switch [T08:00..T12:00; otherwise] -> host out 'day', 'night'
    And the flows: (JSON)
    And the runtime is started
    When 10800 seconds pass
    Then channel "day" receives payloads 1710243000000
    And channel "night" receives payloads 1710246600000 and 1710250200000

  Scenario: Any host dispatcher is confined to one flow at a time
    # covered by: HostDispatcherTest `a multi-threaded host dispatcher is confined to one flow at a time` (jvm); KnotengruenTest `the API can be used from any dispatcher with the default runtime dispatcher`

  Scenario: A CPU-busy runtime does not stall another runtime on JVM/Android
    # covered by: MultiRuntimeTest `a CPU-busy flow in one runtime does not stall another runtime where threads exist`

  Scenario: FileFlowStorage is byte-compatible with Node-RED's localfilesystem storage
    # covered by: FileFlowStorageTest `files are byte-identical to Node-RED's localfilesystem storage` and the ported `should ...` cases; KnotengruenStorageTest `FileFlowStorage follows the flowFilePretty runtime setting`

  Scenario: Credentials are saved only when they changed
    # covered by: KnotengruenStorageTest `credentials are only saved when they changed`

  Scenario: Settings helpers fill the runtime settings
    # covered by: KnotengruenTest `settings helpers fill the runtime settings`

  Scenario: A node decodes its configuration into a typed class
    # covered by: core-model NodeConfigDecodeTest (editor fields ignored, string numbers, credentials apart, failures without values)

  Scenario: Values convert to and from kotlinx-serialization JSON like JSON.stringify and JSON.parse
    # covered by: core-model KgJsonElementTest

  Scenario: Runtime internals need an explicit opt-in
    # covered by: the compiler (`@RequiresOptIn(level = ERROR)` on `KnotengruenRuntime` internals); admin-embed and testkit opt in per file
```

## Out of scope / deferred
- HTTP admin API / editor in production hosts (D15) — admin spec.
- Encrypted credentials (`credentialSecret`) — D19.
- `fsync` of flow files (kotlinx-io has none) and `flows_<hostname>.json` default name — COMPATIBILITY row.
- Kotlin packages live under `io.github.valtechmobility.knotengruen` (D55).
- Release pipeline / publishing — DECISIONS "Deferred: Git remote / CI".

## Divergences
- docs/reference/compatibility.md §3 "Embedding API (not part of Node-RED)" (missing types rejected, clearing all context, flow
  storage optional, `FileFlowStorage` writes).
- docs/reference/compatibility.md §3 "Admin API / editor": *Editor deploy with unknown node types* (store-and-wait vs later
  `start()`/`reload()`).
- docs/reference/compatibility.md §3 "Embedding API": *Flow run state without persistence* (storages without
  `saveRuntimeFlowState`).
- docs/reference/compatibility.md §3 "Android host": *Threads*, *Relative userDir / FileFlowStorage directory*.
- docs/reference/compatibility.md §1 "Several runtimes per process".

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `storage/localfilesystem/index_spec.js` / `util_spec.js` (`FileFlowStorage`): flow and credential cases ported;
  skipped: `userDir` defaults and the `flows_<hostname>.json` file name (the host passes the directory and file name),
  fsync (kotlinx-io has none), the concurrent-write case (a mutex serialises writes) and win32 UNC paths.
