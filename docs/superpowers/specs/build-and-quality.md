# Build, quality gates, conformance infrastructure, licensing and upstream baseline
- **Modules:** `build-logic` (conventions `knotengruen.kmp-library`, `knotengruen.js-package`, `knotengruen.android-app`, `knotengruen.lint`,
  `knotengruen.coverage-report`, `knotengruen.editor-assets`, `knotengruen.messages`, `runtimeArtifactsCheck`, `legalFilesCheck`,
  `licenceInventory`), `testkit` (`ConformanceRunner`, `FlowConformanceTest`, `SubflowConformanceTest`),
  `conformance-tests`, `conformance/**`, `tools/reference/**`, `tools/corpus/**`, `gradle/libs.versions.toml`, `LICENSE`,
  `NOTICE`, `THIRD-PARTY-LICENSES`, `docs/reference/upstream.md`, `docs/LICENSES.md`
- **Decisions:** D1, D3, D5, D9, D10,
  D22, D25, D26, D28, D31, D33, D38, D39, D43, D45, D48, D59

## Scope
Everything that keeps the project buildable, comparable to Node-RED 5.0.8 and releasable:
- Toolchain and targets (Gradle 8.4, Kotlin 2.0.21, AGP 7.4.0, compileSdk 33; `jvm` dev/test, `android`, `js(nodejs)`; D1, D3),
  published-artifact compatibility settings (D59), local Maven publishing (D55).
- Merge gate: per-module `check` (jvm + android host + js node tests) + `koverVerify` (≥ 80 % line coverage).
- Lint: ktlint + detekt, fail the build on findings (D45), user's `.editorconfig` / `detekt.yml` (D31); `explicitApi()`.
- Differential conformance: case/golden format, `tools/reference/golden.js` (reference Node-RED 5.0.8 + test helper),
  corpus and coverage matrix, `ConformanceRunner`, the aggregate `conformance-tests` module, expected-failure
  allowlist, http(s) test server.
- Licensing and attribution (D22), upstream baseline (`docs/reference/upstream.md`), workflow conventions (commit format, D38).
- Not here: node behaviour (node specs), Android consumer checks (`android.md`), npm packaging (`nodejs-packages.md`).

## Requirements
- **R-BUILD-1** Versions are pinned only in `gradle/libs.versions.toml`; new dependencies need maintainer approval
  (pre-approved list D28); npm-backed dependency changes update `kotlin-js-store/yarn.lock`.
- **R-BUILD-2** Shared modules build for `jvm`, `android` and `js(nodejs)` with logic in `commonMain`; platform source
  sets only hold thin adapters behind common interfaces.
- **R-BUILD-3** Published Android/JVM artifacts use Java 8 bytecode (`jvmTarget`
  1.8, `-Xjdk-release=1.8`; `classFileVersionCheck` in `check` fails on class files newer than major 52), Kotlin
  Kotlin 2.0 (the compiler itself is 2.0.21, no language/API override), `kotlin-stdlib` 2.0.21 in their POMs, AAR
  `compileSdk`/`minCompileSdk` 33, `minSdk` 26. All targets (jvm, android, js) use the baseline from
  the catalog (kotlinx-coroutines and -serialization 1.7.3, kotlinx-io 0.3.5, KotlinCrypto 0.5.1; no kotlinx-datetime,
  D61; test libraries kotest 5.8.1, Turbine 0.13.0, MockK 1.13.11, Cucumber 6.11.0), so they raise
  none of its versions; there are no per-target js versions. Klibs are not forward compatible: a Kotlin/JS consumer
  needs Kotlin 2.0.21+ (`samples/js-compat-consumer`, R-BUILD-22). Build plugins: Kover 0.6.1 (IntelliJ engine
  1.0.708), ktlint Gradle plugin 12.1.0 / ktlint 1.1.1, detekt 1.23.5. Gradle 8.4 runs only on JDK 11..20
  (`JAVA_HOME="$(tools/gradle-jdk.sh)" ./gradlew …`); libraries still compile with a JDK 21 toolchain and Java 8
  bytecode. The admin modules (`admin-api`, `admin-embed`) are jvm + android only, on Ktor 2.1.3 (no js server).
- **R-BUILD-4** All library modules except `testkit` and `conformance-tests` publish to the file repository
  `<root>/build/repo` as `io.github.valtechmobility:knotengruen-<module>:<knotengruen.version>` (R-BUILD-30) with an Apache-2.0 POM licence and `LICENSE` + `NOTICE`
  under `META-INF/io.github.valtechmobility.knotengruen/<module>/` (D22, D55); published modules use `explicitApi()`.
- **R-BUILD-5** Merge gate per touched module: `./gradlew :<m>:check :<m>:koverVerify` green — tests on jvm, android
  (`testReleaseUnitTest`) and js node, ≥ 80 % line coverage on JVM (`coverageVerify`, run by both tasks) (generated serializers, bundled editor files and test path constants
  excluded). JS-only modules run `check` without Kover.
- **R-BUILD-6** `./gradlew coverageReport` writes the merged report `build/reports/kover/report.xml` (line, branch,
  instruction; Kover 0.6.1 has no merged-report tasks); `detektCollect` gathers detekt reports per module.
- **R-BUILD-7** ktlint (with the committed `.editorconfig`) and detekt (`detekt.yml`, production sources) run on every
  module incl. samples and npm modules; findings fail `check` (D45: `ignoreFailures = false`); findings
  are fixed, not baselined (no baseline files); ported Node-RED test names / byte-exact fixtures use a declaration-level `@Suppress("ktlint:standard:max-line-length")` with a reason; detekt suppressions are file- or function-level with a reason, and numbers
  are named constants except in ported algorithm/table files.
- **R-BUILD-8** Conformance cases (`conformance/cases/**/*.case.json`) describe flow + credentials + steps; their
  goldens (`*.golden.json`: captured `helper` messages + errors, `_msgid` removed) are produced only by the reference
  Node-RED 5.0.8 via `node tools/reference/golden.js <dir>` and committed.
- **R-BUILD-9** The Kotlin `ConformanceRunner` runs each case against the KMP runtime and compares with the golden:
  Node-RED catalog error texts exactly; third-party-originated texts (V8 JSON/RegExp, js-yaml, got) by prefix +
  presence (`MatchMode.LIBRARY_ERRORS`, D26). Cases using deferred features are SKIP with a reason, never silently
  dropped. `LIBRARY_ERRORS` relaxes only the library-originated remainder of a text: the error must still be present
  at the same place (same message / same reporting node, paired per location), carry the same prefix from the Node-RED side and
  a non-empty remainder. The runner releases the runtime of a case also when the case throws.
- **R-BUILD-10** `conformance-tests` registers all node modules with the real runtime and runs every case on jvm,
  android host and node; all non-skipped cases PASS except entries of `conformance/expected-failures.json` (reason,
  follow-up, optional `targets`); an allowlisted case that passes fails the run (UNEXPECTED_PASS), and so does an
  allowlist key that matches no case file or names an unknown target (stale entry).
- **R-BUILD-11** http request cases run against `tools/corpus/http-test-server.js` (http + https with a test-only
  CA), started by a Gradle `BuildService` on free ports and stopped at build end (also on failure); if it cannot
  start, the http cases FAIL with the reason (never SKIP).
- **R-BUILD-12** Each run writes `build/conformance-summary/<target>.json` and the merged
  `build/conformance-summary.json`; `tools/corpus/analyse.js` turns corpus analysis + summary into
  `conformance/coverage-matrix.md` (node type × variant, case counts, KMP result per target).
- **R-BUILD-13** Corpus flows record provenance and licence in `conformance/corpus/SOURCES.md`; flows containing
  credentials or tokens are excluded.
- **R-BUILD-14** `NOTICE` credits Node-RED and every ported third-party library; all Knotengruen artifacts are
  Apache-2.0 (D22).
- **R-BUILD-15** `docs/reference/upstream.md` records the exact upstream baseline (Node-RED tag + commit, npm package
  integrities, ported library versions, Node.js versions used for goldens) and the upstream → Kotlin map; anything
  ported from another version is recorded there.
- **R-BUILD-16** Every unsupported feature and behavioural divergence is a row in `docs/reference/compatibility.md`; deferred
  features fail with `unsupported: <feature>` (.claude/CLAUDE.md, D10 quirks reproduced).
- **R-BUILD-18** No silent skips: a conformance case is SKIP only for a reason on the run's explicit
  `SkipPolicy` — node types owned by modules not registered in a per-module run, a listed deferred feature
  (`unsupported: <feature>`), a listed environment requirement, or a listed exclusion (case key + reason; a key
  that matches no case fails the run). Anything else — missing golden, a module's own type not registering, an
  unlisted `unsupported:` — FAILs. Every run prints PASS/FAIL/SKIP totals and SKIP counts by reason.
- **R-BUILD-19** Every code-level test skip (`@Ignore`, `@Disabled`, `assume*`, mocha `xit`/`xdescribe`/`.skip`,
  conditional `if (…) return@label` / `if (…) { return@label }` early-outs in test sources, also with a multi-line
  condition) is listed with a reason in `gradle/skipped-tests.txt`; each module's `check` runs `skippedTestsCheck`,
  which fails on an unlisted skip or a stale entry, and the root `skippedTestsInventoryCheck`, which fails on an entry
  for a file that does not exist.
- **R-BUILD-20** A test task that executes zero tests fails (an executed-tests listener on all test tasks; Gradle 8.4 has
  no `failOnNoDiscoveredTests`).
- **R-BUILD-21** Files that tests read at run time (conformance cases, allowlist, http test server script, test
  certificates) are declared test-task inputs with `RELATIVE` path sensitivity; their location reaches the tests at
  run time (environment variable `KNOTENGRUEN_REPO_ROOT`), not as absolute paths compiled into test code or task inputs,
  so results are neither stale nor tied to one checkout.
- **R-BUILD-22** `./gradlew compatConsumerCheck` runs the Android consumer check of the baseline toolchain
  (`samples/android-compat-consumer/verify.sh`): Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8, compileSdk 33,
  minSdk 31 with the library's pinned kotlinx, KotlinCrypto, Ktor 2.1.3, Koin 3.5.6 and OkHttp 4.12
  versions; OkHttp 4.9.3 next to `nodes-network` stays 4.9.3, no Knotengruen artifact depends on
  kotlinx-datetime, and a unit test uses the published `runtime-embed-testing` (`testImplementation`, never on a
  main classpath; the JS consumer runs the same test on jvm and js). `verifyConsumerDependencies` fails if a pinned version is raised, Ktor 3 / OkHttp 5 / a Kotlin stdlib
  newer than 2.0.21 appears, or a class reachable from our artifacts is newer than Java 8; then AAR metadata checks,
  debug and R8 release APKs. It is not part of `check` (it publishes all modules and resolves the toolchain from the
  network, Gradle 8.4 needs a JDK 11..20); it must pass before merging changes to `gradle/libs.versions.toml`,
  `build-logic`, a published module's dependencies or its public API. It includes the Kotlin/JS consumer
  `samples/js-compat-consumer` (Gradle 8.4, Kotlin 2.0.21, JS IR nodejs; also `./gradlew jsCompatConsumerCheck`),
  which builds and runs a flow from the js klibs.
- **R-BUILD-23** Test stack (D43): `commonTest` uses kotlin.test + kotest-assertions + kotlinx-coroutines-test +
  Turbine; JVM and Android unit tests run on the JUnit Platform (kotlin-test-junit5) and may also use JUnit 5
  (Jupiter, incl. params), Truth and MockK (MockK only at host/platform boundaries).
- **R-BUILD-17** Commits follow `<type>(KNOTENGRUEN-<n>): <summary>`; work happens on `task/NNN-slug` branches in worktrees
  and is merged `--no-ff` by a maintainer after gate + review (D31, D38); no source copyright headers.

- **R-BUILD-24** Kotlin sources contain no literal invisible/space-like characters (BOM, NBSP, zero-width, line/paragraph separators, bidi controls, …); they are written as escapes. `invisibleCharsCheck` (part of `check`) enforces it for `src/**` of every module; module build scripts and build-logic are covered by the pre-commit hook only.
- **R-BUILD-25** A versioned pre-commit hook (`tools/git-hooks/pre-commit`, enabled by `./gradlew installGitHooks`) rejects such characters in staged Kotlin files and runs `ktlintFormat` for the touched modules; formatting changes abort the commit instead of being staged silently; formatting is skipped for partially staged files; needs bash ≥ 4 + GNU grep.
- **R-BUILD-26** Acceptance tests (D39): the JVM-only module `acceptance-tests` runs every `@acceptance` scenario of `docs/superpowers/specs/*.md` as a Cucumber-JVM feature (same title, tags `@acceptance @spec:<area>`) against the real runtime through `Knotengruen` (admin scenarios through `admin-embed` on loopback), on virtual time unless tagged `@real-time`; `check` fails on undefined/pending steps, on zero executed scenarios and (`acceptanceCoverageCheck`) when spec and features differ, except entries of `acceptance-tests/pending.txt` (reason required; stale entries fail).
- **R-BUILD-27** Runtime artifacts contain no editor content (D48): `runtimeArtifactsCheck` (part of `check`
  of every library module except `admin-api`, `admin-embed`, `*-editor`, `testkit`, `conformance-tests`; of
  `host-node-runtime` for the `knotengruen-runtime` tarball; of `samples:android-service` for its debug APK; root task
  of the same name runs them all) scans jvm jars, AARs (incl. nested `classes.jar`), klibs, the npm tarball and the APK
  and fails on editor files (`*.html`, `*.css`, images, fonts, anything below `editor/`) and on editor markers in any
  entry — `data-template-name`, `data-help-name`, `<script type="text/html"`, `RED.nodes.registerType(`, `RED.editor`,
  `editableList`, plain and Base64-encoded at every byte offset — plus `EditorFiles` (the `knotengruen.editor-assets` object)
  and the Base64 PNG signature. An allowlist (finding regex → reason) exists for unavoidable cases; it is empty.
  Editor content of non-core node sets lives in `nodes-<family>-editor` modules (`<family>.editor` packages), which
  depend on their runtime module and are pulled in only by the admin artifacts.
- **R-BUILD-28** Message catalogs live in `*-messages` modules (`knotengruen.messages`: `src/commonMain/messages/<namespace>.json`
  → `object <Name> { val catalogs: List<MessageCatalog> }`, D48); runtime and node code refer to texts by key only.
  Default builds include them (`KnotengruenMessages.Default`); `KnotengruenMessages.None` leaves them out (keys), verified on
  the JVM with the catalog artifacts removed from the classpath (`:runtime-embed:jvmTestWithoutMessages`, in `check`).
  The runtime carries only texts it can emit: `core-runtime-messages` holds the `node-red` and `runtime`
  texts referenced by Node-RED's runtime code (see R-BUILD-29), no editor-only texts (labels, help, tips);
  `CatalogKeySelectionTest` fails if a core key our Kotlin code uses is not shipped with Node-RED's text, if an
  unreferenced text is shipped or if a shipped text differs from upstream.
- **R-BUILD-29** Third-party editor files are not copied into the repository: editor modules take them from
  the npm tarballs with `editorAssets { fromNpm(libs.npm.<pkg>, "<npm integrity>", into = "<dir>") { include(…) } }`.
  The registry is an Ivy repository (`exclusiveContent`, artifact pattern `[organisation]/-/[module]-[revision].[ext]`,
  group = package name incl. scope); versions are `npm-*` entries of `gradle/libs.versions.toml`; the tarball is
  verified against the pinned integrity before extraction (mismatch fails the build); once cached it works offline.
  Node-RED's own message catalogs are not copied either: `messages { fromNpm(libs.npm.<pkg>, "<integrity>",
  catalog = "<path>", namespace = "<ns>") { keysFrom(…); exclude(…); extraKeys(…) } }` takes the catalog from the
  tarball and keeps the texts named by `x._("key")` calls in the scanned runtime code (plus i18next plural variants,
  every text under a `"prefix" + …` key, and the reasoned `extraKeys`); a call without a literal key fails the build.
- **R-BUILD-30** One version source: `knotengruen.version` in `gradle.properties` is the Maven
  version of the library modules, the default npm version of both packages (`-Pknotengruen.npmVersion` overrides it), the
  sample apps' `versionName` and the compat consumer's dependency version; core-model's generated
  `KnotengruenBuild.VERSION` (cacheable `generateBuildVersion`, source under `build/`) carries it into code — the own
  node sets (`HostNodes.VERSION`, `ExtraNodes.VERSION`) report it in `GET /nodes`. The contrib sets keep their upstream
  package versions.
- **R-BUILD-31** Coverage per test level: the root task `coverageByLevel` (not part of `check`, cacheable)
  runs the JVM tests and renders Kover HTML + XML reports of the production modules' JVM classes per level under
  `build/reports/coverage/{unit,integration,acceptance,combined}` plus an overview (`index.html`, `summary.md`: line and
  branch % per module and level). Unit = the library modules' `jvmTest`, integration = `:conformance-tests:jvmTest`,
  acceptance = `:acceptance-tests:test` (Kover agent via `knotengruen.jvm-test-module`), combined = all three; same
  exclusions as the module reports (`KOVER_EXCLUDED_CLASSES`); `testkit` and the test-only modules are not measured.
  Note: unit includes the module-local conformance runners some modules' `jvmTest` run (nodes-common, -function,
  -sequence, -contrib, -network); instrumenting `:acceptance-tests:test` makes acceptance runs a little slower.
  `coverageByLevel` fails when a module with an integration target in its area spec is below it
  (`INTEGRATION_LINE_MINIMUM` in `build-logic`: admin-api and admin-embed ≥ 80 % line, R-ADMIN-22); part of the gate,
  not of `check`.
- **R-BUILD-32** Legal files in every published artifact: `LICENSE`, `NOTICE` and `THIRD-PARTY-LICENSES`
  (full texts of the ported MIT/ISC/BSD code) under `META-INF/io.github.valtechmobility.knotengruen/<module>/` in the jvm jar, the AAR's
  `classes.jar`, the klib, the metadata jar and all sources jars, and at the root of the npm tarball; editor modules
  (`knotengruen.editor-assets`) add the licence files among their bundled files (`LICENSE*`, `THIRD-PARTY-LICENSES*`) below
  `third-party/` (each `fromNpm` extraction must include the package's licence file). `legalFilesCheck` (per published module and `:host-node-runtime`, in `check`; root aggregate with
  the plant self-test `legalFilesCheckSelfTest`) fails when a file is missing or differs.
- **R-BUILD-33** The dependency part of `docs/LICENSES.md` is generated: `./gradlew licenceInventory`
  lists the external components of the published modules' runtime classpaths (jvm, android, js; per-module
  `dependencyComponents`) with the licence of their POM (parent POMs followed; POMs parsed without DTDs/external
  entities, `pomParserSelfTest`) and the npm dependencies of the npm package with their transitive trees and
  `license` fields; `licenceInventoryCheck` fails when the committed section is out of date (not in `check`; run
  before merging dependency changes and in the release gate).
- **R-BUILD-34** Project name (D55): own names are Knotengruen — Maven group
  `io.github.valtechmobility`, artifact ids `knotengruen-<module>` (target publications `knotengruen-<module>-jvm` /
  `-android` / `-js`), Kotlin package root `io.github.valtechmobility.knotengruen`, npm `knotengruen-runtime` /
  (the `knotengruen-admin` package and the CLI `knotengruen` are parked), editor module ids `knotengruen-*`, public API `Knotengruen*`, convention plugins
  `knotengruen.*`, `knotengruen.version`, `KNOTENGRUEN_*` variables, commit prefix `KNOTENGRUEN-<n>`; no own names derived
  from Node-RED. Node-RED compatibility identifiers stay.

- **R-BUILD-35** Runtime modules (every `knotengruen.kmp-library` module except `admin-api`, `admin-embed`, `testkit`,
  `conformance-tests` and `*-editor`) have no `io.ktor` component on their jvm/android runtime classpath (D53;
  host apps may use another Ktor major version): `noKtorRuntimeCheck` (in `check`, root aggregate
  `./gradlew noKtorRuntimeCheck`) fails with the dependency path to each Ktor component.
- **R-BUILD-36** Reproducible js klibs: the published modules' js klibs record source paths relative to the
  repository root (`-Xklib-relative-path-base=<root>`, `-Xklib-normalize-absolute-path` on the js main compilation);
  `klibPathsCheck` (in `check`, also run by the root `runtimeArtifactsCheck`) fails when a klib contains the
  repository root or the user home path.

## Acceptance criteria
- [x] Every module gate green (batched: the full build in one invocation exceeds the 2 GB Gradle heap).
- [x] `./gradlew :conformance-tests:check` (`AggregateConformanceTest`) on jvm, android host and node: 0 FAIL; allowlist
      = `corpus/gaps/http-request/get-body` (all targets), `corpus/gaps/http-request/insecure-parser`
      (node) and `corpus/gaps/template/formats` (161 case files today).
- [x] `testkit` `ConformanceRunnerTest`, `FlowConformanceTest`, `SubflowConformanceTest` green.
- [x] Root `coverageReport` (was `koverXmlReport`; merged 96.7 % line / 82.8 % branch at the time), per module line ≥ 80 %.
- [x] detekt 0 findings; ktlint + detekt enforced, `ignoreFailures = false`; no ktlint/detekt baseline files (line-number baselines replaced by declaration-level suppressions).
- [x] Published POMs/jars/AARs carry Apache-2.0 + LICENSE/NOTICE; npm packages too (see `nodejs-packages.md`).
- [x] `legalFilesCheck` green for all published modules and the npm tarballs; it failed before the fix
  (klib, metadata and sources jars without LICENSE/NOTICE); `legalFilesCheckSelfTest` plants archives without NOTICE;
  `docs/LICENSES.md`; `licenceInventoryCheck` green.
- [x] docs/reference/upstream.md and docs/reference/compatibility.md current.
- [x] SkipPolicy in testkit and all per-module conformance tests; aggregate fails on missing http server
      and stale allowlist keys; `skippedTestsCheck` + inventory; zero-test tasks fail; `KNOTENGRUEN_REPO_ROOT` instead of
      generated path constants; `compatConsumerCheck`; D43 test stack with one proof test per library.
- [x] `runtimeArtifactsCheck` fails on main before the split (nodes-host, nodes-extra, nodes-contrib, the
      runtime tarball, the service APK) and passes after it; message catalogs in `*-messages` modules; contrib editor
      files and Leaflet from npm tarballs.
- [x] the core catalogs come from the `@node-red/nodes` / `@node-red/runtime` tarballs and hold only the
      texts the runtime can emit (`node-red` 121 of 866 texts, `runtime` 91 of 141); `CatalogKeySelectionTest`.
- Not part of the Cucumber suite (build-time infrastructure); the `acceptance-tests` module (R-BUILD-26) runs the other areas' `@acceptance` scenarios.

## Scenarios
```gherkin
Feature: Merge gate

  Scenario: A module passes the gate
    Given a change to module "<m>"
    When "./gradlew :<m>:check :<m>:koverVerify" runs
    Then jvm, android host and js node tests pass
    And JVM line coverage of "<m>" is at least 80 %
    And ktlint and detekt report no findings (a finding fails the build)
    # covered by: gate (knotengruen.kmp-library, knotengruen.lint)

Feature: Differential conformance against Node-RED 5.0.8

  Scenario: A golden is generated by the reference runtime
    Given a case file with a flow wired to "helper" nodes and input steps
    When "node tools/reference/golden.js <dir>" runs (any working directory)
    Then a golden file with the captured messages and errors is written next to the case
    # covered by: tools/reference/golden.js (manual, reviewed golden diffs)

  Scenario: Every case runs with all node modules on all targets
    Given the conformance cases and the http test server started by Gradle
    When ":conformance-tests:check" runs
    Then every case is PASS, SKIP with a reason, or an allowlisted expected failure
    And an allowlisted case that passes fails the run
    And build/conformance-summary.json lists the result per target
    # covered by: conformance-tests AggregateConformanceTest.`all conformance cases match the reference`

  Scenario: A missing http test server fails the conformance run
    Given node cannot start tools/corpus/http-test-server.js
    When ":conformance-tests:check" runs
    Then every http request case is FAIL with the reason and the run fails
    # covered by: conformance-tests AggregateConformanceTest (unavailable server -> FAIL)

  Scenario: A stale allowlist entry fails the conformance run
    Given conformance/expected-failures.json has a key that matches no case file
    When ":conformance-tests:check" runs
    Then the run fails naming the stale key
    # covered by: conformance-tests AllowlistTest

  Scenario: A per-module conformance run skips only for listed reasons
    Given a per-module conformance test with SkipPolicy.perModule(<own node types>)
    When a case needs a node type of another module
    Then it is SKIP with reason "missing node types"
    But when one of the module's own types does not register, a golden is missing or a node throws an unlisted
      "unsupported: <feature>", the case FAILs
    And the output lists PASS/FAIL/SKIP totals and SKIP counts by reason
    # covered by: testkit SkipPolicyTest

  Scenario: An unlisted test skip fails the module gate
    Given a test source in module "<m>" containing "@Ignore" that is not listed in gradle/skipped-tests.txt
    When ":<m>:check" runs
    Then skippedTestsCheck fails naming the file and line
    And a listed entry that matches no skip also fails it
    # covered by: build-logic SkippedTestsCheck (gradle/skipped-tests.txt)

  Scenario: A test task that runs no tests fails
    Given a test task whose filter or sources yield zero executed tests
    When it runs
    Then it fails with "<task> executed no tests"
    # covered by: knotengruen.kmp-library / knotengruen.js-package conventions

  Scenario: Third-party error texts are compared loosely
    Given a golden whose error text comes from V8 JSON.parse
    When the KMP runtime reports its own parser message with the same prefix
    Then the case passes
    But a different Node-RED catalog message fails it
    And a missing error, an error reported by another node, a different Node-RED prefix or an empty remainder fails it
    # covered by: testkit ConformanceRunnerTest (MatchMode.LIBRARY_ERRORS)

  Scenario: The coverage matrix shows variants and results
    When "node tools/corpus/analyse.js" runs after a conformance run
    Then conformance/coverage-matrix.md lists each node variant with case counts and the KMP result per target
    # covered by: tools/corpus/analyse.js (manual)

Feature: Published artifacts and attribution

  Scenario: Artifacts are published locally with licence metadata
    When "./gradlew publishAllPublicationsToLocalRepoRepository" runs
    Then build/repo contains io.github.valtechmobility:knotengruen-<module>:0.1.0-SNAPSHOT for every library module except testkit and conformance-tests
    And each POM declares Apache-2.0 and each jar/AAR/klib/sources jar contains META-INF/io.github.valtechmobility.knotengruen/<module>/LICENSE,
      NOTICE and THIRD-PARTY-LICENSES (R-BUILD-32)
    And the classes are Java 8 bytecode with Kotlin 2.0 metadata
    # covered by: classFileVersionCheck, samples/android-compat-consumer/verify.sh (consumes build/repo); legal files: legalFilesCheck

  Scenario: An artifact without NOTICE fails the build
    Given a published archive or npm tarball without NOTICE, or an editor artifact without a bundled library's licence
    When "./gradlew legalFilesCheck" runs
    Then the check fails and names the archive and the missing file
    # covered by: legalFilesCheckSelfTest (planted archives);
    # a fromNpm extraction without the package's licence file fails the build (ExtractNpmEditorFiles)

  Scenario: Runtime artifacts contain no editor content
    Given a runtime module, the knotengruen-runtime npm tarball or the headless service APK
    When "./gradlew runtimeArtifactsCheck" runs
    Then no artifact contains an editor file or an editor marker (plain or Base64)
    And a node definition planted into a runtime module fails the check
    # covered by: runtimeArtifactsCheck (build-logic RuntimeArtifacts.kt) and its plant test

  Scenario: The Android consumer compatibility check is a Gradle verification task
    When "./gradlew compatConsumerCheck" runs
    Then all library modules are published to build/repo
    And the consumer (Gradle 8.4, AGP 7.4.0, Kotlin 2.0.21, Java 8, compileSdk 33, minSdk 31, the baseline's pinned stack)
      keeps all its dependency versions, gets only Java 8 classes from Knotengruen, passes the AAR metadata checks
      and builds debug and R8 release APKs
    # covered by: root task compatConsumerCheck (run before merges touching published artifacts)
```

## Out of scope / deferred
- CI, git remote, release versioning from tags and publishing to a Maven repository (DECISIONS "Deferred":
  Git remote / CI; PROGRESS "release pipeline").
- Kotlin packages live under `io.github.valtechmobility.knotengruen` (D55).
- Native targets (DECISIONS "Deferred"); requirement-ID code comments (DECISIONS "Deferred").
- Automated Playwright E2E suite (only manual Playwright MCP checks so far); Cucumber `acceptance-tests` module (D39,
  separate plan).

## Divergences
See docs/reference/compatibility.md preamble "Error message texts (D26)" (how conformance compares third-party texts) and §3
"Runtime" (microtask ordering, the reason for the `gaps/template/formats` allowlist entry) and §2 *http request* GET/HEAD
with a body (the `gaps/http-request/get-body` entry).
