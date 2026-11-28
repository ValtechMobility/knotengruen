# Getting started: Android and JVM

Run flows compatible with Node-RED® 5.0.8 inside an Android app (or any JVM application) with Knotengruen. This page
gets a runtime running and lists the toolchain requirements; [embedding.md](embedding.md) covers storage, context,
channels, custom nodes and the rest of the API, and [migration.md](migration.md) is for hosts coming from an existing
port or library.

Maven group `io.github.valtechmobility`, Kotlin packages `io.github.valtechmobility.knotengruen.*`. Artifacts are named
`knotengruen-<module>` (e.g. `io.github.valtechmobility:knotengruen-runtime-embed`): `runtime-embed` (API, pulls in
`core-runtime` + `core-model`), node modules `nodes-common`, `nodes-function`, `nodes-sequence`, `nodes-network`, `nodes-host` (host bridge), `nodes-extra` (Knotengruen's own node types, e.g. `start`; opt-in, D46),
`nodes-contrib` (ports of community node packages: `throttle`, `counter`; opt-in, D47), `admin-embed`
(editor/admin HTTP API, demo/dev use only, D15).

## 1. Add the dependencies

Maven artifacts only (D56): add `knotengruen-runtime-embed` and the node modules you need, for example
`io.github.valtechmobility:knotengruen-nodes-common`, to your module's dependencies. Check the toolchain requirements
in [section 3](#3-consumer-toolchain-requirements-d59) first.

## 2. Android service embedding

The production shape (D14) is a permanent background service; the runtime has no HTTP server and gets its flows
programmatically from the host (e.g. a cloud backend). Full example: `KnotengruenService` in [`samples/android-service`](../../samples/android-service/README.md);
condensed version in the [runtime-embed README](../../runtime-embed/README.md) ("Usage in a long-running service").

```kotlin
val dir = File(context.filesDir, "flows").absolutePath        // absolute: the process cwd on Android is "/"
val knotengruen = Knotengruen {
    nodes(CommonNodes, FunctionNodes, SequenceNodes, NetworkNodes(transport = HttpTransports.okHttp(appClient)), HostNodes())
    nodeTypes(MyConfigNode.type, MyNode.type)                      // host-specific node types (see embedding.md section 3)
    userDir = dir                                                  // localfilesystem context -> <dir>/context
    contextStorage = KgJson.parse("""{"default":{"module":"localfilesystem"}}""") as KgObject
    storage = FileFlowStorage(dir, ioContext = Dispatchers.IO)    // flows.json + flows_cred.json (plain, D19)
    logger(LogLevel.WARN) { Log.w("Knotengruen", it.message) }
}
```

Flow storage, context, lifecycle, failure handling and threading are described in
[embedding.md](embedding.md#1-flow-storage-context-and-lifecycle).

## 3. Consumer toolchain requirements (D59)

Published Android/JVM artifacts work in a library or app built with **Kotlin 2.0.21, AGP 7.4.0, Gradle 8.4, Java 8
bytecode, compileSdk 33, minSdk 31** and do not raise any of these dependencies (
Knotengruen itself is built with this toolchain):

| dependency | version our jvm/android artifacts ask for |
|---|---|
| kotlin-stdlib | 2.0.21 (built with Kotlin 2.0.21) |
| kotlinx-coroutines | 1.7.3 |
| kotlinx-serialization | 1.7.3 |
| kotlinx-io | 0.3.5 |
| KotlinCrypto hash | 0.5.1 |
| OkHttp (`nodes-network`) | strictly `[4.9.3,4.13)`, prefers 4.12.0 (an app on 4.9.3–4.12.x keeps its version, e.g. Ktor 2.1's 4.9.3; an app on OkHttp 4.13+/5.x fails resolution) |

No Ktor (D53) and no consumer keep rules. Libraries: minSdk 26, class files Java 8 (major 52, `classFileVersionCheck`),
AAR `minCompileSdk` 33. Newer versions of the kotlinx libraries in the host win (Gradle picks the highest); only the
versions above are verified. `admin-api` / `admin-embed` (the editor server, development use) are jvm + android only and use Ktor 2.1.3, so
they work next to a Ktor 2.1.3 host. The JS klibs use the same versions.

AGP 7.4's `lintVitalRelease` prints non-fatal `e: … incompatible version of Kotlin` lines for every library with Kotlin 1.9+
metadata (kotlin-stdlib 2.0.21 included); the build succeeds.

Verified by `samples/android-compat-consumer/verify.sh` / `./gradlew compatConsumerCheck` (the library's stack with
Ktor 2.1.3 and Koin 3.5.6; fails if a pinned version is raised or a class is newer than Java 8); details in
[compatibility.md](../reference/compatibility.md) "Android host".

## 4. Android demo app (editor)

`samples/android-demo` runs `Knotengruen` + `KnotengruenAdmin` (`admin-embed`) in a foreground service and serves the stock
editor from the APK assets (`AssetManagerAssetSource`, no extraction) on `127.0.0.1:1880`, shown in a WebView. For
demos and manual tests only (D15): production services don't include `admin-embed`. Editor user settings are kept via
`PrefsAdminSettingsStore`. Other hosts can use `FileAdminSettingsStore(userDir)` (Node-RED's `.config.users.json` /
`.config.runtime.json`, any platform) or their own `AdminSettingsStore`; the default keeps them in memory.

The admin has no authentication, and on Android every installed app can reach `127.0.0.1`. It therefore only accepts
requests whose `Host` header names a loopback host, the bind host or a `KnotengruenAdminConfig.allowedHosts` entry, and
whose `Origin` (if any) matches `Host` (D41b); bodies and `/comms` frames are limited to `apiMaxLength` (5 MB) and a
stalled editor connection is dropped after `commsQueueLimit` queued messages. Loopback is still not a
trust boundary against local apps — never ship `admin-embed` in production builds.

Behind a reverse proxy, add the public host name to `allowedHosts` (the proxy may forward it as `Host`, and the
browser always sends it as `Origin`) and forward websocket upgrades for `<adminRoot>/comms`. A public path prefix
that differs from `adminRoot` works: the editor uses relative URLs.

## Next steps

- [Embedding guide](embedding.md): configuration, host channels, custom nodes.
- [Migration guide](migration.md): from a hand-written port or an older embedding.
- [Node.js packages](nodejs.md) and [KMP project with a JS target](getting-started-kmp-js.md).
