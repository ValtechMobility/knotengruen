# Host integration (bridge nodes, custom node types, config nodes)
- **Modules:** `nodes-host` (`HostNodes`, `host in`/`host out`, `HostChannel`), `nodes-host-editor` (`HostNodeSet`, D48), `nodes-host-messages` (`HostMessages`, D48), `core-model` (`NodeType`, `KgNode`, `NodeEnv`, `Red`, `CredentialDef`), `runtime-embed` (`nodeTypes(...)` registration)
- **Decisions:** D9, D17, D34, D35, D36

## Scope
How host applications and flows talk to each other (D17): (a) the generic bridge nodes `host in` / `host out`,
addressed by channel name and exposed to Kotlin as `send(msg)` / `Flow<KgObject>`; (b) host-registered custom node
types and config nodes written against the frozen node API (`KgNode`, `NodeType`). Host-side DI and pre-deploy flow
inspection are host responsibilities (D34, D35). The `Knotengruen` lifecycle itself is in
[embedding-api.md](embedding-api.md); serving the host node set to the editor is in the admin spec.

## Requirements
- **R-HOST-1** `knotengruen.host.channel(name).send(msg)` makes every running `host in` node with that channel send the
  message (the first node the given object, others a clone; `_msgid` added if missing) and returns how many nodes sent
  it (0 if none runs). It may be called from any thread; after `close()` it fails with `IllegalStateException`.
  A `send` during a deploy, `start()` or `stop()` waits until that call has finished and then reaches the `host in`
  nodes running afterwards (no message is lost to half-stopped flows); it must not be called from a node's `onClose`.
- **R-HOST-2** `knotengruen.host.channel(name).messages` is a hot `Flow`: every collector receives every message that
  reaches a `host out` node of that channel while it collects (first collector the original, others clones); the node
  calls `done()` after hand-off.
- **R-HOST-3** Messages reaching a `host out` node without any collector are dropped with one warning (repeated only
  after a collector has appeared again).
- **R-HOST-4** Each collector buffers `HostNodes(bufferCapacity = 64)` messages; on overflow `DROP_OLDEST` (default)
  or `DROP_LATEST` drops a message and the node warns on the first drop and every 100th; with `SUSPEND` the `host out`
  node waits for buffer space and calls `done()` only after hand-off. Only overflow drops count towards the warning
  (a cancelled collector's undelivered message does not).
- **R-HOST-5** A `host in`/`host out` node without `channel` reports the error "no channel configured".
- **R-HOST-6** One `HostNodes()` instance belongs to exactly one `Knotengruen`; using it from a second runtime
  (`knotengruen.host` or a bridge node starting there) fails with a clear `IllegalStateException`; `knotengruen.host` without registered `HostNodes` fails with
  "host bridge not registered". Channels with the same name in different runtimes are independent (D36).
- **R-HOST-6a** Closing the owning `Knotengruen` releases its `HostNodes`: collectors of its channels complete, and the
  instance may then be registered with a new `Knotengruen` (e.g. a DI singleton reused for a recreated runtime).
  `knotengruen.host` fails with an `IllegalStateException` mentioning "one HostNodes" if more than one `HostNodes`
  instance is registered with that runtime.
- **R-HOST-7** `HostNodeSet` (`nodes-host-editor`, D48: not in the runtime artifact) provides editor HTML, help and en-US messages for both nodes (module `knotengruen-host`,
  set `host`, palette category "host"; i18n namespace = set id), so the stock editor shows them.
- **R-HOST-8** A host registers custom node types with `KnotengruenConfig.nodeTypes(NodeType(type, nodeSet,
  credentials, adminRoutes) { env -> MyNode(env, services) })`; the factory lambda is the injection point for host
  services (no DI framework in the library, D34). A later registration with the same type name replaces the earlier.
- **R-HOST-9** Custom nodes use the full node API like built-in nodes: `onInput(msg, send, done)`, `onClose(removed)`,
  `status`, `error`/`done(err)` (catch routing), `context`, `red.util.evaluateNodeProperty`, `nodeScope` for timers.
- **R-HOST-10** Custom config nodes (nodes without `x`/`y` in the flow JSON) start before the nodes referencing them,
  so `red.getNode(id)` in a constructor returns the config node instance; credentials declared in
  `NodeType.credentials` arrive as `config.credentials` from the node's `credentials` object or the `credentials`
  argument of `setFlows`.
- **R-HOST-11** Host-registered types without editor resources still deploy and run; the editor shows them as unknown
  nodes.
- **R-HOST-12** Before deploying, the host can inspect the flow JSON (e.g. custom config nodes) and check types against
  `knotengruen.nodeTypes`; there is no `beforeDeploy` hook (D35).

## Acceptance criteria
- [ ] `./gradlew :nodes-host:check :nodes-host:koverVerify` green (jvm, android host, js node).
- [ ] `HostNodesTest` (12 cases) and the host parts of `MultiRuntimeTest` green.
- [ ] Custom node types: `KnotengruenTest` (`UpperCaseNode` with credentials, `exceptions thrown by nodes carry the cause`), `FlowTest` `start - instantiates config nodes in the right order`, `RuntimeServicesTest` `credentials are attached to nodes`.
- [ ] Usage documented: runtime-embed README (service example, DI), docs/user/embedding.md sections 2–5.
- [ ] Android consumer (`samples/android-compat-consumer`) runs a flow with `host out` — see android spec.

## Scenarios
```gherkin
Feature: Host integration

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  @acceptance
  Scenario: The host sends into a flow and receives its result
    Given flows "host in 'in' -> switch (payload > 10) -> host out 'out'"
    And the runtime is started
    And the host collects channel "out"
    When the host sends {"payload": 5} and {"payload": 20} on channel "in"
    Then channel "out" receives exactly one message with payload 20

  @acceptance
  Scenario: send reports how many host in nodes received the message
    Given flows with two "host in 'in'" nodes and one "host in 'other'" node
    When the runtime is not started
    Then sending on channel "in" returns 0
    When the runtime is started
    Then sending on channel "in" returns 2

  @acceptance
  Scenario: Every collector of a channel receives every message
    Given flows "inject (payload 'hi', once) -> host out 'out'"
    And two collectors of channel "out"
    When the runtime is started
    Then both collectors receive a message with payload "hi"

  @acceptance
  Scenario: Messages without a collector are dropped with one warning
    Given flows "host in 'in' -> host out 'out'" and nobody collects channel "out"
    And the runtime is started
    When the host sends 3 messages on channel "in"
    Then exactly one WARN log record says "no collector for host channel 'out': message dropped"

  @acceptance
  Scenario: A host node type gets host services through its factory
    Given a host service that returns 88 for "speed"
    And a host node type "vehicle signal" whose factory passes that service to the node
    And flows "host in 'in' -> vehicle signal -> host out 'out'"
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives payload 88

  @acceptance
  Scenario: A custom config node with credentials is found by the node using it
    Given a host config node type "asset-server" with credential "token"
    And a host node type "asset" that looks up its "server" config node with red.getNode and sends its url and token
    And flows with an asset-server config node (url "https://a.example", credentials token "t1") and "host in 'in' -> asset -> host out 'out'"
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives payload {"url": "https://a.example", "token": "t1"}
    And getFlows returns the asset-server node without credentials

  @acceptance
  Scenario: A later node type registration replaces an earlier one
    Given the host registers node type "probe" returning "v1" and then node type "probe" returning "v2"
    And flows "host in 'in' -> probe -> host out 'out'"
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives payload "v2"

  @acceptance
  Scenario: One HostNodes instance cannot serve two runtimes
    Given one HostNodes instance registered with two Knotengruen runtimes
    When the host uses the host bridge of the first runtime
    Then using the host bridge of the second runtime fails with an IllegalStateException mentioning "one Knotengruen"

  @acceptance
  Scenario: A message sent during a deploy reaches the redeployed flows
    Given flows "host in 'in' -> host out 'out'" plus a node whose close takes 1 s
    And the runtime is started and the host collects channel "out"
    When the host redeploys the flows and sends {"payload": 1} on channel "in" while the deploy is closing nodes
    Then send returns 1 after the deploy has finished
    And channel "out" receives payload 1

  @acceptance
  Scenario: A HostNodes instance serves a new runtime after the old one is closed
    Given one HostNodes instance registered with runtime A, which is started with "host in 'in' -> host out 'out'"
    And the host collects channel "out" of runtime A
    When runtime A is closed
    Then the collector of runtime A completes
    When a new runtime B is created with the same HostNodes instance and the same flows
    Then sending on channel "in" of runtime B reaches channel "out" of runtime B

  @acceptance
  Scenario: Two HostNodes instances in one runtime are rejected
    Given a runtime created with nodes(HostNodes(), HostNodes())
    Then using knotengruen.host fails with an IllegalStateException mentioning "one HostNodes"

  Scenario: Buffer overflow policies DROP_OLDEST, DROP_LATEST and SUSPEND
    # covered by: HostNodesTest `a slow collector loses the oldest messages by default`, `DROP_LATEST keeps the buffered messages`, `SUSPEND makes host out wait until the collector takes the message`, `SUSPEND completes messages only after hand-off`

  Scenario: Cancelled collectors are removed
    # covered by: HostNodesTest `every collector gets the messages and cancelled collectors are removed`

  Scenario: A close cancelled while a deploy holds the lock stays closed and releases HostNodes
    # covered by: HostNodesLifecycleTest `a close cancelled while a deploy holds the lock stays closed and releases HostNodes`

  Scenario: A cancelled collector's undelivered message is not counted as an overflow drop
    # covered by: HostNodesTest `a cancelled receive is not counted as a dropped message`

  Scenario: Bridge nodes without channel report an error
    # covered by: HostNodesTest `nodes without channel report an error`

  Scenario: The editor node set describes both bridge nodes
    # covered by: HostNodesTest `node set descriptor describes both node types`; admin-embed palette tests (admin spec)

  Scenario: Channels with equal names in two runtimes are independent
    # covered by: MultiRuntimeTest `two runtimes keep context, links, host channels, observability and storage apart`
```

## Out of scope / deferred
- JS-implemented custom nodes in the Node.js package (custom types are Kotlin-only, D17b) — COMPATIBILITY §2
  "Node.js package".
- Editor resources for host-registered custom types (other than `HostNodeSet`/`extraNodeSets`) — admin spec.
- Porting further custom node types of host projects (they use host-registered `NodeType`s, D17).

## Divergences
- docs/reference/compatibility.md §1 "Extra nodes" and "Several runtimes per process".
- docs/reference/compatibility.md §3 "Admin API / editor": *Palette* (host types without editor resources appear unknown).
- docs/reference/compatibility.md §3 "Node.js package": *Messages crossing the host boundary*.
