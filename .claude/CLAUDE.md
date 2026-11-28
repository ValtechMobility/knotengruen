# Knotengruen — agent conventions

Knotengruen: Kotlin Multiplatform runtime for flows compatible with Node-RED 5.0.8, driven by the unmodified Node-RED editor
(project name D55).
Read `docs/project/PLAN.md` (scope, architecture) and `docs/project/DECISIONS.md` (ADRs, deferred items) before starting.
Docs layout: `docs/user/` (guides for consumers: getting started, embedding, nodes, migration), `docs/reference/` (features, compatibility, API mapping, upstream), `docs/project/` (working docs: plan, decisions, progress, backlog), `docs/superpowers/{specs,plans}`. Relative Markdown links and anchors are checked by `MarkdownLinksTest` (`:conformance-tests:jvmTest`, also in `check`): keep them valid when moving or renaming headings.

## Build & test
- Toolchain = the baseline toolchain (D59): Gradle 8.4, Kotlin 2.0.21, AGP 7.4.0, compileSdk 33. Gradle 8.4
  runs on JDK 11..20 only: `JAVA_HOME="$(tools/gradle-jdk.sh)" ./gradlew …` (the machine default JDK 21 fails).
- `./gradlew :<module>:jvmTest` — fast inner loop (use this while developing).
- `./gradlew :<module>:check :<module>:koverVerify` — merge gate (jvm + android unit (`testReleaseUnitTest`) + js node
  tests, lint; `coverageVerify` ≥80% line coverage of jvmTest from Kover 0.6.1's agent, run by both).
- `check` also runs `skippedTestsCheck`: every test skip (`@Ignore`, `assume*`, mocha `.skip`, `if (…) return@label`
  platform early-outs) needs a `path | line | reason` entry in `gradle/skipped-tests.txt`; test tasks that run zero
  tests fail; conformance tests skip only via an explicit `SkipPolicy` (testkit) — never silently.
- `./gradlew coverageByLevel` (root, not in `check`): Kover HTML/XML per test level (unit = modules' `jvmTest`,
  integration = conformance, acceptance = Cucumber, combined) under `build/reports/coverage/` with a per-module
  `summary.md` (unit includes module-local conformance runners); fails when admin-api/admin-embed are below 80 % line at
  the integration level (`INTEGRATION_LINE_MINIMUM`); runs all JVM tests, so on a busy machine run
  module `jvmTest`s in batches first.
- `./gradlew compatConsumerCheck` (Android and Kotlin/JS consumer checks of the baseline toolchain (D59):
  Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8, compileSdk 33, pinned kotlinx/Ktor 2/Koin versions; needs network; not
  in `check`): must pass before merging changes to `gradle/libs.versions.toml`, `build-logic`, or a published module's
  dependencies / public API. All targets use the catalog's baseline versions; published code is Java 8 bytecode
  (`-Xjdk-release=1.8`: no JDK 9+ API). Kotlin/JS 2.0: test names with spaces need
  `@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")`; `js("…")` code is ES5 (no `class`, arrow functions).
- Publishing (D64): a GitHub release runs `.github/workflows/publish.yml` (gate, then Maven Central via the root
  nexus publish plugin, version from the tag; a manual `dry-run` validates on the Portal and drops); publications are signed only with `-Psigning.keyId`, so local builds
  need no key; `tools/publishing/publication-check.sh` (gate step) checks signatures, sources/javadoc jars and POMs.
- Tests read repository files via testkit `RepoPaths` (`KNOTENGRUEN_REPO_ROOT`, set by Gradle); declare them with
  `testsReadRepoFiles(...)` in the module build file — never compile absolute paths into tests.
- Project name: own names are Knotengruen (Maven group `io.github.valtechmobility`, artifacts `knotengruen-<module>`,
  package root `io.github.valtechmobility.knotengruen`, `knotengruen-*` npm/editor ids, `Knotengruen*` classes,
  `knotengruen.*` plugins/properties, `KNOTENGRUEN_*` variables); no own names derived from Node-RED (use neutral names,
  e.g. `…LikeReference` for tests comparing with the reference runtime). Node-RED compatibility identifiers stay
  (`node-red` / `node-red/<set>` ids, settings keys, `RED` API, `@node-red/*`). New and headline doc statements use "Node-RED®" as an adjective in factual
  statements ("compatible with Node-RED® flows"), never hyphenated or combined, ® on first prominent use per document.
- Never run a full `./gradlew build` in parallel worktrees unless needed; scope tasks to your module(s).
- If Kotlin incremental compilation crashes ("FqNames can't be derived from DirtyData"), rerun with `-Pkotlin.incremental=false`.
- Memory hygiene: one Gradle invocation at a time per agent; never run `./gradlew --stop` (daemons are shared across worktrees and it kills other agents' builds; idle daemons exit after 15 min, `org.gradle.daemon.idletimeout`); extra Gradle builds (e.g. standalone consumer projects) use `kotlin.compiler.execution.strategy=in-process` and `-Xmx1536m`; keep the Android emulator running during an on-device phase (project AVD may use quick-boot snapshots) and shut it down when the phase ends — daemons, not the emulator, are the main memory cost.
- Hangs: wrap long Gradle/test commands in `timeout <s>` and poll their log; a test step that shows no log progress and ~0% CPU for minutes is hung — isolate it with `--tests` instead of rerunning whole module checks (mocha times out only after 60 s per test).
- Never kill processes you didn't start yourself (no `pkill -f` patterns that can match other worktrees' Gradle/test processes); stop your own by PID.
- Never start an open-ended wait loop (`until …; do sleep …; done`): always bound it, e.g. `timeout 1800 bash -c 'until …; do sleep 5; done'`, and stop any background loop you started before reporting.

## Code rules
- Style: `.editorconfig` (ktlint, intellij_idea style, max line length 120) and `detekt.yml` are the project settings — follow them. `ktlintCheck` and `detekt` fail the build (part of `check`, D45): fix findings (`./gradlew ktlintFormat` for formatting), no baselines — only for ported Node-RED test names and byte-exact fixtures use `@Suppress("ktlint:standard:max-line-length")` on that declaration with a reason; never put literal invisible characters (BOM, NBSP, zero-width, U+2028/2029, …) in Kotlin sources — write `\uXXXX` (raw strings: `${'\uXXXX'}`), `invisibleCharsCheck` enforces it; the pre-commit hook (`./gradlew installGitHooks`, once per clone) checks this and runs `ktlintFormat`; detekt suppressions only as reasoned `@file:Suppress`/`@Suppress`. No copyright headers in source files (NOTICE covers attribution). Requirement-ID (ASPICE) code comments are not required in this project.
- Package root: `io.github.valtechmobility.knotengruen`. Module `foo-bar` → package `io.github.valtechmobility.knotengruen.foo.bar`.
- Put code in `commonMain`. Platform source sets only for thin adapters behind a common interface; document why.
- Libraries: kotlinx-coroutines, kotlinx-serialization, kotlinx-io, Ktor (no Koin inside the library, D34). Ask the maintainers (orchestrator) before adding any other dependency (versions live in `gradle/libs.versions.toml` only).
- Adding npm-backed deps changes `kotlin-js-store/yarn.lock` (run `./gradlew kotlinUpgradeYarnLock`); only the orchestrator changes dependencies.
- Behaviour must match Node-RED 5.0.8. When unsure, read the reference source (`tools/reference/node_modules/@node-red/...`) or generate a golden output with the reference runtime — do not guess.
- Upstream baseline (exact commit, package versions, ported library versions) is in `docs/reference/upstream.md`; if you port anything from a different upstream version or library, record it there.
- One node type per file in `nodes-*` modules; nodes self-register via their module's registry. Do not edit other modules' files without being told.
- **Runtime artifacts carry no node UI (D48):** node HTML, help, icons, editor scripts/CSS and editor catalogs go into `<module>-editor` (`knotengruen.editor-assets`; third-party editor files via `fromNpm(...)` from the npm tarball, never copied into the repo); node texts (errors, warnings, status) go as keys into `<module>-messages` (`knotengruen.messages`, namespace = node set id) and the node calls `red.t("<namespace>:<key>")`. `runtimeArtifactsCheck` (in `check`) fails on editor content in runtime jars/AARs/klibs, the runtime npm tarball and the service APK; run the root `./gradlew runtimeArtifactsCheck` explicitly in the gate when touching node/runtime modules (the APK part is not in any library module's `check`).
- Deferred features (see `docs/project/DECISIONS.md`) must fail with a clear "unsupported: <feature>" error, never silently.
- **Definition of done includes `docs/reference/compatibility.md`:** add every unsupported feature and every behavioural divergence from Node-RED 5.0.8 your task introduces or discovers (row with Node-RED vs Knotengruen behaviour and a reference). Removing a divergence → remove/update its row.
- **Definition of done includes `docs/reference/features.md`:** every change that adds, removes or changes a user-visible feature (node option, setting, API, platform) updates its row in the public feature matrix (status yes/differs/no/deferred, link to the COMPATIBILITY row).

## Tests (TDD)
- Write the failing test first. Port the matching Node-RED `*_spec.js` cases 1:1 where they exist; keep the original test name in the Kotlin test name.
- Tests live in `commonTest` unless they need a platform.
- Acceptance tests (D39): spec first (`@acceptance` scenario in `docs/superpowers/specs/<area>.md`), then a scenario with the verbatim title in `acceptance-tests/src/test/resources/features/<area>/` and steps in `io.github.valtechmobility.knotengruen.acceptance.steps` (see `acceptance-tests/README.md`); unmerged features go to `acceptance-tests/pending.txt` with a reason. `./gradlew :acceptance-tests:check` runs them plus `acceptanceCoverageCheck`.
- `commonTest`: kotlin.test + kotest-assertions + kotlinx-coroutines-test + Turbine (Flows). JVM-only tests (`jvmTest`, `androidUnitTest`, `acceptance-tests`): JUnit 5, Truth, MockK (only at host/platform boundaries), Turbine, Cucumber (D43). Prefer the real runtime over mocks.

## Workflow (superpowers, D38)
Use the superpowers skills (brainstorming → writing-plans → subagent-driven-development, test-driven-development, systematic-debugging, requesting-code-review, verification-before-completion, finishing-a-development-branch). Project preferences that override superpowers defaults:
- **Specs** are living feature-area specs in `docs/superpowers/specs/<area>.md` (requirements, acceptance criteria, Gherkin scenarios). Brainstorming updates the affected area spec (or adds one) instead of writing a dated design doc. Scenarios marked `@acceptance` are implemented as Cucumber features in `acceptance-tests` (D39).
- **Plans** are `docs/superpowers/plans/NNN-slug.md`, numbered consecutively (NNN = ticket number); header: Status, Branch, Spec, Depends on; a Log section at the end. Keep plans short for small changes.
- **Worktrees** go in `../knotengruen-wt/NNN-slug` on branch `task/NNN-slug`; copy `local.properties` and symlink `tools/reference/node_modules` from the main checkout.
- **Working in the open (D63):** the repository is public on GitHub (`origin`); everything committed is public. No
  personal paths, internal hosts, e-mail addresses, names of people, customers or consuming projects, and no
  confidential context in code, tests, fixtures, docs or commit messages; `./gradlew publicReadinessCheck` (gate step)
  checks the generic rules. Implementers commit small steps on their task branch — never force-push, never push
  `main`, never open PRs. Merging `main` into a task branch uses `git merge main -m "chore(KNOTENGRUEN-<n>): merge main"`.
- **Gate:** the module gate plus the full repository gate of [CONTRIBUTING.md](../CONTRIBUTING.md#gate) (it ends with
  `publicReadinessCheck`).
- **Finishing:** implementers never commit to `main` or merge; the orchestrator merges with `--no-ff` after the gate passes and the code review has no open Critical/Important issues, then pushes `main`.
- Only the orchestrator edits `docs/project/PROGRESS.md` and `docs/project/DECISIONS.md`.
- **Commit message format:** `<type>(KNOTENGRUEN-<n>): <imperative summary>` (conventional commits: feat, fix, test, refactor, docs, build, chore, perf); `<n>` = plan number without leading zeros (plan 044 → `KNOTENGRUEN-44`); coordination commits use `KNOTENGRUEN-100`. Mention the module in the summary when useful.
- Report back: what was done, gate result, review verdict, open issues/questions.

## Tools
- Context7 MCP for current Ktor/kotlinx/Gradle docs. ast-grep / ripgrep for structural search.

## Node tasks (P2)
- One module per family: `nodes-common`, `nodes-function`, `nodes-sequence`, `nodes-network` (create with `knotengruen.kmp-library`, `api(project(":core-model"))`, test deps `project(":testkit")`, `project(":core-runtime")`).
- Each node type: `<Name>Node.kt` with the `KgNode` subclass and a `NodeType` (`nodeSet` = Node-RED set name, e.g. `node-red/inject`). The module's `object <Family>Nodes : NodeModule` lists the types — the only shared file; add one line per type.
- Use `red.util.evaluateNodeProperty` for typed inputs, `MessageProperty`/`KgUtil` for properties, `red.t("<key>")` for Node-RED messages (keys from `@node-red/nodes/locales/en-US/messages.json`, catalog in `core-runtime-messages`), `nodeScope` for timers (never `GlobalScope`).
- Tests: port the node's `test/nodes/core/**/<file>_spec.js` 1:1 using `NodeTestHelper(this)` in `runTest` (virtual time); list skipped cases with reasons in the area spec's "Skipped spec cases" section. Then run `ConformanceRunner` over `conformance/cases/**` for your node types: all non-skipped cases must PASS (`MatchMode.LIBRARY_ERRORS` for third-party error texts, D26; skips only via `SkipPolicy`). Add cases (+ goldens via `node tools/reference/golden.js <dir>`) for behaviour the specs don't cover.
- Admin endpoints (inject button, debug toggle) go into `NodeType.adminRoutes`.
