# knotengruen-runtime

npm package (module `:host-node-runtime`) that runs flows compatible with Node-RED® 5.0.8 inside a Node.js application,
without an HTTP admin API and editor (DECISIONS D15, D17, D55). It is the Kotlin/JS build of `runtime-embed` with all
node modules of this project (common, function, sequence, network, extra: `start`, `datetime_switch`,
`location_switch`, contrib: `throttle`, `counter`) and the `host in` / `host out` bridge nodes, as
JavaScript files with TypeScript declarations. It has no npm dependencies (time zones come from JS `Date` and `Intl`).
It contains the en-US message catalogs (texts as in Node-RED) but no editor content — node HTML, help, icons and
editor files ship in the admin artifacts (D48, checked by `:host-node-runtime:runtimeArtifactsCheck`).
The Node.js editor package `knotengruen-admin` is not part of the repository for now.
Licence Apache-2.0 (D22).

```js
const { createRuntime } = require("knotengruen-runtime");

const runtime = createRuntime({ userDir: "/var/lib/my-app", fileStorage: true, logLevel: "warn" });
runtime.on("log", (e) => console.log(`[${e.level}] ${e.message}`));
runtime.on("uncaughtError", (e) => console.error(`node ${e.nodeId}: ${e.message}`));
runtime.channel("alerts").on("message", (msg) => console.log("alert", msg.payload));

await runtime.start();                                  // runs <userDir>/flows.json
const rev = await runtime.setFlows(flowsJson);          // validates, saves and deploys
await runtime.channel("signals").send({ payload: 42 }); // → `host in` nodes with channel "signals"
await runtime.close();
```

- `createRuntime(options)` — options are Node-RED `settings.js` entries (`userDir`, `flowFile`, `flowFilePretty`,
  `contextStorage`, `functionGlobalContext`, ...) plus `fileStorage` (persist flows in `<userDir>/<flowFile>`,
  credentials unencrypted, D19), `env` (default `process.env`; an object or `false`), `logLevel` (default `"info"`)
  `hostChannelBuffer` (default 64) and `locationProvider` (for `location_switch`: a function returning
  `{lat, lng}`, `null` without a position fix, or a Promise of these; called once per message, a rejection goes to
  catch nodes; without it `location_switch` nodes fail to start), `filterStateInContext` / `counterStateInContext`
  (default `false`; `true` keeps the filter's last values / the counter's count in node context, so they survive
  restarts with a persistent default store such as `contextStorage: {default: {module: "localfilesystem"}}`),
  `httpUrlExpander` (`(url, msg) => string | Promise<string>`: expands your own placeholders in the configured URL
  of `http request` nodes per message before Node-RED's mustache rendering; `msg.url` is never passed through it; a
  throw, rejection or non-string result is a node error that catch nodes receive).
- Lifecycle: `start()`, `stop()` (stops the flows and closes the context stores like Node-RED; `start()` opens them
  again), `close()`; flows: `setFlows(flows, credentials?, type?)` → revision,
  `getFlows()` → `{flows, rev}`, `reload()`. All return Promises; `state` is `"created" | "started" | "stopped" | "closed"`.
- Flow run state (the editor's "Stop/Start flows"): `stopFlows()` / `startFlows()` (Promises) stop and start the flows
  without stopping the runtime; `flowState` is `"start" | "stop"`. With `fileStorage` the state is kept in
  `<userDir>/.config.runtime.json`, so a restarted runtime loads stopped flows without starting them. The option
  `runtimeState: {enabled, ui}` (Node-RED's setting) lets an editor host offer it in the Deploy menu.
- Events (`on(event, listener)` returns a remover; `off(event, listener)`): `status`, `debug` (what the editor's
  debug sidebar would get), `log`, `uncaughtError`, `runtime` (`flows-started`, `flows-stopped`, `deployed`,
  `missing-types`). Listeners run asynchronously; a throwing listener is reported with `console.error`.
- Errors are `Error`s with `code`: `MISSING_TYPES` (with `types`; flows using unknown node types are rejected and
  nothing is deployed, D21), `INVALID_ARGUMENT`, `INVALID_STATE` (e.g. after `close()`), `UNSUPPORTED`,
  `RUNTIME_ERROR`.
- Messages are plain objects; `Buffer`/`Uint8Array` and `Date` values are converted, other class instances and
  functions are passed by reference. Cyclic objects are rejected.

Build (JDK 11..20, `JAVA_HOME="$(tools/gradle-jdk.sh)"`): `./gradlew :host-node-runtime:npmPack` →
`host-node-runtime/build/npm/knotengruen-runtime-<version>.tgz` (version: `-Pknotengruen.npmVersion=…`, default the
project version `knotengruen.version` from gradle.properties). The JS facade lives in `src/jsMain` (root package, so CommonJS
exports are flat); event/option shapes are declared in `src/jsMain/typescript/types.d.ts`. The consumer sample in
`samples/node-consumer` installs the tarball and runs flows (`./gradlew :host-node-runtime:consumerTest`).
