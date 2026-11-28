# samples/android-service

Knotengruen runtime (`:runtime-embed` + node modules + `:nodes-host`) in a long-running Android `Service`
(DECISIONS D14, D17, D18). Not published; minSdk 26, compileSdk 33, targetSdk 33.

- `KnotengruenService` — builds `Knotengruen` with `FileFlowStorage(filesDir/flows, ioContext = Dispatchers.IO)` and a
  `localfilesystem` context store in the same user directory; starts the stored flows, then deploys newer flows from the
  backend; closes the runtime in `onDestroy` (flushes the context store). `START_STICKY` restarts it after a crash.
- `FlowBackend` — stand-in for the cloud backend: `files/backend/flows.json` if present, else the bundled asset
  `backend/flows.json`; the deployed version is kept in SharedPreferences. Flows with unknown node types are rejected
  (D21) and the running flows stay.
- `VehicleSignalSimulator` — fake speed signal → host channel `vehicle.speed`. The flow remembers the last speed in
  flow context, sends `overspeed` texts to `alerts` and every value to `telemetry`; an inject node emits `heartbeat`.
  Host channels are logged to logcat (tag `KnotengruenService`, runtime log tag `Knotengruen`).

## System-app case
In production the app can be a system app started by a system component in the **user context** (on Android
Automotive the foreground user, e.g. user 10 with a headless system user). It then needs neither the foreground
notification (targetSdk 33, no foreground service type) nor an exported service: protect the service with a signature permission or
bind to it from that component, and replace `FlowBackend` with the real backend client and the simulator with the
vehicle signal source (e.g. `CarPropertyManager`). Flows and context live in the app's per-user `filesDir`.

## adb
```
U=$(adb shell am get-current-user)
SVC=io.github.valtechmobility.knotengruen.samples.service/io.github.valtechmobility.knotengruen.samples.service.KnotengruenService
adb shell am start-foreground-service --user $U -n $SVC                                   # start
adb shell am start-foreground-service --user $U -n $SVC --es action simulate --ez enabled false
adb shell am start-foreground-service --user $U -n $SVC --es action signal --ef speed 150
adb shell am start-foreground-service --user $U -n $SVC --es action sync                  # re-read backend
adb shell am stopservice --user $U -n $SVC
```

## On-device checks
`./device-check.sh <serial> <apk>` installs the APK and checks start, message flow, persistence of flows and context
across a service restart and a crash, backend updates and rejection of unknown types. It needs a debuggable APK
(`run-as`): `assembleDebug` or `assembleMinified` (R8 like release, but debuggable).

Note: like Node-RED, the `localfilesystem` store writes context every 30 s (`flushInterval`) and on close, so a crash
loses changes made since the last flush.
