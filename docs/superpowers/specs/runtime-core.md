# Runtime core (flow engine)
- **Modules:** `core-model` (value model, node API, `MessageProperty`/`KgUtil`), `core-runtime` (engine, subflows, deploys, env, typed inputs, credentials, comms, events, log, i18n), `testkit` (`NodeTestHelper`, `ConformanceRunner`)
- **Decisions:** D4, D8, D9, D10, D26, D36, D37; `docs/project/node-red-runtime-reference.md`

## Scope
The Node-RED 5.0.8 flow engine as seen by flow authors and node implementations: parsing a flow configuration
(tabs, nodes, config nodes, groups, junctions, link wiring, subflows, disabled tabs/nodes), starting/stopping nodes,
message delivery, catch/status/complete routing, full and partial deploys, the environment-variable chain, typed-input
evaluation, credentials, the message value model and property paths, runtime events, the runtime log and i18n.
Context stores are in [context.md](context.md); the host-facing API is in [embedding-api.md](embedding-api.md).

## Requirements
- **R-CORE-1** A flow configuration is parsed like Node-RED 5.0.8 `flows/util.parseConfig`: nodes with `x`/`y` (or
  wires) on a tab are regular nodes, nodes without them are config nodes; unknown `z` creates a stub tab; `d: true`
  nodes and disabled tabs are not started; link out wires are rebuilt from `links`; junctions pass messages through.
- **R-CORE-2** Config nodes start before the nodes that reference them, so `red.getNode(id)` finds them in a node
  constructor; a config-node dependency loop (including a node whose `id` equals its `type` without `x`/`y`) fails only
  the affected flow with "Circular config node dependency detected: <id>", logged as an ERROR record; other flows start.
- **R-CORE-3** A node whose constructor throws is logged at ERROR and skipped; the rest of its flow starts.
- **R-CORE-4** `send` follows Node-RED's fan-out rules: the first destination receives the original message object,
  every further destination a clone; a missing `_msgid` is added; `null` outputs send nothing; nodes without wires drop
  messages. Primitive outputs report "Node tried to send a message of type <type>"; outputs that are JS objects but not
  plain message objects (Buffer, Date, nested array, opaque host value) — which Node-RED delivers as messages — are never
  dropped silently: the node reports `unsupported: message of type <Buffer|Date|Array|…>` (message model D4/D9).
- **R-CORE-5** Delivery is asynchronous and FIFO on a single runtime dispatcher (D8); `runtimeSyncDelivery: true`
  delivers synchronously (read with JS truthiness like Node-RED: `"true"`, `1` also enable it). No handler of one
  runtime ever runs on two threads at once.
- **R-CORE-6** `node.error(err, msg)` / `done(err)` is routed like Node-RED: catch nodes on the same tab (scope all,
  group, or targeted node list) receive `msg.error` (`message`, `source`, `stack`, plus `name`/`code`/`cause` for coded
  errors); an existing `msg.error` is moved to `msg._error`; errors looping more than 10 times are stopped with a
  warning; errors handled by no catch node are logged at ERROR with the message.
  `source.name` (also of status and complete sources, and `NR_NODE_NAME`) is Node-RED's `node.name`: the configured
  name if truthy, as is (also `""` or a number) for debug, delay, template and http proxy (`KgNode.nodeName`; case
  `conformance/cases/core/flow/source-name`).
- **R-CORE-7** `node.status(...)` is routed to status nodes in scope (all, group, targeted); status nodes ignore nodes
  directly wired to them (Node-RED loopback quirk); every status is also published as a `node-status` event.
- **R-CORE-8** `done()` without error is routed to complete nodes targeting the node; `done(err)` goes to catch, not
  complete.
- **R-CORE-9** Node close: `onClose(removed)` is called on stop/redeploy with `removed` true for deleted or disabled
  nodes; a close exceeding `nodeCloseTimeout` is logged and cancelled. The timeout is coerced like Node-RED's
  `settings.nodeCloseTimeout || 15000` passed to `setTimeout`: missing, `0`, `""` or `NaN` → 15000 ms; any other value
  is converted to a number and values < 1 ms, > 2147483647 ms or `NaN` become 1 ms — close handlers always run; the node scope (timers) is
  cancelled afterwards and further input is ignored. Config nodes stop last.
- **R-CORE-10** Deploy types `full`, `nodes`, `flows` follow Node-RED's `diffConfigs`: `nodes` restarts only changed
  and deleted nodes (plus all instances of a changed subflow, tabs whose env changed, removed/disabled tabs); `flows`
  restarts changed tabs completely incl. linked/rewired nodes; a changed `global-config` node forces a full deploy;
  every deploy emits a retained `runtime-deploy {revision}` event (also when flows are not started).
- **R-CORE-11** Subflow instances work like Node-RED's `Subflow.js`: per-instance copies of the template nodes
  (`<instance>-<templateId>` ids, `_alias`), input/output wiring incl. passthrough, nested subflows, `subflow-status`
  node, status/error bubbling with the instance as reporting node, instance env over template env, and
  `NR_SUBFLOW_NAME`/`NR_SUBFLOW_ID`/`NR_SUBFLOW_PATH`. Stopping an instance releases every coroutine job it created,
  including the one of its `subflow-status` node (no job growth across redeploys).
- **R-CORE-12** A subflow instance that fails to start stays registered as broken: each message sent to it logs the
  two ERROR records Node-RED logs ("Error delivering message to node:undefined [undefined]" + the TypeError stack); the
  rest of the flow runs; it stays broken after a `nodes` deploy and is recreated by a full deploy or flow change.
- **R-CORE-13** Environment variables resolve along node → group(s) → tab/subflow instance → `global-config` →
  process env (`EnvSource`); `${VAR}` / `$(VAR)` in node config and credentials is substituted; env values of all typed
  input types are supported (JSONata → `unsupported: jsonata`); `NR_NODE_*`, `NR_GROUP_*`, `NR_FLOW_*` are provided.
- **R-CORE-14** `red.util.evaluateNodeProperty` supports `str num bool json bin date re env msg flow global cred node`
  like Node-RED 5.0.8 (incl. moment date formats); `jsonata` fails with "unsupported: jsonata"; invalid `bin` data
  fails with code `INVALID_BUFFER_DATA`.
- **R-CORE-15** `MessageProperty`/`KgUtil` port Node-RED util.js: `normalisePropertyExpression` (all error cases, nested
  `[msg.x]`), get/set with `createMissing`, deleting by setting undefined, `cloneMessage` (req/res kept by reference),
  `compareObjects`, `ensureString`/`ensureBuffer`, `parseContextStore`, `generateId` (16 hex chars).
- **R-CORE-16** Messages use the JS-faithful mutable value tree (D4): null/undefined, boolean, number, string, array,
  object, Buffer, Date, plus opaque host values; JSON conversion matches `JSON.stringify`/`JSON.parse`; `String(date)`
  gives JS's long local format. Numbers convert to strings exactly like JS `Number::toString` (shortest round-trip
  digits, closest, ties even) on every platform, independent of the platform's `Double.toString` (ART is not
  shortest).
- **R-CORE-17** Credentials declared by a `NodeType` are taken from a node's `credentials` object (or a separate
  credentials map), removed from the flow config, and exposed to the node as `config.credentials`. A registered
  `global-config` node's inline `credentials.map` follows Node-RED's dedicated branch of `credentials.extract`: keys are
  merged into the saved `map`, `__PWRD__` keeps an existing value, `has_<key>` flags are stored with their key, and
  saved keys missing (or empty) in the new map are removed — so global `cred` env variables resolve after an editor or
  host deploy with inline credentials.
- **R-CORE-18** `red.t(key)` resolves Node-RED's en-US catalogs (`@node-red/nodes` and runtime messages) with
  `__var__` interpolation; Node-RED catalog error texts are reproduced exactly, third-party library texts are not (D26).
  A key whose path does not resolve completely to a string returns the key without namespace (i18next), also when a
  prefix of the path is a string. The catalogs are data in `*-messages` modules (`core-runtime-messages`: only the
  texts the runtime can emit, editor-only texts are left out; node module
  catalogs via `NodeModule.messages`, namespace = node set id; D48), registered by `Knotengruen`'s default entry point;
  without them (`KnotengruenMessages.None`) every text is its key. Catalog objects are shared read-only by all runtimes of
  a process (each catalog is parsed at most once, thread-safely; D36).
- **R-CORE-19** Runtime services are per runtime (D36): registry, flows, comms (incl. retained messages), events, log
  handlers and link-target registry; link targets resolve like Node-RED's `linkcallTargets.getTargetNode`: by id; in
  dynamic mode also by name on the caller's flow, then by a name that is unique among link-in nodes **outside** subflow
  instances (link-ins inside subflow instances never make the name ambiguous and are not chosen by that fallback).
  Static `link call` mode resolves by id only.
- **R-CORE-20** Hardening: a group whose parent group does not exist starts as a top-level
  group of its flow; a cycle of parent groups (`g1.g = g2, g2.g = g1`, or `g1.g = g1`) is broken at the first group
  of the cycle that cannot be placed, which starts as a top-level group (the others nest under it as configured);
  starting such a flow terminates. Node-RED loops forever in both cases.
- **R-CORE-21** Hardening: a subflow instance inside an instance of the same subflow
  template (subflow `A` containing an instance of `A`, directly or through other subflows) is not created: one ERROR
  log `recursive subflow: <subflow id>` with the inner instance's id; the enclosing instances and the rest of the flow
  start. Node-RED recurses until the stack overflows.
- **R-CORE-22** Hardening: property paths never materialise arrays with more than 2^20
  (1 048 576) entries; writing an array index or `length` ≥ 2^20 fails with `unsupported: sparse array index <n>`
  (Node-RED creates a sparse array).

- **R-CORE-23** Flow run state (`flows/index.js` `state()`/`start`): `KnotengruenRuntime.flowState` is `"start"`
  once flows are started (also while they wait for missing types) and `"stop"` before, after a stop and while the
  persisted runtime setting `runtimeFlowState` is `"stop"`: then starting logs "Stopped flows", emits the retained
  `runtime-state {state:"stop"[, deploy:true]}` and creates no node; a `runtimeFlowState` entry of the runtime
  settings takes precedence (Node-RED's `settings.js`). A deploy while flows are not running saves the configuration,
  logs "Updated flows" and emits `runtime-deploy` without starting anything; a forced load (the Admin API `reload`)
  runs the start, which honours the flow state; loads log no "Updated flows".
- **R-CORE-24** Knotengruen extension: `NodeEnv.configChange` / `KgNode.configChange` tells a node instance why
  it was created, from the runtime's Node-RED `diffConfigs`: `CHANGED` if a deploy since the node last ran counted it
  as `added` or `changed` (incl. group, config-node and subflow-template propagation; for nodes inside a subflow
  instance: the instance), or changed its tab's env (`flowChanged`) or the global env (`globalConfigChanged`);
  `UNCHANGED` for every other (re)start (full deploy, `stopFlows`/`startFlows`, `stop`/`start`, moved or rewired
  nodes); `UNKNOWN` for nodes of the first flows the runtime got (no previous configuration to compare with).
  Node-RED has no such API (its nodes lose their memory on every restart); nodes with persisted state use it to
  forget it exactly when Node-RED would have created them with a changed configuration: `KgNode.keepsStoredState`
  keeps stored state only if the instance is not `CHANGED` and the stored `NodeConfig.diffedProperties()` (the
  deployed definition, `${ENV}` references unresolved, without `x`/`y`/`wires`) equal the current ones — so state an
  edited instance never reset (stopped before its first message) is not revived by a later restart.

## Acceptance criteria
- [ ] `./gradlew :core-model:check :core-model:koverVerify :core-runtime:check :core-runtime:koverVerify :testkit:check :testkit:koverVerify` green (jvm, android host, js node; ≥ 80 % line coverage).
- [ ] Ported Node-RED specs green: `FlowTest` (Flow_spec), `NodeInstanceTest` (Node_spec), `FlowConfigParserTest` + `DiffConfigsTest` (flows/util_spec), `SubflowTest` (Subflow_spec, all 17), `GroupTest` (Group_spec), `DeployTest` (flows/index_spec partial deploys), `TypedInputEvaluatorTest` (util_spec evaluateNodeProperty), `MessagePropertyTest`/`UtilTest`/`NormalisePropertyExpressionTest` (util_spec), `RuntimeServicesTest`, `FlowStateTest` (R-CORE-23), `EmbedSupportTest`, `ContextEnvIntegrationTest`, `MomentFormatTest`.
- [ ] Conformance: `conformance/cases/core/subflow/*` (6, `SubflowConformanceTest`) and `conformance/cases/core/flow/config-loop-id-equals-type` (`FlowConformanceTest`) PASS.
- [ ] Aggregate conformance (`:conformance-tests`) stays green — see build-and-quality spec.
- [ ] Every divergence is a row in `docs/reference/compatibility.md` §3 "Runtime".

## Scenarios
```gherkin
Feature: Flow engine

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  @acceptance
  Scenario: A message wired to two nodes reaches both as independent objects
    Given flows where "host in" channel "in" is wired to "host out" channel "a" and "host out" channel "b"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "a" and channel "b" each receive a message with payload 1
    And both messages have the same "_msgid"
    And changing the message from channel "a" does not change the message from channel "b"

  @acceptance
  Scenario: An error reported by a node reaches the catch node of its tab
    Given a host node type "fail" that calls done with the error "boom"
    And flows "host in 'in' -> fail" and a catch node for all nodes wired to "host out 'errors'" on the same tab
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "errors" receives a message whose "error.message" is "boom"
    And "error.source.type" is "fail"
    And no uncaught error is reported

  @acceptance
  Scenario: A finished message triggers the complete node watching that node
    Given flows "host in 'in' -> change (set payload 'x') -> host out 'out'" and a complete node targeting the change node wired to "host out 'done'"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "done" receives a message with payload "x"

  @acceptance
  Scenario: Node status reaches the status node of the tab and the host
    Given a host node type "probe" that sets status {"fill": "green", "shape": "dot", "text": "ok"} on input
    And flows "host in 'in' -> probe" and a status node for all nodes wired to "host out 'status'"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "status" receives a message whose "status.text" is "ok"
    And the statuses flow reports "ok" for the probe node

  @acceptance
  Scenario: Link out reaches link in on another tab
    Given flows with "host in 'in' -> link out" on tab 1 and "link in -> host out 'out'" on tab 2, linked
    And the runtime is started
    When the host sends {"payload": "hi"} on channel "in"
    Then channel "out" receives a message with payload "hi"

  @acceptance
  Scenario: Subflow instances use their own environment
    Given a subflow template with env NAME="template" containing "change (set payload to env NAME)"
    And flows "host in 'in' -> subflow instance (env NAME='instance') -> host out 'out'"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "out" receives a message with payload "instance"

  @acceptance
  Scenario: Environment variables resolve through group, tab and host environment
    Given the host environment has GREETING="hello" and REGION="eu"
    And a tab with env REGION="tab" and a group with env REGION="group"
    And flows inside that group "host in 'in' -> change (set payload to env REGION, set topic to env GREETING) -> host out 'out'"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "out" receives a message with payload "group" and topic "hello"

  @acceptance
  Scenario: A modified-nodes deploy restarts only the changed node
    Given a host node type "probe" that counts starts and closes
    And flows with probe nodes "p1" and "p2" on one tab
    And the runtime is started
    When the host deploys the flows with a changed name of "p2" as a "nodes" deploy
    Then "p2" was closed once and started twice
    And "p1" was started once and never closed

  @acceptance
  Scenario: A flow that fails to start does not stop the other flows
    Given flows where tab 1 contains a config node that references itself
    And tab 2 contains "host in 'in' -> host out 'out'"
    When the runtime is started
    Then an ERROR log record for flow tab 1 (its node id is the tab id) contains "Circular config node dependency detected"
    And sending {"payload": 1} on channel "in" delivers it to channel "out"

  @acceptance
  Scenario: A global cred environment variable resolves after a deploy with inline credentials
    Given flows with a global-config node whose env has "TOKEN" of type "cred" and inline credentials {"map": {"TOKEN": "s3cret"}}
    And "host in 'in' -> change (set payload to env TOKEN) -> host out 'out'"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "out" receives a message with payload "s3cret"
    And after redeploying the same flows with credentials {"map": {"TOKEN": "__PWRD__", "has_TOKEN": true}} the payload is still "s3cret"

  Scenario: global-config credentials follow Node-RED's extract rules
    # covered by: RuntimeServicesTest `credential store extracts global-config map credentials`

  Scenario: Link-in nodes inside subflow instances do not make a name ambiguous
    # covered by: RuntimeServicesTest `link targets exclude link-in nodes inside subflow instances from the name fallback`;
    # LinkNodeTest `link call by name ignores link-in nodes inside subflow instances`

  Scenario: Static link call targets resolve by id only
    # covered by: LinkNodeTest `static link call does not resolve targets by name`

  Scenario: Non-plain-object messages are reported, not dropped
    # covered by: NodeInstanceTest `send - reports Buffer, Date and nested array messages as unsupported`

  Scenario: nodeCloseTimeout and runtimeSyncDelivery are coerced like Node-RED
    # covered by: NodeInstanceTest `close - nodeCloseTimeout 0 or missing uses 15000 ms, negative uses 1 ms`,
    # `send - runtimeSyncDelivery uses JS truthiness`

  Scenario: Stopping subflow instances releases their jobs
    # covered by: SubflowTest `stop - releases the subflow-status node job`

  Scenario: Catalog lookups follow i18next and are thread-safe
    # covered by: RuntimeServicesTest `i18n returns the key when a prefix of a nested key is a string`;
    # I18nConcurrencyTest (jvmTest) `catalog is loaded once under concurrent translate`

  Scenario: Delivery is asynchronous and FIFO
    # covered by: NodeInstanceTest `send - delivery is asynchronous and FIFO`, `send - delivers synchronously with runtimeSyncDelivery`

  Scenario: An error loop is stopped after 10 rounds
    # covered by: FlowTest `handleError - prevents an error looping more than 10 times`

  Scenario: A node that does not close in time is cancelled
    # covered by: FlowTest `stop - Times out a node that fails to close`; NodeInstanceTest `close - cancels the node scope and ignores further input`

  Scenario: Status, error and complete scoping by group, targeted node and loopback
    # covered by: FlowTest `handleStatus - *`, `handleError - *`, `handleComplete - *`; conformance core/subflow/catch-scope-instance, status-bubbles-to-tab, status-nested-in-subflow

  Scenario: Partial deploys follow diffConfigs
    # covered by: DiffConfigsTest (22 ported + 3 extra), DeployTest

  Scenario: Messages to a subflow instance that failed to start log two errors
    # covered by: SubflowTest `start - an instance whose input wire references an unknown node is not started`, `start - a broken instance stays broken after a modified-nodes deploy, a full deploy restarts it`

  Scenario: Typed inputs evaluate like Node-RED
    # covered by: TypedInputEvaluatorTest, MomentFormatTest, ContextEnvIntegrationTest `env properties support all typed input types`

  Scenario: Property expressions and message utilities match util.js
    # covered by: MessagePropertyTest, UtilTest, NormalisePropertyExpressionTest, UtilJsPropertyTest

  Scenario: Node-RED catalog messages are translated with interpolation
    # covered by: RuntimeServicesTest `i18n translates node and runtime keys with interpolation`

  Scenario: Credentials are moved out of the flow and attached to nodes
    # covered by: RuntimeServicesTest `credentials are attached to nodes`, `credential store extract rules`

  Scenario: Numbers print like JavaScript on Android
    Given the Node.js-generated corpus of ~4900 doubles (tools/reference/js-number-corpus.js)
    When formatJsNumber runs on the JVM, Node.js and Android ART
    Then every value equals JS String(x)
    # covered by: core-model JsNumberFormatTest `corpus matches JavaScript String(x)` (jvm, android host, node);
    #   tools/android/js-number-device-check.sh on knotengruen-aaos-33 (ART, manual)
```

```gherkin
Feature: Flow engine robustness
  # covered by: GroupTest `cyclic group nesting starts the groups as top-level (RT-4)`,
  # SubflowTest `recursive subflow instance fails to start (RT-13)`, MessagePropertyTest `array index limit (MODEL-7)`

  @acceptance
  Scenario: A flow with cyclic group nesting starts
    Given flows with groups "g1" (parent "g2") and "g2" (parent "g1") containing "host in 'in' -> host out 'out'"
    When the runtime is started
    Then the host receives on channel "out" what it sends on channel "in"

  Scenario: A recursive subflow instance is not started
    Given a subflow "A" that contains an instance of "A"
    When a flow with an instance of "A" is started
    Then one ERROR "recursive subflow: A" is logged for the inner instance and the other nodes run

  Scenario: A huge array index in a property path is rejected
    When a change node sets "payload[2000000]" to 1
    Then the node reports "unsupported: sparse array index 2000000"
```

## Out of scope / deferred
- JSONata everywhere (typed input `jsonata`, env `jsonata`) → `unsupported: jsonata` — DECISIONS "Deferred: JSONata".
- function/exec nodes (flows using them are missing types) — DECISIONS "Deferred".
- Context multi-key get/set — DECISIONS "Deferred" (see [context.md](context.md)).
- Hooks API, metrics, published subflow modules, config-node `users` delegation — not planned (COMPATIBILITY §2).
- Native targets — DECISIONS "Deferred: Native target".

## Divergences
- docs/reference/compatibility.md §2 "Unsupported features": rows *Expressions*, *Messages* (sparse array index), *Subflows*,
  *Config nodes*, *Runtime*, *Messages* (non-plain-object messages).
- docs/reference/compatibility.md §3 "Runtime": group nesting (dangling/cyclic parent), recursive subflows.
- docs/reference/compatibility.md §3 "Error message texts (D26)" and "Runtime" (microtask ordering, close timeout, `msg.error.stack`,
  `nodeMessageBufferMaxLength`, regular expressions, message value model, flow start errors, broken subflow instances,
  i18n keys resolving to objects).
- docs/reference/compatibility.md §3 "Context": flow context of a node without `z`.

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `nodes/Node_spec.js`, `flows/Flow_spec.js`: all hook tests (no hooks API), metric tests (no metrics), and the
  `status` string/number/boolean overloads (the Kotlin API takes `NodeStatus`). Flow_spec's "rewires nodes specified by
  diff", "stops specified nodes" and "does not pass to parent if cancelBubble set" were ported.
- `flows/util_spec.js`: `#mapEnvVarProperties` / `#getEnvVar` are covered by the Flow env tests instead;
  `#diffConfigs` all 22 ported.
- `flows/index_spec.js`: only the 2 partial-deployment cases are ported (as behaviour tests); the others are
  mock/storage based (load, credential decryption, `checkTypeInUse`, external modules, `addFlow`) and out of scope.
- `flows/index_spec.js`: has no flow-state cases (its `settings` stub has no `get`); `FlowStateTest` checks the
  behaviour recorded from the reference runtime (`admin-embed/contract/record-flow-state.js`).
- `util/lib/util_spec.js`: 203 cases; `prepareJSONataExpression` (2) and `evaluateJSONataExpression`
  incl. null-prototype results (19) skipped — JSONata deferred; `evaluateNodeProperty` (20) all ported (`returns
  jsonata result` asserts the `unsupported: jsonata` error); `encodeObject` see nodes-common.
