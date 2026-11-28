# Admin API, admin wiring and the stock editor
- **Modules:** `admin-api`, `admin-embed`
- **Decisions:** D11, D15, D19, D21,
  D36, D37

## Scope
Serving the **unmodified Node-RED 5.0.8 editor** (`@node-red/editor-client` + node HTML/locales from `@node-red/nodes`)
and the Node-RED Admin HTTP API + `/comms` websocket from Kotlin (Ktor 2.1.3 CIO server; jvm + android only,
Ktor 2.1.3 has no js server; `adminModule` works in a host's Ktor 2.1.3 application and installs Ktor's
`IgnoreTrailingSlash` plugin application-wide; responses to requests offering an upgrade that is not performed, e.g.
`Upgrade: h2c`, carry `Connection: close` because Ktor 2.1.3's CIO server would not answer further requests on that
connection).
- `admin-api`: HTTP/WS layer against its own `AdminRuntime` interface (D11); editor page/theme, `/settings`,
  `/flows` (v1/v2, rev check, deployment types), `/flow` CRUD, `/nodes` (list, HTML, messages), `/locales`, `/icons`,
  `/plugins`, `/library` (empty), `/context` (Context Data sidebar), `/flows/state` (stop/start flows), `/auth/login` (no auth), debug pop-out view, node
  admin routes
  (`NodeType.adminRoutes`), credentials masking, `CommsHub` (batching, retained topics, heartbeat), `AssetSource`.
- `admin-embed`: `KnotengruenAdmin(knotengruen, KnotengruenAdminConfig)` implements `AdminRuntime` on a real `Knotengruen`
  (runtime events, store-and-wait deploys, credentials, log forwarding, settings stores incl. `FileAdminSettingsStore`).
- Not here: the Node.js admin package and CLI (parked, not part of the repository for now; `nodejs-packages.md`), the
  Android demo app (`android.md`), the runtime engine itself (`runtime-core.md`, `embedding-api.md`).

## Requirements
- **R-ADMIN-1** The stock Node-RED 5.0.8 editor loads against the admin server without console errors and without
  any modification of the editor packages.
- **R-ADMIN-2** Every endpoint the editor calls on load and deploy answers like Node-RED 5.0.8 (same status, headers
  that matter, JSON shape), as recorded from the reference runtime; generated ids/revisions/cache busters may differ.
- **R-ADMIN-3** The palette offers exactly the `@node-red/nodes` sets of the node types registered in the runtime, the
  host bridge set (`host in`/`host out`, when `HostNodes` are registered) and configured `extraNodeSets`; deferred
  node types never appear.
- **R-ADMIN-4** Third-party node sets (`extraNodeSets`, host bridge) are served like Node-RED serves npm node modules:
  `/nodes` list and HTML, `/nodes/:module[/:set[/messages]]`, `/locales/<setId>`; their i18n namespace is the set id.
- **R-ADMIN-5** `POST /flows` deploys onto the runtime with Node-RED's deployment types (`full`, `nodes`, `flows`,
  `reload`) and revision check (`409 version_mismatch` on stale rev); `reload` restarts from flow storage, or redeploys
  the current flows when there is no storage.
- **R-ADMIN-6** An editor deploy that uses unknown node types behaves like Node-RED: flows are stored, running flows
  stop, the runtime waits for the types (missing-types notification) — the editor path keeps Node-RED's store-and-wait
  (D21); the plain embedding API still rejects such flows.
- **R-ADMIN-7** Runtime events reach the editor over `/comms` like Node-RED: `runtime-state` (with `deploy: true` for
  deploys), retained `runtime-deploy {revision}`, node status, debug messages, notifications; retained messages are
  replayed when the admin starts after the flows, but not statuses of removed nodes.
- **R-ADMIN-8** Node admin routes (inject button, debug toggle) and every admin call run on the runtime dispatcher
  (`withRuntime`), never concurrently with flow execution (D8).
- **R-ADMIN-9** Credentials: deploys with `credentials` blocks store them in the runtime credential store / flow
  storage (plain, D19); `GET /credentials/:type/:id` and `/flows` never return password values (`has_<name>` /
  `__PWRD__` like Node-RED).
- **R-ADMIN-10** Runtime WARN/ERROR log records appear in the debug sidebar like Node-RED's debug node does, while the
  `node-red/debug` type is registered and `logsToDebugSidebar` is on (default).
- **R-ADMIN-11** Editor user settings and the update-notification answer (`telemetryEnabled`) are kept in an
  `AdminSettingsStore`; `FileAdminSettingsStore(userDir)` reads/writes Node-RED's `<userDir>/.config.users.json`
  (anonymous user key `_`) and `.config.runtime.json` in Node-RED's format (4-space JSON, backup + temp file + rename,
  empty file restored from backup, invalid file → `{}`) and keeps other users' and runtime keys. The admin never
  sends telemetry.
- **R-ADMIN-12** Features not implemented respond with a clear error, never silently: palette management and library
  save → `400` with `unsupported: <feature>`; context inspection only when the runtime cannot provide it (an
  `AdminRuntime` without context support, a custom `ContextProvider`); palette manager, diagnostics and projects are
  disabled in `/settings`.
- **R-ADMIN-13** `adminRoot` (`httpAdminRoot`) prefixes the editor and every Admin API route. A `GET` of the editor
  root without its trailing slash answers `301` like editor-api `ui.ensureSlash` (query kept), with a relative
  `Location` (`./<last segment>/`) so it also resolves behind a reverse proxy with another public path prefix.
- **R-ADMIN-14** Editor and node assets come from an `AssetSource` (`DirectoryAssetSource` in common code; hosts may
  supply others, e.g. APK assets); request paths are validated (no traversal); missing assets give `404`.
- **R-ADMIN-15** `KnotengruenAdmin.start(port, host)` and `AdminServer.start(port, host)` / `stop()`; default bind
  `127.0.0.1` for both; no authentication (no `adminAuth`) — hosts bind to trusted
  interfaces only. Several admins in one process need separate ports (D36). The admin server writes no startup banner
  to the console.
- **R-ADMIN-16** Size limits: request bodies larger than `apiMaxLength` (default 5 MB =
  5 242 880 bytes, Node-RED `apiMaxLength`) are rejected with `413` before they are fully read (by `Content-Length`
  or while streaming); `/comms` websocket frames larger than `apiMaxLength` close the connection (Node-RED: ws
  `maxPayload` 100 MB); a `/comms` connection with more than `commsQueueLimit` messages waiting (default
  10 000; a stalled client or a flow publishing faster than the 50-per-50 ms batching) is closed (the editor reconnects and gets the retained messages again) instead of buffering without bound.
- **R-ADMIN-17** A slow request body never blocks other deploys: `POST /flows` reads and parses the
  body before it takes the deploy lock.
- **R-ADMIN-18** Host/Origin validation (D41b): every HTTP and websocket request whose `Host` header names a
  host other than `localhost`, `127.0.0.1`, `[::1]`, the configured bind host (`AdminServer.start(host)` when it is
  not a wildcard address) or an entry of `allowedHosts` is rejected with `403` (DNS rebinding); a request with an
  `Origin` header is rejected with `403` unless it names the same host and port as `Host` or an allowed host
  (cross-site requests and websocket hijacking; the second case covers reverse proxies that rewrite `Host`). `allowedHosts = ["*"]` disables the Host check; a wildcard bind (`0.0.0.0`, `::`) without
  `allowedHosts` disables it too. Node-RED has no such checks.
- **R-ADMIN-19** Third-party node sets (D47): `EditorNodeSet` can carry icons and static editor files.
  `GET /icons/{module}/{icon}` serves the set's icons (and `GET /icons` lists them per module, as Node-RED's
  `getNodeIcons`); declared static files are served at their path with the right content type (e.g. a
  set's `graph.js` → `application/javascript`). Unknown icons keep the existing fallback.
  Icons are per module (a module's icon, else Node-RED's, else the default icon; the first set of a module declaring
  an icon name wins); file paths are relative to the admin root (`resources/<module>/…` for a module's resources);
  the editor's own files and Admin API routes take precedence (a shadowed declared path is logged once as WARN when
  the server starts); the first set declaring a path wins. Static file responses use Express' content types
  (`.js` → `application/javascript`; `text/*`, JavaScript and JSON with `; charset=UTF-8`, as send/mime 1.x). Invalid icon
  names / file paths (`..`, empty segments, `\`, `?`, `#`, `%`) are rejected when the set is created; only declared
  assets are served. Modules bundle the files with the `knotengruen.editor-assets` build convention
  (`src/commonMain/editor/**` → generated `EditorFiles`); third-party files come from their npm tarballs
  (`fromNpm`). The non-core sets' descriptors live in the editor modules (`nodes-host-editor`,
  `nodes-extra-editor`, `nodes-contrib-editor`, D48), on which only `admin-embed` depends; the sets are still offered
  exactly when their node types are registered.
- **R-ADMIN-20** Context Data sidebar (Node-RED `editor-api/lib/admin/context.js`,
  `runtime/lib/api/context.js`): `GET /context/global[/<key>]`, `GET /context/{node|flow}/<id>[/<key>]`,
  `DELETE /context/global/<key>`, `DELETE /context/{node|flow}/<id>/<key>`, with `?store=<name>` and `?keysOnly` (the
  typed input's context key completion). A scope answers per store `{"<store>": {"<key>": {msg, format}}}` (all
  configured stores without `store`), a key `{msg, format}` plus `store` for a non-default store, values encoded like
  the debug sidebar (`util.encodeObject`, default `maxLength` 1000 as upstream, not `debugMaxLength`); in the global
  scope of a non-default store, keys whose value is the `functionGlobalContext` value are hidden. `keysOnly` answers
  `{"<store>": {keys: [{key[, format, length]}][, format]}}`. Node ids resolve like Node-RED: the running node's own
  context, the subflow's flow context for a subflow instance node, `{}` for an id without a running node (e.g. a
  node inside a subflow template); keys are property expressions (`$parent.` reaches the parent flow like upstream).
  An unknown store gives `404 {code:"not_found", message:"Error"}`, a `DELETE` without key `404 not_found`, a failing
  scope listing `400 unexpected_error`; unrouted paths `404`. Reads do not create contexts; a delete writes `undefined`
  like a node would (a persistent store saves it like any change). `GET /settings` reports `context: {default, stores}`
  in Node-RED's `listStores()` order (configuration order, `default` alias omitted). Admin calls run on the runtime
  dispatcher (R-ADMIN-8); no audit records (COMPATIBILITY "Audit log").

- **R-ADMIN-21** Flow run state (`editor-api/lib/admin/index.js` + `flows.js`, `runtime/lib/api/flows.js`
  and `settings.js`): `GET /flows/state` answers the runtime's `{state:"start"|"stop"}` always; `POST /flows/state`
  `{state}` exists only while `runtimeState.enabled` is `true` (otherwise `404`): `"stop"` stops and `"start"` starts
  the flows (persisted, R-EMBED-16) and answers `{state}`, any other value (missing: `""`) `400 invalid_run_state`
  `"Cannot change flows runtime state to '<state>'}"` (sic), an embedded runtime with the setting disabled
  `405 not_allowed`. `GET /settings` reports `runtimeState: {enabled, ui}` (each `true` only if configured exactly
  `true`; no `ui` without `enabled`), which makes the editor offer "Stop flows"/"Start flows" in the Deploy menu. The
  setting is Node-RED's `runtimeState` runtime setting or `KnotengruenAdminConfig.runtimeState`; `knotengruen
  --runtime-state` and `startAdmin({runtimeState})` (parked Node.js admin) set it. Deploys while stopped store the flows without starting
  them; a `reload` keeps them stopped (`runtime-state {state:"stop", deploy:true}`). Responses, `/comms`
  notifications, log lines and `.config.runtime.json` match the reference recording
  (`admin-embed/contract/record-flow-state.js`). `AdminServer`'s list of built-in GET routes (used for R-ADMIN-19's
  shadow warning) must equal the routes Ktor registers (`BuiltInRoutesTest`).

- **R-ADMIN-22** Admin API conformance with Node-RED 5.0.8: for the same userDir content (`flows.json`,
  `flows_cred.json`) and settings, `KnotengruenAdmin` on a real runtime answers the editor's requests like the
  reference — status, `Content-Type` and body of every Admin route (editor files, `/settings`, `/settings/user`,
  `/locales`, `/icons`, `/plugins`, `/nodes` in all `Accept` variants, `/flows` get/deploy types/revisions/errors,
  `/flow`, `/flows/state`, `/credentials`, `/context`, `/library`, node admin routes `/inject`, `/debug`), the
  editor's `/comms` messages per request and the files written to the userDir. JSON answers carry
  `application/json; charset=utf-8`; unrouted requests below `adminRoot` get Express' `404` page `Cannot <METHOD> <path>` (on
  `AdminServer`'s own server; `HEAD`/`OPTIONS` see COMPATIBILITY). Cases live
  in `conformance/admin/**`, recorded from the reference by `tools/reference/admin-golden.js`; the only ignored
  differences are the rules of `conformance/admin/normalisation.json` (each with a reason) and documented divergences
  (`divergence` entries pointing to COMPATIBILITY rows).

## Acceptance criteria
- [x] The recorded reference traffic (editor load, deploy, flow API, credentials, node admin routes, `/comms`) is
      replayed by `AdminConformanceTest` over `conformance/admin/**` against the real runtime (the earlier
      fake-runtime `ContractTest` and its recorder were retired, every exchange is a conformance step).
- [x] `admin-api` unit tests: `AdminServerTest`, `AssetsAndNodeSetsTest`, `CommsHubTest`, `UnitsTest`,
      `EditorNodeSetAssetsTest` (R-ADMIN-19), `ContextRoutesTest` (R-ADMIN-20, port of editor-api `context_spec.js`).
- [x] R-ADMIN-21: admin-api `FlowStateRoutesTest` (port of the editor-api `flows_spec.js` state cases),
      `BuiltInRoutesTest`; admin-embed `FlowStateApiTest` (port of runtime `api/flows_spec.js` "flow run state"),
      `FlowStateContractTest` (4 phases recorded by `admin-embed/contract/record-flow-state.js`); Playwright check of
      the Deploy menu with `:admin-embed:runDevServer` (runtimeState enabled there).
- [x] R-ADMIN-20 in `admin-embed`: `ContextApiTest` (port of runtime `api/context_spec.js`), `ContextContractTest`
      (66 exchanges recorded from the reference by `admin-embed/contract/record-context.js`), `ContextEndpointsTest`
      (store order, persistent delete); core-runtime `ContextInspectorTest`.
- [x] `admin-embed` integration tests over real HTTP/WS on jvm and android host (not on js): `KnotengruenAdminTest`,
      `FileAdminSettingsStoreTest`, `BundledEditorFilesTest` (R-ADMIN-19, `knotengruen.editor-assets` fixture).
- [x] Gate `./gradlew :admin-api:check :admin-api:koverVerify :admin-embed:check :admin-embed:koverVerify` green.
- [x] Manual smoke (Playwright, stock editor, `./gradlew :admin-embed:runDevServer`): deploy inject→change→debug,
      inject button → debug sidebar, edit + "Modified Nodes" redeploy, restart from storage, host nodes in the palette.
- [x] Cucumber-JVM feature files for the `@acceptance` scenarios below (D39, `acceptance-tests` module).
- [x] Divergences listed in docs/reference/compatibility.md "Admin API / editor".
- [x] R-ADMIN-22: conformance-tests `AdminConformanceTest` replays the `conformance/admin` cases on jvm and android host
      (admin is not on js); integration-level line coverage (`coverageByLevel`) ≥ 80 % for admin-api and admin-embed.

## Scenarios
```gherkin
@acceptance
Feature: Editor deploys flows onto an embedded runtime

  Background:
    Given a Knotengruen runtime with the common, function and host node modules
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1

  Scenario: A deploy over the Admin API runs the flows
    Given an editor client connected to "/comms"
    When the client posts an inject -> change -> debug flow to "/flows" with deployment type "full"
    Then the response contains a new revision
    And the runtime reports the deployed flows
    And "/comms" delivers a retained "notification/runtime-deploy" with that revision

  Scenario: The inject button reaches the debug sidebar
    Given the inject -> debug flow is deployed through "/flows"
    When the client posts to "/inject/<inject id>"
    Then "/comms" delivers a "debug" message with the injected payload
    And "/comms" delivers a "status/<node id>" update if the node sets a status

  Scenario: A stale revision is rejected
    Given flows were deployed with revision "r1" and redeployed since
    When the client posts flows with rev "r1" and deployment type "nodes"
    Then the response status is 409 with code "version_mismatch"
    And the running flows are unchanged

  Scenario: Editor deploys with unknown node types are stored and wait
    When the client deploys a flow that contains a node of type "not-installed"
    Then the response status is 200
    And the running flows are stopped
    And "/comms" delivers a "missing-types" runtime notification naming "not-installed"
    And the flow storage contains the deployed flows

  Scenario: Host bridge nodes deployed from the editor reach the host
    Given the host collects channel "out"
    When the client deploys inject -> host out (channel "out") and presses the inject button
    Then the host receives the injected message on channel "out"

  Scenario: Credentials are stored but never returned
    When the client deploys a node with a password credential "s3cret"
    Then "GET /credentials/<type>/<id>" returns "has_password": true and no password value
    And the runtime node sees the credential "s3cret"

  Scenario: Runtime warnings appear in the debug sidebar
    Given a flow whose node logs a warning
    When the warning is logged
    Then "/comms" delivers a "debug" message carrying the log record
    But with logsToDebugSidebar switched off no such message is delivered

  Scenario: Retained notifications are replayed when the admin starts late
    Given flows are running before the admin is started
    When the admin starts and a client connects to "/comms"
    Then the client receives the retained runtime-deploy and node statuses
    But no status of a node that was removed by a later deploy

  Scenario: adminRoot prefixes all routes
    Given the admin is configured with adminRoot "/admin/"
    Then "GET /admin/settings" answers 200
    And "GET /settings" answers 404

  Scenario Outline: Unsupported admin features fail clearly
    When the client sends <request>
    Then the response status is 400 with message starting "unsupported: "

    Examples:
      | request                            |
      | POST /nodes                        |
      | DELETE /nodes/node-red             |
      | POST /library/local/flows/x.json   |

@acceptance
Feature: Editor Context Data sidebar

  Background:
    Given a Knotengruen runtime with the common, function and host node modules
    And contextStorage {"memory": {"module": "memory"}, "file": {"module": "memory"}}
    And a host node type "writer" that writes msg.payload to its node context and to the global context key of its id
    And the flows: host in 'in' -> writer "w"
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the host sends {"payload": 5} on channel "in"
    And the node context of "w" holds 5

  Scenario: The sidebar lists the node context of every store
    When the client sends GET /context/node/w
    Then the response is 200 {"memory": {"v": {"msg": "5", "format": "number"}}, "file": {}}

  Scenario: The sidebar reads one key of a store
    When the client sends GET /context/global/w?store=memory
    Then the response is 200 {"msg": "5", "format": "number"}
    When the client sends GET /context/global/w?store=file
    Then the response is 200 {"msg": "(undefined)", "format": "undefined", "store": "file"}

  Scenario: The sidebar deletes a key
    When the client sends DELETE /context/node/w/v
    Then the response status is 204
    And the node context of "w" is empty
    And "GET /settings" reports the context stores {"default": "memory", "stores": ["memory", "file"]}

  Scenario Outline: Unknown stores and scopes answer like Node-RED
    When the client sends <request>
    Then the response is <status> <body>

    Examples:
      | request                         | status | body                                    |
      | GET /context/global?store=nope  | 404    | {"code":"not_found","message":"Error"}  |
      | GET /context/node/unknown       | 200    | {}                                      |
      | GET /context/flow/unknown       | 200    | {"memory":{},"file":{}}                 |
      | DELETE /context/global/         | 404    | {"code":"not_found","message":"Error"}  |

@acceptance
Feature: Editor stops and starts the flows

  Background:
    Given a Knotengruen runtime with the common, function and host node modules
    And the runtime has a FileFlowStorage in a temporary directory
    And flows "host in 'in' -> host out 'out'"

  Scenario: Stopping the flows from the Deploy menu keeps them deployed
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    When the client sends POST /flows/state with {"state": "stop"}
    Then the response is 200 {"state": "stop"}
    And "/comms" delivers a "runtime-state" notification {"state": "stop"}
    And sending on channel "in" returns 0
    And "GET /flows" still returns the deployed flows
    And "GET /settings" reports "runtimeState" {"enabled": true, "ui": true}

  Scenario: Starting the flows again runs them
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the client sent POST /flows/state with {"state": "stop"}
    When the client sends POST /flows/state with {"state": "start"}
    Then the response is 200 {"state": "start"}
    And sending {"payload": 1} on channel "in" delivers a message with payload 1 to channel "out"

  Scenario: Stopped flows stay stopped after a restart
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the client sent POST /flows/state with {"state": "stop"}
    When the admin and the runtime are restarted on the same storage directory
    Then "GET /flows/state" answers {"state": "stop"}
    And sending on channel "in" returns 0
    And the storage file ".config.runtime.json" is {"runtimeFlowState": "stop"} indented with 4 spaces

  Scenario: A deploy while the flows are stopped stores them without starting them
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the client sent POST /flows/state with {"state": "stop"}
    When the client posts an inject -> change -> debug flow to "/flows" with deployment type "full"
    Then the response contains a new revision
    And the flow storage contains the deployed flows
    And "GET /flows/state" answers {"state": "stop"}

  Scenario: Without runtimeState the flows cannot be stopped from the editor
    Given the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    When the client sends POST /flows/state with {"state": "stop"}
    Then the response status is 404
    And "GET /flows/state" answers {"state": "start"}
    And "GET /settings" reports "runtimeState" {"enabled": false, "ui": false}

@acceptance
Feature: Editor settings persist in the userDir

  Scenario: User settings and the update-notification answer survive an admin restart
    Given a KnotengruenAdmin with a FileAdminSettingsStore in an empty userDir
    When the editor posts user settings with "telemetryEnabled": false to "/settings/user"
    And the admin is stopped and started again with a new FileAdminSettingsStore on the same userDir
    Then "GET /settings" reports "telemetryEnabled": false
    And "GET /settings/user" returns the saved user settings without "telemetryEnabled"
    And "<userDir>/.config.users.json" and "<userDir>/.config.runtime.json" are written like Node-RED

Feature: Recorded editor traffic (contract)

  Scenario: The editor's load and deploy requests answer like Node-RED 5.0.8
    Given the HTTP and /comms traffic recorded from the reference Node-RED
    When it is replayed against the real runtime (conformance/admin)
    Then every response matches the recording after normalisation
    # covered by: conformance-tests AdminConformanceTest over conformance/admin

  Scenario: Asset paths cannot escape the asset root
    When "/vendor/../../etc/passwd" is requested
    Then no file outside the editor package is read
    # covered by: admin-api AssetsAndNodeSetsTest.directoryAssetSourceReadsAndListsButRejectsTraversal

  Scenario: The stock editor works end to end
    Given the dev server with FileFlowStorage
    When a user builds inject -> change -> debug in the browser, deploys, presses inject, edits and redeploys
    Then the debug sidebar shows the new output and the flows survive a server restart
    # covered by: manual Playwright smoke via :admin-embed:runDevServer
```

```gherkin
Feature: Admin server hardening
  # covered by: HardeningTest oversizedBodyIsRejectedWith413, oversizedChunkedBodyIsRejectedWith413,
  # oversizedCommsFrameClosesTheConnection, deployLockIsNotHeldWhileReadingTheBody, foreignHostHeaderIsRejected,
  # allowedHostsExtendTheHostCheck, crossOriginRequestIsRejected, crossSiteWebsocketIsRejected;
  # CommsHubTest slowConnectionIsClosedWhenItsQueueOverflows, fastProducerOverflowsAConnectionThatKeepsUp;
  # KnotengruenAdminTest sizeLimitsAndAllowedHostsReachTheAdminServer

  Scenario: An oversized deploy is rejected
    Given an admin server with the default apiMaxLength
    When a client posts a 6 MB body to /flows
    Then the response status is 413 and the running flows are unchanged

  Scenario: DNS rebinding is blocked
    Given an admin server bound to 127.0.0.1
    When a request arrives with "Host: evil.example:1880"
    Then the response status is 403

  Scenario: A cross-site websocket is blocked
    When a websocket upgrade to /comms arrives with "Origin: http://evil.example"
    Then the response status is 403
```

```gherkin
@acceptance
Feature: single-flow API and editor resources

  Scenario: The single-flow API adds, reads, updates and removes a tab
    Given a KnotengruenAdmin with flows deployed through "/flows"
    When the client adds a tab with POST /flow, renames tab "t1" with PUT /flow/t1 and deletes it with DELETE /flow/t1
    Then each answer is like Node-RED (200, "GET /flow/t1" shows the change, 204, then 404)

  Scenario Outline: Single-flow API errors answer like Node-RED
    Given a KnotengruenAdmin with flows deployed through "/flows"
    When the client sends <request>
    Then the response status is <status> (and the message starts with <message>)

  Scenario Outline: Editor resources are served
    Given a KnotengruenAdmin
    Then "GET <path>" answers 200
```

## Out of scope / deferred
- Palette manager (install/remove), library save, `/diagnostics`, projects, `adminAuth`
  / users / tokens, multiplayer, `https`, `httpAdminMiddleware`, `httpStatic` (COMPATIBILITY "Unsupported features").
- TLS and proxy config nodes in the http request dialog (D12, DECISIONS "Deferred").
- Production Android services do not include `admin-embed` (D14, D15).

## Divergences
See docs/reference/compatibility.md: §2 "Unsupported features" (row *Admin API*), §3 "Admin API / editor" (cache buster,
`/settings`, http request dialog, store-and-wait vs later start/reload, editor user settings, palette, size limits,
Host/Origin validation), §3 "Nodes"
(debug: log records only with an attached admin), §3 "Node.js package" (editor/admin options).
