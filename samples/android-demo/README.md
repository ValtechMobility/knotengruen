# samples/android-demo

Knotengruen runtime + the stock Node-RED® 5.0.8 editor in one Android app, for demos, development and manual tests
(DECISIONS D15). The editor is served unmodified, so it shows the Node-RED name and logo (see the
[disclaimer](../../README.md#disclaimer)).
Not published; the production use case is `samples/android-service` (no editor, no HTTP server).

- `EditorService` — foreground service running `Knotengruen` (all node modules + host nodes, `FileFlowStorage` and a
  `localfilesystem` context store in `files/flows`) and `KnotengruenAdmin` on `http://127.0.0.1:1880/` (loopback only).
  Messages sent by a `host out` node on channel `demo` are logged (logcat tag `KnotengruenDemo`, runtime log tag
  `Knotengruen`). The foreground service keeps the server reachable while another app (external browser) is in front.
- `AssetManagerAssetSource` — admin-api `AssetSource` over the APK assets: the editor files are streamed from the APK
  with `AssetManager.open`, directory listings use `AssetManager.list`; nothing is extracted.
- `PrefsAdminSettingsStore` — the editor's user settings and update-notification answer in SharedPreferences.
- `MainActivity` — the editor in a WebView (JavaScript + DOM storage), "Open in browser" (on Android Automotive
  there is no browser; the intent opens the system Link Viewer with a QR code) and "Stop" (stops the service).
- `res/xml/network_security_config.xml` — cleartext HTTP only for `127.0.0.1`/`localhost` (the WebView honours it);
  everything else, e.g. http request nodes, stays HTTPS-only.

## Editor assets
The Gradle task `stockEditorAssets` copies what admin-api reads from `tools/reference/node_modules/@node-red`
(run `npm ci` in `tools/reference` first) into generated assets — not committed:
`editor-client/{public,templates,locales}` and `nodes/{core/*/*.html, core/common/lib/debug, locales, icons}`
(34.8 MB uncompressed, ~9.8 MB compressed in the APK).

## Build, run, check
```
./gradlew :samples:android-demo:assembleDebug        # or assembleRelease / assembleMinified (R8)
adb install -r -g samples/android-demo/build/outputs/apk/debug/android-demo-debug.apk
adb shell am start --user $(adb shell am get-current-user) -n io.github.valtechmobility.knotengruen.samples.demo/io.github.valtechmobility.knotengruen.samples.demo.MainActivity
adb forward tcp:18833 tcp:1880                       # editor in the host browser: http://127.0.0.1:18833/
./samples/android-demo/device-check.sh <serial> <apk> [host port]
```
`device-check.sh` installs and launches the app, forwards a host port and checks HTTP 200 for `/`, `/settings`,
node HTML, an icon, editor/monaco JS, locales and the debug view, deploys inject → debug + host out over `/flows`
(message observed in logcat) and that the flows survive an app restart. It needs no `run-as`, so release APKs work.
