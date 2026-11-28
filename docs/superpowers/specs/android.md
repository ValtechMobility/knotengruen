# Android host: service sample, editor demo app, consumer compatibility
- **Modules:** `samples/android-service`, `samples/android-demo`, `samples/android-compat-consumer` (standalone build);
  build conventions `knotengruen.android-app`, `knotengruen.kmp-library` (Android/JVM publishing); Android parts of `nodes-network`
- **Decisions:** D14, D15, D16, D21, D27, D32, D36, D59

## Scope
How the KMP artifacts run on Android (e.g. a long-running system app with a permanent
background service, D14):
- `samples/android-service`: production-shaped `Service` embedding `Knotengruen` (FileFlowStorage + `localfilesystem`
  context in `filesDir`, flows from a stand-in backend, host channels), checked on device by `device-check.sh`.
- `samples/android-demo`: runtime + `KnotengruenAdmin` in a foreground service, stock editor served from APK assets via
  `AssetManagerAssetSource`, shown in a WebView; editor settings in `PrefsAdminSettingsStore` (D15).
- Consumer compatibility (D32): published artifacts work with the baseline toolchain without raising
  its dependencies, verified by `samples/android-compat-consumer/verify.sh` and on device.
- On-device testing on the project AVD `knotengruen-aaos-33` only (D16).
- Not here: the embedding API semantics (`embedding-api.md`), http request behaviour (`nodes-network.md`), publishing
  mechanics and toolchain settings (`build-and-quality.md`).

## Requirements
- **R-ANDROID-1** The published Android/JVM artifacts build into a library or app
  with **Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8, compileSdk 33, minSdk 31** (debug and R8 release; AGP 7.4's own aapt2, no
  `android.aapt2FromMavenOverride`), passing `checkAarMetadata`: AAR `minCompileSdk` ≤ 33, Java 8 bytecode, Kotlin metadata readable by Kotlin 2.0, library `minSdk` 26, no consumer keep
  rules needed; next to the library's kotlinx-coroutines 1.7.3, kotlinx-serialization 1.7.3, kotlinx-datetime
  0.6.0-RC.2, kotlinx-io 0.3.5, KotlinCrypto hash 0.5.1, Ktor 2.1.3, Koin 3.5.6 and OkHttp 4.12.0 none of these is
  raised (`admin-api` / `admin-embed` are jvm + android only on Ktor 2.1.3, usable next to a Ktor 2.1.3 host, but not
  part of the check).
- **R-ANDROID-2** `nodes-network` requires OkHttp strictly `[4.9.3,4.13)`, preferring 4.12.0 (amends D32): an
  app on 4.9.3–4.12.x keeps its version (e.g. the 4.9.3 a Ktor 2.1 OkHttp engine brings), one on an older 4.x gets
  4.12.0, an app on 4.13+/5.x fails dependency resolution. The jvm tests also run with 4.9.3
  (`nodes-network:jvmTestOkHttpMinimum`).
- **R-ANDROID-3** A host can pass its own `OkHttpClient` (`NetworkNodes(transport = HttpTransports.okHttp(appClient))`);
  on device its network binding (socket factory, DNS), interceptors, connection specs and trust apply to http request
  traffic; TLS 1.3 works (D27).
- **R-ANDROID-4** http request honours the app's network security config: cleartext `http://` is blocked unless the
  app allows it (error `CLEARTEXT communication to <host> not permitted by network security policy`); trust follows
  the config's anchors/pins.
- **R-ANDROID-5** A long-running service embedding `Knotengruen` with `FileFlowStorage` and `localfilesystem` context in
  an absolute `filesDir` path starts the stored flows, deploys newer backend flows, survives a service restart and a
  process crash (`START_STICKY`) with flows and flushed context restored, and keeps running flows when backend flows
  use unknown types (D21).
- **R-ANDROID-6** The service closes the runtime in `onDestroy` and awaits it, so the `localfilesystem` store is
  flushed before a new instance uses the directory. The samples cancel their own work first (no deploy holds the
  lifecycle lock), set `nodeCloseTimeout` (5 s) below their close wait (10 s), so a slow node cannot outlast the
  wait, and catch exceptions from `close()`; a wait that still expires leaves a closed runtime (R-EMBED-2a).
- **R-ANDROID-11** The service never crashes on runtime or backend failures: its scope has a
  `CoroutineExceptionHandler`, `start()`, every sync/deploy and every command are guarded with `catch (e: Exception)`
  (cancellation rethrown) and reported, and the service stays alive so a later backend sync can repair the state
  (no `START_STICKY` crash loop). After a failed start, valid backend flows start without another `start()`
  (R-EMBED-6a).
- **R-ANDROID-7** The demo app serves the stock 5.0.8 editor directly from APK assets (no extraction) on
  `127.0.0.1:1880` only; the editor works in a WebView (cleartext allowed for loopback only) and in a host browser via
  `adb forward`; deploys, inject button and debug sidebar work; deployed flows and editor settings survive an app
  restart.
- **R-ANDROID-8** Editor assets are copied at build time from `tools/reference/node_modules` (Gradle task
  `stockEditorAssets`), never committed.
- **R-ANDROID-9** Production services need no `admin-embed` and no HTTP server (D14, D15); the Android glue is a few
  lines in the host (no `:host-android` module).
- **R-ANDROID-10** On-device checks use only the project AVD `knotengruen-aaos-33` (android-33 automotive x86_64, headless,
  foreground user 10); other AVDs on the machine are never used or modified; the emulator is shut down after a phase.

## Acceptance criteria
- [x] `samples/android-compat-consumer/verify.sh` green: publish to `build/repo`, `checkAarMetadata`, debug + R8
      release APKs with the consumer toolchain; OkHttp constraint checked (4.11.0 → 4.12.0, 5.5.0 rejected).
- [x] Consumer APK on `knotengruen-aaos-33`: `https://example.com/` 200 over TLSv1.3 with the app client, loopback admin
      `/settings` 200, `http://example.com/` CLEARTEXT error (logcat tag `KnotengruenConsumer`).
- [x] `samples/android-service/device-check.sh <serial> <apk>`: ALL CHECKS PASSED with debug and minified APKs.
- [x] `samples/android-demo/device-check.sh <serial> <apk>`: all PASS for debug, minified and release APKs.
- [x] `./gradlew :samples:android-service:assembleRelease :samples:android-demo:assembleDebug` build.
- [x] Divergences in docs/reference/compatibility.md §3 "Android host".
- Not part of the Cucumber suite (D39: JVM only); the embedding behaviours the service relies on are `@acceptance`
  scenarios in `embedding-api.md`.

## Scenarios
```gherkin
Feature: Android consumer toolchain

  Scenario: An app with the baseline toolchain consumes the artifacts
    Given the Knotengruen artifacts published to build/repo
    And a standalone app with Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8, compileSdk 33 and minSdk 31
    And the library's own kotlinx, KotlinCrypto, Ktor 2.1.3, Koin 3.5.6 and OkHttp 4.12.0 dependencies
    When the app depends on runtime-embed, the node modules and nodes-host
    Then none of the library's dependency versions is raised and Knotengruen brings only Java 8 classes
    And checkAarMetadata, the debug build and the R8 release build succeed without consumer keep rules
    # covered by: samples/android-compat-consumer/verify.sh

  Scenario Outline: OkHttp version alignment
    Given the consumer app requests okhttp <requested>
    Then dependency resolution <result>
    # covered by: samples/android-compat-consumer/verify.sh (4.9.3: okHttp49RuntimeClasspath)

    Examples:
      | requested | result                      |
      | 4.9.3     | keeps 4.9.3                 |
      | 5.5.0     | fails with a constraint error |

  Scenario: The app's own OkHttpClient carries flow traffic
    Given the consumer app passes its network-bound OkHttp 4.12 client with interceptors and TLS 1.3 + cleartext specs
    When a flow requests "https://example.com/"
    Then the response status is 200 over TLSv1.3 and the app's network interceptor saw the request
    When a flow requests "http://example.com/"
    Then msg.payload is "RequestError: CLEARTEXT communication to example.com not permitted by network security policy"
    # covered by: consumer app on knotengruen-aaos-33 (logcat KnotengruenConsumer); HostClientTest on jvm/android host

Feature: Background service embedding (production shape)

  Background:
    Given the android-service APK installed for the foreground user on knotengruen-aaos-33

  Scenario: The service runs the backend flows
    When the service is started
    Then the bundled backend flows are deployed and the inject heartbeat is logged
    And a simulated speed sent to "vehicle.speed" reaches "alerts"/"telemetry" and updates flow context
    # covered by: samples/android-service/device-check.sh

  Scenario: Flows and context survive a restart and a crash
    Given the service ran and stored flows.json and context/<flow>/flow.json
    When the service is stopped and started again
    Then the stored flows run with the persisted context
    When the process crashes
    Then START_STICKY restarts the service with the stored flows
    # covered by: samples/android-service/device-check.sh

  Scenario: Backend flows with unknown types are rejected
    Given running flows
    When the backend delivers flows with an unknown node type and a sync is requested
    Then the update is rejected and the running flows keep running
    # covered by: samples/android-service/device-check.sh

  Scenario: The service survives start and deploy failures
    Given stored flows that fail to start (unknown types, invalid context file) or a backend that fails
    When the service starts and syncs
    Then the failure is logged and the service keeps running
    And a later valid backend sync starts the flows
    # covered by: embedding-api `Flows deployed after a failed start run without another start`; the sample's
    # error handling is code-reviewed and compiled (`:samples:android-service:compileDebugKotlin`), not device-tested

Feature: Editor demo app

  Scenario: The editor is served from APK assets
    Given the android-demo app started and host port 18833 forwarded to 1880
    Then "/", "/settings", node HTML, an icon, editor JS, monaco, locales and the debug view answer 200
    And a missing asset answers 404
    # covered by: samples/android-demo/device-check.sh

  Scenario: Deploys from the editor run and survive an app restart
    When inject -> debug + host out ("demo") is posted to "/flows"
    Then the host channel message appears in logcat
    When the app is restarted
    Then the stored flows run again and the editor remembers the update-notification answer
    # covered by: samples/android-demo/device-check.sh; manual WebView/Playwright check
```

## Out of scope / deferred
- Encrypted credential files (D19), `tls-config` / proxy (D12) — COMPATIBILITY §2.
- Instrumented on-device test suite (only adb scripts and manual checks today); release publishing to a Maven
  repository (PROGRESS "release pipeline", DECISIONS "Deferred": Git remote / CI).
- Platform signing / system-app installation of the samples (modelled in the service README only).

## Divergences
See docs/reference/compatibility.md §3 "Android host" (consumer toolchain, http engine, host-supplied client, cleartext, trusted
CAs, relative paths, editor on Android, threads) and §1 "Supported scope" (several runtimes per process).
