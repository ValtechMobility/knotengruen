# Knotengruen — Plan

Current status: [PROGRESS.md](PROGRESS.md).

Decisions and deferred items: see `docs/project/DECISIONS.md`.

## Goals & scope
- Kotlin Multiplatform reimplementation of the Node-RED runtime, compatible with the **unmodified Node-RED 5.0.8 editor**.
- Consumers: **Android app** and **Node.js project**. Native = nice-to-have (later).
- Stack (pinned in `gradle/libs.versions.toml`): Gradle 8.4, Kotlin 2.0.21, AGP 7.4.0, Ktor 2.1.3 (admin server only; http request uses OkHttp on jvm/android and Node's `http`/`https` on Node.js, D53), kotlinx-coroutines, kotlinx-serialization, kotlinx-io, Kover 0.6.1.
- Rule: **max logic in `commonMain`**; platform code only behind small interfaces (asset source, env, clock if needed).

### Nodes in scope (core, Node-RED 5.0.8)
| Family | In scope | Deferred |
|---|---|---|
| common | inject, debug, complete, catch, status, link in/out/call, comment, junction, global-config, unknown (groups are a runtime feature) | – |
| function | switch, change, range, template, delay, trigger, filter (rbe) | function (later: JS subset via parser combinators), exec |
| network | http request (+ inert `tls-config` / `http proxy` config nodes) | mqtt, http in/response, websocket, tcp, udp, TLS/proxy function |
| sequence | split, join, sort, batch | – |
| parser / storage | – | all |

Cross-cutting features needed by these nodes: typed inputs (`str num bool json bin date re env msg flow global`; `jsonata` deferred → explicit unsupported error), context stores (flow/global, memory), env vars, credentials, node status/done/error routing, subflows, groups/env inheritance.

## Architecture
```
:core-model         value model (msg tree, Buffer, JSON <-> value), RED-like node API (D9)      [common]
:core-runtime       flow engine, registry, context stores, typed-input eval, subflows, groups   [common]
:nodes-common  :nodes-function  :nodes-sequence  :nodes-network                                 [common]
:nodes-host         host in / host out bridge nodes (D17)                                       [common]
:nodes-extra  :nodes-contrib   own node types (D46), contrib package ports (D47)               [common]
:nodes-*-editor     editor side of host/extra/contrib sets, only for admin (D48)                [common]
:*-messages         message catalogs: core-runtime-, nodes-host-/-extra-/-contrib-messages (D48) [common]
:mustache           mustache.js port (template node, http request URLs)                         [common]
:runtime-embed      embedding API (`Knotengruen`), optional FileFlowStorage (D14, D18)               [common]
:admin-api          Ktor server: Admin HTTP API, /comms websocket, editor assets (AssetSource)  [jvm/android]
:admin-embed        admin-api wired to a Knotengruen (editor for demo/dev, D15)                      [jvm/android]
:testkit            Kotlin port of node-red-node-test-helper, ConformanceRunner, RepoPaths      [common]
:conformance-tests  every conformance case with all node modules (jvm, android host, node)     [common]
:host-node-runtime  npm package knotengruen-runtime (@JsExport facade)                               [js/node]
samples/            android-service, android-demo (editor from APK assets), android-compat-consumer, js-compat-consumer
                    (consumer baseline checks), node-consumer (npm tarball test)
tools/reference     real Node-RED 5.0.8 + scripts producing golden outputs                      [node]
tools/corpus        corpus collection/conversion scripts; cases in conformance/
```
Editor E2E checks are manual (Playwright MCP against the stock editor), not an automated suite.
Targets: `jvm` (fast dev/test + Kover), `androidTarget`, `js(nodejs)`; `linuxX64` later.
Each node lives in its own file(s) and self-registers via a per-module registry — agents never edit shared files.

## Test strategy
1. **Ported unit tests**: every `test/nodes/**/*_spec.js` for in-scope nodes → Kotlin via `:testkit` (same API shape: `load(flow)`, `getNode`, `receive`).
2. **Differential conformance**: run corpus flows + test inputs in reference Node-RED and KMP runtime, diff emitted messages (golden files committed).
3. **Admin API contract**: record editor⇄runtime HTTP/WS traffic from the reference, replay against `:admin-api`.
4. **E2E**: Playwright (manual, via MCP) — deploy flows from the real editor, check debug sidebar output.
- Gate per merge: `./gradlew :<module>:check :<module>:koverVerify` per touched module (jvm, Android unit and Node.js tests, ≥80% line coverage on the JVM, ktlint, detekt, skipped-test inventory).

## Workflow
- Work items: superpowers plans `docs/superpowers/plans/NNN-slug.md` against living specs
  `docs/superpowers/specs/<area>.md` (D38); open plans are listed in `docs/project/PROGRESS.md`.
- TDD, small commits on a task branch, merged `--no-ff` into `main` after the gate and a code review
  ([CONTRIBUTING.md](../../CONTRIBUTING.md)).
- `.claude/CLAUDE.md` holds the conventions for humans and agents.
