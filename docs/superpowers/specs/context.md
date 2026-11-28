# Context stores
- **Modules:** `core-runtime` (package `.context`: `ContextManager`, `MemoryContextStore`, `LocalFileSystemContextStore`, `ContextStore`/`ContextStoreFactory`), `runtime-embed` (`Knotengruen.clearContext()`, settings helpers)
- **Decisions:** D13, D36, D37

## Scope
Node, flow and global context as Node-RED 5.0.8 provides them to nodes and typed inputs (`flow`/`global`): the
`memory` and `localfilesystem` stores, store configuration via `contextStorage`, `functionGlobalContext`, context
`clean` on deploy, and the embedding-only `clearContext()`. Host-supplied custom stores are possible through
`ContextStoreFactory`.

## Requirements
- **R-CTX-1** Each node has a node context, each tab (and subflow instance) a flow context, and the runtime one global
  context; flow contexts of tabs have the global context as `$parent`, subflow flow contexts their parent flow; node
  context is not shared between nodes, flow context not across tabs, global context is shared.
- **R-CTX-2** Keys may address a store with `#:(store)::key` or an explicit store argument; `default` (or the first
  configured store) is used otherwise; an unknown store name warns once and falls back to the default store.
- **R-CTX-3** `contextStorage` is validated like Node-RED (reserved `_`, store-name characters, missing/unknown module,
  invalid default) with Node-RED's error messages; a configuration error fails the flow start. Without
  `contextStorage` a single `memory` store is used.
- **R-CTX-4** `functionGlobalContext` seeds the global context; values not set in the store fall back to it (in
  every store: the seed is not written into a store, so deleting a key shows the seed value again);
  `exportGlobalContextKeys: false` hides those keys from `keys()` and the admin context listing (default: listed, like
  the runtime; Node-RED's `settings.js` template sets `false`). The admin listing of a non-default store leaves out
  values identical to the seed (admin cases `context-seed*`).
- **R-CTX-5** The `localfilesystem` store writes the Node-RED layout under `<dir>/<base>` (dir = `config.dir`, else
  `settings.userDir`; base default `context`): `global/global.json`, `<flow>/flow.json`, `<flow>/<node>.json`, formatted
  as `JSON.stringify(v, null, 4)`, written via temp file + rename; files are byte-identical to Node-RED's for the same
  operations and Node-RED's files are read unchanged.
- **R-CTX-6** With `cache: true` (default) the store loads all files at start and flushes changes every `flushInterval`
  (default 30 s) and on close; corrupt files fail open with "Invalid JSON in context file '<file>'", empty files read as
  `{}`, write errors are logged as "Error writing context: …", circular references are dropped with Node-RED's warning.
- **R-CTX-7** Without `dir` and `userDir` the `localfilesystem` store fails with
  `unsupported: localfilesystem context store without config.dir or settings.userDir`.
- **R-CTX-8** On every deploy the runtime runs Node-RED's `clean`: node and flow contexts of nodes/flows no longer
  deployed are removed (memory and files, subflow instance contents kept while the instance exists); global context is
  kept. A node's memory context is deleted when the node closes, but not with configured external stores.
- **R-CTX-9** `Knotengruen.clearContext()` removes node, flow **and** global context in every configured store (incl.
  `localfilesystem` files and pending writes), resets global to `functionGlobalContext`, and is allowed only while
  flows are not running (`IllegalStateException` otherwise and after `close()`).
- **R-CTX-10** `Knotengruen.close()` flushes the `localfilesystem` cache, so a new runtime on the same `userDir` sees all
  values; stores are per runtime (D36) — two runtimes with separate `userDir`s never see each other's context.
- **R-CTX-11** Custom stores: a `KgOpaque(ContextStoreFactory)` as `module` in `contextStorage` is instantiated per
  runtime and used like a built-in store (no opt-in needed, D37).
- **R-CTX-12** Hardening (D41a): the `localfilesystem` store never reads or writes outside
  `<dir>/<base>`. A context scope whose flow or node id is empty, `.` or `..`, or contains `/`, `\` or NUL is rejected:
  without cache `get`/`set`/`keys` fail with `invalid context scope id: <id>`; with cache the value is kept in memory
  and the flush logs Node-RED's `error-write` ERROR (`Error writing context: Error: invalid context scope id: <id>`) once per flush and skips that scope; `delete` ignores it. Node-RED
  joins the ids into the path unchecked (path traversal).
- **R-CTX-13** Extension (D46): `ContextScope.flush(store: String? = null)` writes pending cached changes of
  that store to disk now (`localfilesystem` with cache; no-op for `memory`, uncached and custom stores without
  support: `ContextStore.flush()` default no-op). Not in Node-RED; used by the `start` node (nodes-extra.md).
- **R-CTX-14** Multi-key `get`/`set` (Node-RED array keys): `ContextScope.get(keys, store)` returns the
  values in key order, `ContextScope.set(keys, values, store)` sets `keys[i]` to `values[i]` (`null` for missing
  values, extra values ignored, `undefined` deletes). As in Node-RED 5.0.8 (`context/index.js`), array keys are passed
  to the store as they are: no `#:(store)::` prefix parsing and no `$parent` handling, the store comes from the `store`
  argument only (unknown store: warning + default store); nested property keys work; the global context fills
  undefined values from `functionGlobalContext`; an empty list or an empty key fails with "Invalid context key"; the
  first store error fails the call. `memory` and the `localfilesystem` cache keep keys set before an invalid key
  expression (the cache marks the scope for the next flush, like Node-RED's callback form); uncached `localfilesystem` reads/writes its file once per call and writes nothing on an invalid key. The
  matching `ContextStore.get(scope, keys)`/`set(scope, keys, values)` default to one single-key call per key, so
  custom stores need no change.
- **R-CTX-15** Admin inspection (for the editor's Context Data sidebar, admin R-ADMIN-20): the built-in
  context manager implements `ContextInspector` (`@InternalKnotengruenApi`, `KnotengruenRuntime.contextInspector`):
  `listStores()` is Node-RED's `listStores()` (`ContextStoreList`, configuration order); `inspect(contextId)` returns
  the registered context of `global`, a flow or a node context id, or a detached scope over the stores for an id
  without one — reads never register contexts. `KnotengruenRuntime.nodeContextId(id)` maps a running node like the admin
  API: subflow instance node → the subflow's flow context, other nodes → `<_alias||id>:<z>`.
- **R-CTX-16** Stop/start like Node-RED's runtime `stop()`/`start()` (`runtime/lib/index.js`
  `stop()` → `stopFlows()` then `closeContextsPlugin()`; `start()` → `loadContextsPlugin()`): `Knotengruen.stop()`
  closes all stores (`localfilesystem` flushes) and the next flow start loads them again — configured stores are
  created anew from their factories (`memory` starts empty, `localfilesystem` reads its files), the default memory
  store used without `contextStorage` is re-opened and keeps its data. `close()` of closed stores and `load()` of
  loaded ones do nothing; `stopFlows()` (editor "Stop flows") does not close the stores. Unlike Node-RED, the closed
  default-alias store of the previous load is not opened again before it is replaced.
  Files changed while the stores are closed (node, flow, global, a node without `z`; cached or not) are what the next
  start reads; nothing of the previous load is written back. A node that sends on start (e.g. a test input
  that replays its last message) does write its new state, as in Node-RED. `stopFlows()` keeps the stores open:
  files changed then are not read and are overwritten by the next write of their scope. `clearContext()` while flows
  are not running (also before the first start) and a `stop()` whose flow stop fails leave the stores closed, so the
  next start loads them again.

## Acceptance criteria
- [ ] `./gradlew :core-runtime:check :core-runtime:koverVerify :runtime-embed:check :runtime-embed:koverVerify` green (jvm, android host, js node).
- [ ] Ported specs: `MemoryContextStoreTest` (memory_spec, 22), `ContextManagerTest` (context/index_spec, 67 + localfilesystem load), `LocalFileSystemContextStoreTest` (localfilesystem_spec, 34 of 43); skipped cases listed in History.
- [ ] Reference fixtures: `ReferenceContextFiles` (generated by `tools/reference/localfilesystem-fixtures.js`) match byte-for-byte in both cache modes.
- [ ] Runtime integration: `ContextEnvIntegrationTest`, `DeployTest` `flow contexts of nested subflow instances survive a redeploy`, `KnotengruenClearContextTest`, `MultiRuntimeTest`.
- [ ] Divergences listed in docs/reference/compatibility.md §3 "Context".
- [ ] Flush extension (R-CTX-13): `flush - …` cases in `LocalFileSystemContextStoreTest` and `ContextManagerTest`, `ContextScopeTest`.
- [ ] Multi-key get/set (R-CTX-14): the array-key cases of memory_spec (6), index_spec (10 + 2 "key array contains an
  empty string") and localfilesystem_spec (5) ported; `multi-key …` cases in `ContextManagerTest`,
  `MemoryContextStoreTest`, `LocalFileSystemContextStoreTest`, `ContextScopeTest`.
- [x] Admin inspection (R-CTX-15): `ContextInspectorTest`.
- [x] Stop/start (R-CTX-16): `ContextManagerTest` `close then load …` (3), `KnotengruenClearContextTest` `stop …` /
  `stopFlows keeps the context stores open` (4).
- [x] files replaced while stopped (R-CTX-16): `ContextManagerTest` `close then load reads localfilesystem
  files again …`, `KnotengruenContextReopenTest` (6).

## Scenarios
```gherkin
Feature: Context

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  @acceptance
  Scenario: Flow context is per tab, global context is shared
    Given flows with "host in 'set1' -> change (set flow.x and global.y to payload)" on tab 1
    And "host in 'get1' -> change (set payload to flow.x, topic to global.y) -> host out 'out1'" on tab 1
    And "host in 'get2' -> change (set payload to flow.x, topic to global.y) -> host out 'out2'" on tab 2
    And the runtime is started
    When the host sends {"payload": "v"} on channel "set1"
    And the host sends {} on channels "get1" and "get2"
    Then channel "out1" receives payload "v" and topic "v"
    And channel "out2" receives no payload and topic "v"

  @acceptance
  Scenario: Global context starts with functionGlobalContext
    Given the runtime setting functionGlobalContext {"site": "berlin"}
    And flows "host in 'in' -> change (set payload to global.site) -> host out 'out'"
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives payload "berlin"

  @acceptance
  Scenario: localfilesystem context survives a restart of the host
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "localfilesystem"}}
    And flows "host in 'set' -> change (set global.count to payload)" and "host in 'get' -> change (set payload to global.count) -> host out 'out'"
    And the runtime is started
    When the host sends {"payload": 42} on channel "set"
    And the host closes the runtime
    Then the file "context/global/global.json" in the userDir contains {"count": 42} indented with 4 spaces
    When a new runtime with the same userDir and flows is started
    And the host sends {} on channel "get"
    Then channel "out" receives payload 42

  @acceptance
  Scenario: A store prefix selects a named store
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "memory"}, "file": {"module": "localfilesystem"}}
    And flows "host in 'in' -> change (set global '#:(file)::a' to payload, set global 'b' to payload)"
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    And the host closes the runtime
    Then "context/global/global.json" contains key "a" and not key "b"

  @acceptance
  Scenario: A deploy removes the context of deleted nodes but keeps global context
    Given contextStorage {"default": {"module": "memory"}}
    And flows with host nodes "keep" and "gone" that write node context and global context
    And the runtime is started and both nodes have written their context
    When the host deploys the flows without node "gone"
    Then the node context of "gone" is empty
    And the node context of "keep" and the global context are unchanged

  @acceptance
  Scenario: clearContext removes all context while flows are stopped
    Given a userDir in a temporary directory and contextStorage {"default": {"module": "localfilesystem"}}
    And the runtime is started and flows have written node, flow and global context
    When the host calls clearContext
    Then it fails with IllegalStateException
    When the host stops the runtime and calls clearContext
    Then no context files remain below "context" in the userDir
    And after start the global context holds only the functionGlobalContext values

  @acceptance
  Scenario: A node reads and writes several context keys with one call
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "memory"}, "file": {"module": "localfilesystem", "config": {"cache": false}}}
    And a host node type "pair" that sets flow keys "a" and "b" of store "file" to payload and topic with one call
    And flows "host in 'in' -> pair -> host out 'out'"
    And the runtime is started
    When the host sends {"payload": 1, "topic": "t"} on channel "in"
    Then channel "out" receives a message with payload [1, "t"]
    And the file "context/t1/flow.json" in the userDir contains {"a": 1, "b": "t"} indented with 4 spaces

  Scenario: Multi-key keys, missing values, seed values and errors
    # covered by: ContextManagerTest `store context - should … multiple …`, `… key array contains an empty string`,
    # `multi-key - *`; MemoryContextStoreTest `get-set * multiple *`, `multi-key set - *`;
    # LocalFileSystemContextStoreTest `get-set - should set-get multiple values*`, `… bad key included in multiple keys *`

  Scenario: Store configuration errors and unknown stores
    # covered by: ContextManagerTest `load modules - should fail ...` (5 cases), `default memory store is listed and an unknown store warns only once`; ContextEnvIntegrationTest `invalid context storage fails the flow start and unsupported stores report unsupported`

  Scenario: $parent addresses the parent flow context
    # covered by: ContextManagerTest `local memory - parent - *`

  Scenario: localfilesystem cache flush, corrupt and empty files, write errors
    # covered by: LocalFileSystemContextStoreTest `cache - *`, `Configuration - *`, `file format - *`

  Scenario: Context files are interchangeable with Node-RED 5.0.8
    # covered by: LocalFileSystemContextStoreTest `file format - files written without cache are identical to Node-RED`, `file format - context written by Node-RED is read with and without cache`

  Scenario: Subflow instance contexts survive a redeploy while the instance exists
    # covered by: DeployTest `flow contexts of nested subflow instances survive a redeploy`

  Scenario: Two runtimes keep their context apart
    # covered by: MultiRuntimeTest `two runtimes keep context, links, host channels, observability and storage apart`
```

```gherkin
Feature: localfilesystem path safety
  # covered by: LocalFileSystemContextStoreTest `rejects scope ids that escape the context dir (RT-3)`

  Scenario: A flow id with ".." cannot write outside the context directory
    Given a localfilesystem store without cache in a temporary userDir
    When flow context of flow "../../x" is set
    Then the call fails with "invalid context scope id: ../../x"
    And no file is created outside "<userDir>/context"
```

## Out of scope / deferred
- Node-RED's `NODE_RED_HOME`/`HOME` fallbacks for the `localfilesystem` base dir — replaced by an `unsupported:` error.
- Asynchronous (off-thread) `localfilesystem` I/O — open follow-up, see Migration notes.

## Divergences
- docs/reference/compatibility.md §3 "Context" (localfilesystem I/O, flow context of a node without `z`, `clean()` with missing
  base dir, `clear()` with pending writes, localfilesystem without `dir`/`userDir`, unsafe scope ids).
- docs/reference/compatibility.md §3 "Embedding API": *Clearing all context*.

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `context/memory_spec.js`: 16 ported, the 6 multi-key cases ported later (22/22).
- `context/index_spec.js`: 55 ported (`should load localfilesystem module` unskipped later), 28 skipped:
  `context.flow/global are not enumerable` / `cannot be deleted` (JS property semantics), 10 multi-key get/set and 6
  "key array contains …" cases (multi-key deferred), 6 "callback is (not) a function" and 4 "key is an object/number"
  cases (prevented by the Kotlin types). The 10 multi-key cases and the 2 "key array contains an
  empty string" cases; the 4 "key array contains an object/number" cases stay skipped (prevented by
  `List<String>`).
- `context/localfilesystem_spec.js`: 29 ported, 14 skipped — multi-key get/set (5, ported since: now 34),
  callback-argument checks (6, the Kotlin API is suspend-only), `NODE_RED_HOME`/`HOME` fallbacks (3, replaced by the
  `unsupported:` case).
