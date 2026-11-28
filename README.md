# Knotengruen

Knotengruen is a Kotlin Multiplatform runtime that runs flows compatible with [Node-RED®](https://nodered.org) 5.0.8
inside Android apps, JVM applications and Node.js. It reimplements the behaviour of the Node-RED® 5.0.8 runtime and
its core nodes so that flows can run in environments where Node-RED itself cannot be embedded. Apache-2.0, see
[LICENSE](LICENSE) and [NOTICE](NOTICE).

**Editor:** for development and debugging, Knotengruen's admin (`admin-embed`, jvm and Android only) serves the
unmodified Node-RED® 5.0.8 editor from its npm packages. The editor therefore shows the Node-RED name and logo;
Knotengruen is not affiliated with the Node-RED project (see the [disclaimer](#disclaimer)). Production embeddings run
flows without the editor.

## Status

Early `0.x` releases: the API may still change between minor versions until `1.0`. Releases are published to Maven
Central (see [Quick start](#quick-start)). What is supported, what
differs from Node-RED and what is missing is listed in [docs/reference/features.md](docs/reference/features.md) and
[docs/reference/compatibility.md](docs/reference/compatibility.md).

## What runs and what does not

Knotengruen runs a **subset** of Node-RED® flows. It is not a drop-in replacement: most published flows use nodes it
does not have.

- **Supported:** 24 of the 50 core node types of Node-RED 5.0.8 (inject, debug, complete, catch, status, link in/out/call,
  comment, junction, switch, change, range, template, delay, trigger, rbe (filter), split, join, sort, batch, http
  request and the config/unknown helpers), plus the contrib nodes throttle and counter and Knotengruen's own nodes.
- **Not available:** the **function** node (no JavaScript), **JSONata** expressions (typed inputs, change/switch rules,
  join reduce, sort by expression), exec, mqtt, http in/response, websocket, tcp, udp, the csv/html/json/xml/yaml
  parsers and the file nodes. `tls-config` and `http proxy` load but requests using them fail.
- **Effect on a flow:** a flow with a missing node type does not start (Node-RED behaves the same); the embedding API
  rejects it with `MissingTypesException`. A JSONata expression fails like an invalid expression in that node
  (`unsupported: jsonata`).

Many flows shared on flows.nodered.org use a function node or other missing nodes and do not run unchanged. Flows
written for Knotengruen's node set behave like they do on Node-RED; details in
[features](docs/reference/features.md#nodes) and [compatibility](docs/reference/compatibility.md#2-unsupported-features).

## Supported platforms

- **Android** (embedded in an app or background service), consumer toolchain Kotlin 2.0.21, AGP 7.4.0, Gradle 8.4,
  Java 8 bytecode, compileSdk 33, minSdk 31 (libraries: minSdk 26)
- **JVM** applications
- **Kotlin/JS on Node.js** 18 or newer (Kotlin Multiplatform projects with `js { nodejs() }`, and the
  `knotengruen-runtime` npm package built from this repository)

The editor/admin modules are jvm and Android only. Native targets are not available. Details:
[features](docs/reference/features.md#platforms-and-packaging).

## Quick start

Knotengruen is published to Maven Central (group `io.github.valtechmobility`, artifacts `knotengruen-<module>`); the
npm package is not published (D56, see [DECISIONS](docs/project/DECISIONS.md)). Add the embedding API and the node
modules you need:

```kotlin
dependencies {
    implementation("io.github.valtechmobility:knotengruen-runtime-embed:0.1.0")
    implementation("io.github.valtechmobility:knotengruen-nodes-common:0.1.0")
    implementation("io.github.valtechmobility:knotengruen-nodes-function:0.1.0")
    implementation("io.github.valtechmobility:knotengruen-nodes-sequence:0.1.0")
}
```

To build from source, see [CONTRIBUTING.md](CONTRIBUTING.md#build-prerequisites).

**Android and JVM** (full guide: [getting started](docs/user/getting-started-android-jvm.md)):

```kotlin
val knotengruen = Knotengruen {
    nodes(CommonNodes, FunctionNodes, SequenceNodes)
    userDir = dir                                // absolute directory; on Android e.g. filesDir
    storage = FileFlowStorage(dir)               // flows.json + flows_cred.json
}
// inside a coroutine
knotengruen.setFlows(flowsJson)
knotengruen.start()
```

Dependencies: `knotengruen-runtime-embed` plus the node modules you need (`knotengruen-nodes-common`, ...). The
Android service shape is in [`samples/android-service`](samples/android-service/README.md), the demo app with the editor
in [`samples/android-demo`](samples/android-demo/README.md).

**Kotlin Multiplatform with a JS target:** the same API in `commonMain`, the Maven artifacts carry a klib variant for
JS, see [getting started: KMP with JS](docs/user/getting-started-kmp-js.md).

**Node.js:** a plain Node.js project can use the `knotengruen-runtime` npm package, which you build from this
repository, see [Node.js packages](docs/user/nodejs.md) and
[`host-node-runtime`](host-node-runtime/README.md).

## Disclaimer
Kotlin Multiplatform port based on Node-RED (Apache 2.0). Not affiliated with, endorsed by or sponsored by the
Node-RED project or its trademark holder.

Provided as is, without warranty or support commitment.

- It is not a competitor to or replacement for Node-RED; it exists to run flows compatible with Node-RED in
  environments where Node-RED itself cannot be embedded.
- There is no commitment to maintenance, updates or responses, and no guarantee that this repository or its
  published artifacts remain available.

## Licence
Apache License 2.0 ([LICENSE](LICENSE)). Copyright 2026 Valtech Mobility GmbH. [NOTICE](NOTICE) credits Node-RED and
the third-party works whose code was ported (their licence texts: [THIRD-PARTY-LICENSES](THIRD-PARTY-LICENSES)); the
editor modules also carry the licences of the files they bundle (Leaflet, leaflet-geoman, contrib editor files). Every
published jar, AAR, klib and npm tarball contains these files (`legalFilesCheck`). Inventory of all third-party
sources and dependency licences: [docs/LICENSES.md](docs/LICENSES.md). The location_switch editor map loads OpenStreetMap tiles
by default (configurable tile server).

## Documentation
**Using Knotengruen**
- [Getting started: Android and JVM](docs/user/getting-started-android-jvm.md) — dependencies, toolchain requirements, the service shape, the demo app
- [Getting started: Kotlin Multiplatform with a JS target](docs/user/getting-started-kmp-js.md) — klibs, Node.js
- [Embedding guide](docs/user/embedding.md) — storage, context, lifecycle, host channels, custom nodes, time and virtual-time tests
- [Node.js packages](docs/user/nodejs.md) — the `knotengruen-runtime` npm package
- [Nodes](docs/user/nodes.md) — node modules and where each is documented
- [Migration guide](docs/user/migration.md) — from an existing port or library: consumer baseline, fixes, clock API, step by step

**Reference**
- [Features](docs/reference/features.md) — what is supported, what differs, what is not available
- [Compatibility](docs/reference/compatibility.md) — unsupported features and divergences from Node-RED 5.0.8
- [API mapping](docs/reference/api-mapping.md) — every Node-RED 5.0.8 API item and its Knotengruen counterpart
- [Upstream baseline](docs/reference/upstream.md) — exact upstream commit and versions
- [Specs](docs/superpowers/specs/) — living feature specs (requirements, acceptance criteria, scenarios)

**Project**
- [Decisions](docs/project/DECISIONS.md), [plan](docs/project/PLAN.md), [progress](docs/project/PROGRESS.md), [backlog](docs/project/BACKLOG.md)

## Contributing, security, conduct
- [CONTRIBUTING.md](CONTRIBUTING.md) — development setup, gate, test-driven workflow, commit format
- [SECURITY.md](SECURITY.md) — reporting vulnerabilities; the admin API has no authentication
- [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
