# Getting started: Kotlin Multiplatform with a JS target

Use Knotengruen from the common code of a Kotlin Multiplatform project that targets Android/JVM and Node.js (Kotlin/JS,
`js { nodejs() }`). The Maven artifacts carry Gradle module metadata with a klib variant for JS (D56); the npm packages
are not published, so a KMP consumer uses these klibs, not `knotengruen-runtime`. For a plain Node.js project see
[nodejs.md](nodejs.md); for the Android/JVM side see [getting-started-android-jvm.md](getting-started-android-jvm.md).

## 1. Dependencies

```kotlin
kotlin {
    jvm()                 // and the Android target of your choice
    js { nodejs() }
    sourceSets {
        commonMain.dependencies {
            implementation("io.github.valtechmobility:knotengruen-runtime-embed:<version>")
            implementation("io.github.valtechmobility:knotengruen-nodes-common:<version>")
            implementation("io.github.valtechmobility:knotengruen-nodes-function:<version>")
            implementation("io.github.valtechmobility:knotengruen-nodes-host:<version>")
        }
    }
}
```

Other node modules: `knotengruen-nodes-sequence`, `knotengruen-nodes-network`, and the opt-in `knotengruen-nodes-extra`
and `knotengruen-nodes-contrib` ([nodes.md](nodes.md)).

- **Versions on JS.** All targets use the baseline of [migration.md](migration.md#1-consumer-baseline) (coroutines
  1.7.3, serialization 1.7.3, kotlinx-io 0.3.5, KotlinCrypto hash 0.5.1; no kotlinx-datetime). The JS
  runtime artifacts have no Ktor dependency: `http request` uses Node's `http`/`https` modules directly, so a host may
  use any Ktor version on JS (e.g. Ktor 2.1.3 with its `node-fetch`/`ws` npm packages).
- **Compiler.** The klibs are built with Kotlin 2.0.21: klibs are not forward compatible, so a Kotlin/JS
  consumer needs Kotlin 2.0.21 or newer. `compatConsumerCheck` verifies a KMP library with `jvm()` and
  `js(IR) { nodejs(); binaries.executable(); generateTypeScriptDefinitions() }` on Gradle 8.4 / Kotlin 2.0.21
  (`samples/js-compat-consumer`): it raises none of the pinned versions and runs a flow from the klibs on Node.js.
- **Node.js** 18 or newer (D31).

## 2. Use the runtime in common code

The embedding API is the same on every target, so the code from
[getting-started-android-jvm.md](getting-started-android-jvm.md#2-android-service-embedding) works in `commonMain`;
only the platform parts differ (a file directory for `FileFlowStorage` and `userDir`, the logger). Host channels,
custom node types, the runtime clock and virtual-time tests are described in [embedding.md](embedding.md).

```kotlin
val knotengruen = Knotengruen {
    nodes(CommonNodes, FunctionNodes, HostNodes())
    userDir = dataDir                                   // a Node.js path in the JS target
    storage = FileFlowStorage(dataDir)                  // flows.json + flows_cred.json
}
// inside a coroutine (setFlows and start suspend)
knotengruen.setFlows(flowsJson)
knotengruen.start()
```

Notes for the JS target:

- A Kotlin host sees no process environment unless it passes one (`KnotengruenConfig.env`); the npm package defaults to
  `process.env`, a klib consumer does not.
- All runtimes of a Node.js process share its event loop: a CPU-bound flow delays the others.
- `FileFlowStorage` and the `localfilesystem` context store use kotlinx-io files on Node.js.

## 3. Editor (development)

The runtime artifacts contain no editor content (D48), and the admin modules (`admin-api`, `admin-embed`) are
jvm + android only (Ktor 2.1.3 has no js server): there is no editor for the JS target. To edit flows, run the
admin in a JVM or Android host (see [embedding.md](embedding.md#6-advanced-api-and-runtime-internals-d37)) and
export `flows.json` to the Node.js app. The former Node.js admin (npm `knotengruen-admin`, CLI `knotengruen`) is not part
of the repository for now.
