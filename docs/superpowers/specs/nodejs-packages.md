# Node.js packages, CLI and TypeScript declarations
- **Modules:** `host-node-runtime` (`host-node-admin` is parked, see Scope); build convention `knotengruen.js-package`; `samples/node-consumer`
- **Decisions:** D15, D18, D19, D21, D22, D23, D31, D55, D61, D33, D36, D39

## Scope
One npm package built from the Kotlin/JS build and packed locally (`npm pack`, no publishing). The Node.js
admin (module `host-node-admin`, npm `knotengruen-admin`, CLI `knotengruen`, `startAdmin`) is not part of the
repository for now (D59) (admin modules are jvm +
android only, on Ktor 2.1.3); requirements and scenarios marked "parked" below describe it and are not verified here:
- **`knotengruen-runtime`**: `@JsExport` facade over `runtime-embed` with all node modules and `host in`/`host out` —
  `createRuntime(options)`, Promise lifecycle, flows, events, host channels, optional file storage; `.d.ts` included.
- **`knotengruen-admin`** (parked): `startAdmin(runtime, options)` serving the stock editor (`admin-embed`) from the
  npm editor packages, plus the CLI `knotengruen`.
- The out-of-tree consumer test (`samples/node-consumer`) that installs the tarball into a temp project.
- Not here: admin behaviour itself (`admin.md`), embedding semantics shared with Kotlin (`embedding-api.md`).

## Requirements
- **R-NODEJS-1** `knotengruen-runtime` declares no npm dependencies (D15, D61);
  `knotengruen-admin` (parked) declares exactly `knotengruen-runtime` (same version, exact), `@node-red/editor-client@5.0.8`
  and `@node-red/nodes@5.0.8`.
- **R-NODEJS-2** The package carries `"license": "Apache-2.0"` and ship `LICENSE` and `NOTICE` (D22); they ship
  unminified (D33) and require Node.js ≥ 18 (D31).
- **R-NODEJS-3** `createRuntime(options)` accepts Node-RED `settings.js` entries (`userDir`, `flowFile`,
  `flowFilePretty`, `contextStorage`, `functionGlobalContext`, …) plus `fileStorage`, `env` (default `process.env`,
  an object or `false`), `logLevel` (default `info`) and `hostChannelBuffer` (default 64); invalid options throw an
  `Error` with code `INVALID_ARGUMENT`.
- **R-NODEJS-4** Lifecycle and flows are Promise-based: `start()`, `stop()`, `close()`, `setFlows(flows, credentials?,
  type?)` → revision, `getFlows()` → `{flows, rev}`, `reload()`; `state` is `created | started | stopped | closed`;
  every call after `close()` rejects with `INVALID_STATE`.
- **R-NODEJS-5** Flows with unknown node types are rejected with code `MISSING_TYPES` (listing `types`), nothing is
  deployed or stored and a `runtime` `missing-types` event is emitted (D21).
- **R-NODEJS-6** Events `status`, `debug`, `log`, `uncaughtError`, `runtime` (`flows-started`, `flows-stopped`,
  `deployed`, `missing-types`) are delivered asynchronously to listeners registered with `on` (returns a remover) /
  `off`; a throwing listener is reported with `console.error` and does not affect the runtime. No console output
  otherwise; `settings.logging` is ignored.
- **R-NODEJS-7** `channel(name).send(msg)` delivers to `host in` nodes and resolves with the number of receivers;
  `channel(name).on("message", cb)` receives what `host out` nodes send. Plain objects/arrays are copied in both
  directions; `Buffer`/`Uint8Array` and `Date` are converted; class instances and functions pass by reference; cyclic
  objects are rejected with `INVALID_ARGUMENT`.
- **R-NODEJS-8** With `fileStorage: true` flows and (unencrypted, D19) credentials are stored in
  `<userDir>/<flowFile>` (default `flows.json`) in Node-RED's format; `flowFilePretty` defaults to `false` (D23); a new
  runtime on the same `userDir` starts the stored flows.
- **R-NODEJS-9** (parked) `startAdmin(runtime, {port, host, adminRoot, logsToDebugSidebar, editorClientDir, nodesDir, userDir})`
  → `AdminServer {host, port, url, stop()}`; defaults `port` 1880 (0 = free port), `host` `127.0.0.1`, `adminRoot`
  `/` (normalised); editor directories are resolved with `require.resolve`; a missing editor package is reported;
  `stop()` is idempotent and leaves the flows running.
- **R-NODEJS-10** (parked) `startAdmin` accepts only runtimes created by the same `knotengruen-runtime` copy (one copy of the
  runtime classes is loaded; the admin package requires runtime files from `knotengruen-runtime/lib/…`); anything
  else rejects with `INVALID_ARGUMENT`.
- **R-NODEJS-11** (parked) With `userDir`, editor user settings persist in `<userDir>/.config.users.json` /
  `.config.runtime.json` (`FileAdminSettingsStore`); without it they are kept in memory.
- **R-NODEJS-12** (parked) CLI `knotengruen [-p PORT] [-H HOST] [-u DIR] [-v] [--no-editor] [FLOWFILE]`: userDir
  `~/.knotengruen`, flows in `<userDir>/<FLOWFILE>` (default `flows.json`, pretty-printed), editor settings in the
  userDir, editor at `http://127.0.0.1:1880/`, logs on the console, stops cleanly on SIGINT/SIGTERM; exits if stored
  flows use unknown types.
- **R-NODEJS-13** The TypeScript declarations type-check with `tsc` for a consumer, give typed `on(...)` overloads for
  the event names and expose no Ktor internals (`io.ktor…initHook` namespaces); the admin `.d.ts` re-exports the
  runtime declarations.
- **R-NODEJS-14** JS-implemented node types are not supported (custom node types are Kotlin-only, D17b); the package
  offers no `RED.init`/`RED.nodes`/`RED.util` objects.
- **R-NODEJS-15** (parked) `startAdmin` options `allowedHosts` (string array, extra `Host` names without port — entries with a port are rejected —, `"*"` = any; D41)
  and `apiMaxLength` (bytes or a size string like `"5mb"`, units kb–pb with 1 kb = 1024, default `5mb`) are passed to
  the admin server; invalid values reject with `INVALID_ARGUMENT`. `apiMaxLength` follows Node-RED:
  `apiMaxLength || '5mb'` then `bytes.parse` (decimals, case-insensitive units, `parseInt` for strings without a
  unit, partial bytes dropped); values `bytes.parse` rejects fail startup like Node-RED; limits below one byte
  (negative, `"0"`, 0.5) are rejected (Node-RED would answer every request body with `413`). The CLI accepts `--allowed-host NAME` (repeatable)
  and `--api-max-length SIZE`.
- **R-NODEJS-16** Flow run state: the runtime facade has `flowState` (`"start"`/`"stop"`) and
  `stopFlows()`/`startFlows()` (Promises; R-EMBED-16, persisted in `<userDir>/.config.runtime.json` with
  `fileStorage`); the `createRuntime` option `runtimeState` (Node-RED setting) enables the editor's "Stop/Start flows" (R-ADMIN-21);
  parked: the `startAdmin` option `runtimeState: {enabled?, ui?}` (booleans, else `INVALID_ARGUMENT`; overrides the
  runtime's) and the CLI flag `--runtime-state`.
- **R-NODEJS-17** `createRuntime` options `filterStateInContext` and `counterStateInContext` (booleans,
  default false, else `INVALID_ARGUMENT`) switch on R-EMBED-17. Parked: the CLI flags `--filter-state-in-context` and
  `--counter-state-in-context` set them and nothing else: the CLI keeps Node-RED's default `memory` context
  store without a `contextStorage` setting, which deletes node context when a node stops, so the state is lost on
  restarts and deploys unless R-NODEJS-19 is used.
- **R-NODEJS-19** (parked) CLI option `--context-store memory|localfilesystem` (anything else exits with 1 and the
  usage text) sets `createRuntime({contextStorage: {default: {module: <value>}}})` — Node-RED's `contextStorage`
  semantics for the default store; the CLI has no settings file (`-s`), so a flag stands in for it. Without the option
  nothing changes (memory store). `localfilesystem` writes `<userDir>/context` (R-CTX-5); the CLI's shutdown
  (`runtime.close()`) flushes it. Named/custom stores and store options need the `createRuntime` API.
- **R-NODEJS-18** `createRuntime` option `httpUrlExpander: (url, msg) => string | Promise<string>`
  (a function, else `INVALID_ARGUMENT`) is the http request URL expander of R-NETWORK-15: called with the node's
  configured URL and a plain-object copy of the message; a throw, a rejection or a non-string result becomes the
  node error (the reason's message, or `httpUrlExpander must return a string`). Not offered by the CLI (a function
  cannot be a command-line flag).
- **R-NODEJS-19** `createRuntime` option `clock: () => number` (a function, else `INVALID_ARGUMENT`) is
  the runtime's wall clock of R-EMBED-19 (`Date.now()` of the flows: typed input `date`, crontab, debug timestamps,
  `datetime_switch`, `throttle`, cookie expiry, log timestamps); it must return a finite number synchronously (else
  the reading node fails with `clock must return a finite number`; log timestamps fall back to the system clock). Not offered by the CLI.

## Acceptance criteria
- [x] Kotlin/JS tests: `KnotengruenRuntimeFacadeTest`, `JsValuesTest` (host-node-runtime); `StartAdminTest` was in
      `host-node-admin` (parked).
- [x] `./gradlew :host-node-runtime:consumerTest` (part of `:host-node-runtime:check`): installs the tarball
      into a temp project, runs `samples/node-consumer/consumer.test.js` (node:test) and type-checks
      `consumer-types.ts` against the `.d.ts`.
- [x] Gate `./gradlew :host-node-runtime:check` green (no Kover: JS-only module).
- [x] Manual E2E (Playwright, stock editor via the installed CLI): deploy, inject → debug sidebar, edit + redeploy
      (with the earlier CLI, which is not part of the repository now).
- [x] Divergences in docs/reference/compatibility.md §3 "Node.js package".
- Not part of the Cucumber suite: acceptance tests are JVM-only (D39); these packages stay covered by jsTests and the
  consumer test.

## Scenarios
```gherkin
Feature: knotengruen-runtime in a Node.js application

  Scenario: The installed runtime package has no dependencies
    Given the packed knotengruen-runtime tarball installed into an empty project
    Then its package.json "dependencies" are empty
    And the package contains LICENSE and NOTICE and declares "Apache-2.0"
    # covered by: samples/node-consumer consumer.test.js "the installed package has no dependencies"

  Scenario: inject -> host out reaches a channel listener
    Given a runtime created with createRuntime({})
    And a listener on channel "out"
    When flows inject -> host out (channel "out") are set and the runtime is started
    Then the listener receives the injected payload
    # covered by: consumer.test.js "inject -> host out"; KnotengruenRuntimeFacadeTest.injectToHostOutReachesChannelListeners

  Scenario: host in -> switch -> host out
    Given running flows host in ("in") -> switch -> host out ("out")
    When the app sends {payload: 5} to channel "in"
    Then send resolves with 1
    And channel "out" receives the message the switch rule routes
    # covered by: consumer.test.js "host in -> switch -> host out"; KnotengruenRuntimeFacadeTest.hostInThroughSwitchToHostOut

  Scenario: Flows with unknown node types are rejected
    Given a started runtime with running flows
    When setFlows is called with a node of type "not-installed"
    Then the Promise rejects with code "MISSING_TYPES" and types ["not-installed"]
    And a "runtime" event "missing-types" is emitted
    And the previous flows keep running
    # covered by: consumer.test.js "flows with unknown node types are rejected"; KnotengruenRuntimeFacadeTest.missingTypesRejectAndEmitRuntimeEvent

  Scenario: A closed runtime rejects every call
    Given a runtime that was closed
    When start, setFlows or channel(...).send is called
    Then the call rejects with code "INVALID_STATE"
    # covered by: KnotengruenRuntimeFacadeTest.closedRuntimeRejectsCalls

  Scenario: Flows survive a new runtime with file storage
    Given a runtime with {userDir, fileStorage: true} that deployed flows
    When it is closed and a new runtime on the same userDir is started
    Then the stored flows run again
    # covered by: KnotengruenRuntimeFacadeTest.fileStorageKeepsFlowsAcrossRuntimes

  Scenario: Cyclic messages are rejected at the host boundary
    When the app sends an object that references itself
    Then send rejects with code "INVALID_ARGUMENT"
    # covered by: JsValuesTest.cyclicObjectsAreRejected

Feature: knotengruen-admin and the CLI (parked)

  Scenario: The editor deploys flows on a runtime from knotengruen-runtime
    Given a runtime from require("knotengruen-runtime") and startAdmin(runtime, {port: 0})
    When flows are posted to "<url>flows"
    Then the runtime runs them
    # covered by: admin.test.js "editor deploy runs flows on a runtime from knotengruen-runtime"; StartAdminTest.editorDeployRunsFlowsOnTheRuntime

  Scenario: startAdmin rejects objects that are not runtimes
    When startAdmin is called with a plain object
    Then it rejects with code "INVALID_ARGUMENT"
    # covered by: admin.test.js "startAdmin rejects objects that are not runtimes"; StartAdminTest.invalidArgumentsReject

  Scenario: Editor user settings are kept in the userDir
    Given startAdmin with {userDir}
    When the editor saves user settings and the admin is restarted with the same userDir
    Then the settings are returned again from "<userDir>/.config.users.json"
    # covered by: StartAdminTest.editorUserSettingsAreKeptInTheUserDir

  Scenario: The CLI serves the editor and stops on SIGINT
    Given "knotengruen -p <port> -u <dir>" is started
    Then the editor answers on http://127.0.0.1:<port>/
    And editor settings are written to "<dir>/.config.users.json"
    When the process receives SIGINT
    Then it exits with code 0
    # covered by: admin.test.js "knotengruen CLI serves the editor, keeps editor settings in the userDir and stops on SIGINT"

  Scenario: The CLI with a persistent context store keeps context across restarts
    Given a flow that reads flow and global context, sets both and counts in node context (--counter-state-in-context)
    When "knotengruen --no-editor --context-store localfilesystem -u <dir>" is run twice
    Then the first run logs count 1 with flow and global context unset and the second run count 2 with both set
    And "<dir>/context" exists
    When the same flow is run twice with the default store or "--context-store memory"
    Then both runs log count 1 with flow and global context unset and no "<dir>/context" directory exists
    And "--context-store redis" exits with code 1
    # covered by: admin.test.js "knotengruen CLI --context-store localfilesystem keeps node, flow and global context across restarts", "... without --context-store (and with --context-store memory) loses context on restart", "... rejects an unknown --context-store"

  Scenario: The type declarations are usable from TypeScript
    Given consumer-types.ts using createRuntime and on("status", …)
    When tsc checks it against the installed packages
    Then there are no type errors
    And the declarations contain no Ktor internal namespaces
    # covered by: :host-node-runtime:consumerTest (tsc); consumer.test.js "the type declarations expose no Ktor internals"
```

## Out of scope / deferred
- Publishing to npm / a registry and release versioning from git tags (DECISIONS "Deferred": Git remote / CI;
  PROGRESS "release pipeline").
- JS-implemented nodes, `RED.init(server, settings)`, `httpNodeRoot`, `adminAuth`, `https`, settings files, CLI
  `-s`/`-D`/`--title`/`--safe` (COMPATIBILITY §2 and §3 "Node.js package").
- Native targets (DECISIONS "Deferred").

## Divergences
See docs/reference/compatibility.md §2 row *Node.js package `knotengruen-runtime`* and §3 "Node.js package `knotengruen-runtime`
(vs. embedding `require("node-red")`)" (entry point, userDir/flow file, logging, function-valued settings, host
boundary, editor options, dependencies, package versions, CLI); §1 "Supported scope" (shared event loop for several
runtimes); §3 "Nodes" (http request on Node.js GET-with-body).
