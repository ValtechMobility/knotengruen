# Backlog (not scheduled)

Ideas that are not scheduled. Nothing here is worked on until the maintainers approve it. Approved items become plans
in `docs/superpowers/plans/` (and spec updates) and rows in `docs/project/PROGRESS.md`. Item IDs are stable (B1–B4
were implemented or dropped).

| # | Item | Source (npm, checked 2026-10-17) | Licence | Notes |
|---|---|---|---|---|
| B5 | JSONata (lowest priority) | jsonata-js as used by Node-RED 5.0.8 (see docs/reference/upstream.md) | MIT | Unlocks the `jsonata` typed input (switch/change/inject), join reduce, sort by expression, debug expression output. Options evaluated 2026-10-18: (A) platform engines — npm `jsonata` on Node.js + `jsonata-java` on JVM/Android, spike first to check fidelity against the official suite; (B) own commonMain port on the D5 parser (largest); (C) subset. Until then: `unsupported: jsonata` (docs/reference/compatibility.md) |
| B6 | Dynamic http client supply (idea, unapproved) | idea: client configuration that changes at run time | – | Accept `StateFlow<OkHttpClient>` (or a provider) in `HttpTransports.okHttp`; each request uses the latest client, in-flight requests finish on the old one, derived clients/limits rebuilt on change. Clarify what else such a configuration maps (network binding, headers, certs) — interceptors or a custom `HttpTransport` may already cover per-request needs |
| B7 | `KgJson.toJsonElement(value)` (idea, not now) | – | – | Direct KgValue → kotlinx `JsonElement` with JSON.stringify semantics (undefined dropped, Buffer/Date encoding); additive core-model API (D9). Workaround: `Json.parseToJsonElement(KgJson.stringify(msg))` |
| B8 | Decouple value source from the custom switch nodes (idea, discussed 2026-10-18, not approved) | nodes-extra (`datetime_switch`, `location_switch`) | – | Node-RED style separates "where the value comes from" from "what to do with it". Proposal: (1) both switches get a typed input "check against" with default `current time` / `current location` plus `msg.`/`flow.`/`global.`/`env` (time as epoch ms or ISO string, interpreted in the node's zone; location as `{lat, lng}`); (2) a small `location` node that asks the `LocationProvider` and writes `{lat, lng}` to a configurable property (no fix → drop or pass through, configurable); no dedicated time node (inject/change "timestamp" exist). Benefits: value visible in debug, deterministic tests/replay, one provider call shared by several switches, reuse for reporting. Costs: two nodes for the common case if users opt in, stale values after delays (hence default stays "now at the switch"). Compatibility: existing datetime_switch configs carry an unused `property: "payload"` — the new field needs its own name (e.g. `input`/`inputType`), missing = current time/location, so old flows keep their behaviour. Effort: small additions to both switches + one small plan for the `location` node |

## Towards 1.0

Open items before `1.0` (Maven artifacts only, D56). **(decision)** needs the project owner.

**Public API and compatibility**
- [ ] Review the public API of every published module (`runtime-embed`, `core-model`, `core-runtime`, `nodes-*`,
      `*-messages`, `*-editor`, `admin-api`, `admin-embed`): remove or mark internal what hosts should not use
      (e.g. `ContextStoreList`, `ContextInspector` are marked "internal API" but public), consistent naming, KDoc on
      every public declaration.
- [ ] Config classes that will grow get binary-stable shapes: `AdminConfig` and other public `data class` configs
      (`KnotengruenConfig`, `KnotengruenAdminConfig`, …) — adding a parameter changes the constructor and `copy`
      signatures. Builder/DSL or non-data classes with defaults. **(decision on the style)**
- [ ] Binary-compatibility check in the gate after the release (ABI dump per module, fails on unintended changes).
- [ ] Stability promise per module (stable / experimental opt-in annotation for e.g. admin internals). **(decision)**
- [ ] Consumer check (`compatConsumerCheck`) against the published artifacts from the release repository, not only
      the local build.
- [ ] Node.js admin (`host-node-admin`, npm `knotengruen-admin`, CLI) is not part of the repository for now: decide
      whether to restore it.

**Versioning, build and publishing**
- [x] Version scheme: SemVer, first version `0.1.0`; release notes are GitHub-generated (D64).
- [x] Version from the git tag: the release workflow passes the tag without the leading `v` as
      `-Pknotengruen.version`; `gradle.properties` keeps the development `-SNAPSHOT` version (D64).
- [x] CI pipeline: GitHub Actions run the gate in batches on pushes to `main`, pull requests and before publishing
      ([.github/workflows/gate.yml](../../.github/workflows/gate.yml), D64).
- [ ] CI: an Android emulator job for the `samples/android-service` device check.
- [x] Publishing: a GitHub release publishes the Maven artifacts signed to Maven Central (sources and empty javadoc
      jars, POM licence/SCM/developers; [.github/workflows/publish.yml](../../.github/workflows/publish.yml),
      D64). The npm package `knotengruen-runtime` is not published
      (D56).
- [ ] Release notes generated from conventional commits.

**Licences**
- [x] Release gate: `./gradlew licenceInventoryCheck` (generated dependency licences in LICENSES.md up to date).

**Security**
- [ ] Admin API: no authentication (`adminAuth` not supported) — documented in `SECURITY.md`; review the
      `allowedHosts`/`Origin` checks and `apiMaxLength` defaults.
- [ ] Credentials are stored unencrypted (D19): document the host's responsibility prominently (`SECURITY.md` has
      the note).
- [ ] Dependency audit (Ktor, OkHttp range [4.9.3,4.13), kotlinx) and a security review of the admin and http
      request code paths.

**Quality**
- [ ] Coverage: integration ≥ 80 % for admin-api / admin-embed is enforced by `coverageByLevel`; acceptance coverage
      is reported only — document the gaps.
- [ ] Known flakes resolved or quarantined with reasons (nodes-network https response order, conformance http under
      load).
- [ ] On-device check on the project AVD with the release build (R8) of `samples/android-service`.
- [ ] Performance smoke test (message throughput, memory) on Android and Node.js with documented numbers.

**Documentation**
- [ ] docs/user/embedding.md, docs/reference/compatibility.md, docs/reference/features.md up to date; API docs
      (Dokka) published.
- [ ] Sample apps build against the published artifacts (not project dependencies).
