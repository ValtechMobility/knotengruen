# Node.js packages

Knotengruen also runs on Node.js (Kotlin/JS build, D56: the npm packages are built from this repository and not
published to a registry; use the Maven artifacts or build the packages yourself). For a Kotlin Multiplatform project with a
JS target see [getting-started-kmp-js.md](getting-started-kmp-js.md).

- `knotengruen-runtime` (npm): the Kotlin/JS build of runtime-embed with all node modules and the host nodes —
  `createRuntime(options)`, Promise-based lifecycle, `channel(name)`, events. Custom node types are Kotlin-only.
  No npm dependencies (D61); ships unminified (D33). Contains the message catalogs but no editor content
  (D48: the node sets' HTML, help, icons and editor files are in the admin artifacts). See host-node-runtime README.
- The Node.js editor (`knotengruen-admin` with `startAdmin` and the CLI `knotengruen`) is removed
  (the admin modules are jvm + android only, on Ktor 2.1.3) and not part of the repository for now; use
  the admin in a JVM or Android host and export `flows.json` instead.
- All runtimes of a Node.js process share its event loop: a CPU-bound flow delays the others (as in Node-RED).
- Requires Node.js >= 18 (D31).

Details: [`host-node-runtime/README.md`](../../host-node-runtime/README.md).
