# Contributing to Knotengruen

Knotengruen is a Kotlin Multiplatform runtime for flows compatible with Node-RED® 5.0.8 (see the [README](README.md)).
It is provided as is, without a support or response commitment; contributions are welcome but may not be answered
quickly. Please follow the [Code of Conduct](CODE_OF_CONDUCT.md). Report vulnerabilities privately, see
[SECURITY.md](SECURITY.md).

**Licence of contributions:** the project is licensed under Apache-2.0 ([LICENSE](LICENSE)). As Section 5 of that
licence says, unless you explicitly state otherwise, any contribution intentionally submitted for inclusion is under
the terms of the Apache License 2.0 without additional terms.

**Working docs are public:** the project is developed with Claude Code, so its working documents are part of the
repository: [.claude/CLAUDE.md](.claude/CLAUDE.md) (conventions for agents and the full build notes),
[docs/project](docs/project/PLAN.md) (plan, decisions, progress, backlog) and [docs/superpowers](docs/superpowers/specs)
(specs and plans). Read the plan and decisions before larger changes.

## Build prerequisites
- Toolchain = the library toolchain of the project: Gradle 8.4, Kotlin 2.0.21, AGP 7.4.0, compileSdk 33, Java 8
  bytecode. Gradle 8.4 runs only on JDK 11 to 20 (the libraries still compile with a JDK 21 toolchain), so run Gradle
  as `JAVA_HOME="$(tools/gradle-jdk.sh)" ./gradlew …`. The script prints a suitable JDK (it checks
  `KNOTENGRUEN_GRADLE_JAVA_HOME`, `JAVA_HOME`, then local JDK 17 / 11 installs).
- Android SDK: point to it with `sdk.dir=<path>` in `local.properties` (not tracked).
- Node.js 18 or newer.
- Reference runtime: the conformance and acceptance tests, golden generation and the editor assets read the Node-RED
  5.0.8 packages from `tools/reference/node_modules`. Install them once with `npm ci` in `tools/reference`.
- Once per clone: `./gradlew installGitHooks` enables the versioned pre-commit hook (`tools/git-hooks/pre-commit`): it
  rejects invisible characters in Kotlin files and runs `ktlintFormat` on the touched modules; if formatting changes a
  file the commit is aborted so you can review and stage it. It needs bash 4 or newer and GNU grep.

Fast inner loop while developing: `./gradlew :<module>:jvmTest`. If Kotlin incremental compilation crashes, rerun with
`-Pkotlin.incremental=false`.

## Gate
Module gate (tests on JVM, Android unit and Node.js, at least 80 % line coverage, ktlint, detekt, skipped-test
inventory):

```
./gradlew :<module>:check :<module>:koverVerify
```

Full repository gate, run before a change is merged (use `JAVA_HOME="$(tools/gradle-jdk.sh)"` as above; on a machine
with little memory run the module gates in batches):

```
./gradlew :conformance-tests:check :conformance-tests:koverVerify :acceptance-tests:check
./gradlew runtimeArtifactsCheck legalFilesCheck noKtorRuntimeCheck skippedTestsInventoryCheck classFileVersionCheck
./gradlew licenceInventoryCheck --no-configuration-cache
./gradlew compatConsumerCheck        # needs network; required for changes to dependencies, build-logic or public API
./gradlew coverageByLevel            # coverage per test level under build/reports/coverage/
tools/publishing/publication-check.sh   # Maven Central-ready publications (needs gpg, python3)
./gradlew publicReadinessCheck
```

CI runs the same gate as a matrix of jobs on every push to `main` and every pull request
([.github/workflows/gate.yml](.github/workflows/gate.yml)); the Android emulator device check of the samples is not
part of it.

Every test skip needs a `path | line | reason` entry in `gradle/skipped-tests.txt`; test tasks that run zero tests
fail. [.claude/CLAUDE.md](.claude/CLAUDE.md) documents the details of each check.

## Releasing
The publish workflow ([.github/workflows/publish.yml](.github/workflows/publish.yml)) publishes every library module
(`io.github.valtechmobility:knotengruen-<module>`, with its `-jvm`, `-android` and `-js` publications) signed to Maven
Central. A Maven Central release cannot be undone, so test the pipeline with a dry run first.

**Dry run** (Actions, "publish", "Run workflow", mode `dry-run`, a version such as `0.0.0-dryrun.1`; optionally skip
the gate): signs and uploads to a staging repository on the Central Portal's OSSRH staging API and closes it, so the
Portal validates signatures, POMs, sources and javadoc jars; then `tools/publishing/drop-staged-deployment.sh` waits
for the validation and drops the Portal deployment and the staging repository. Nothing is released. If the
validation fails, the run fails with the Portal's errors and keeps the deployment for diagnosis (drop it in the
Portal UI under Publishing / Deployments).

**Release:**
1. Create a GitHub release with a new tag `v<major>.<minor>.<patch>` (optionally `-<qualifier>`, e.g. `v0.1.0`) on
   the commit to release; use GitHub's generated release notes. Only a GitHub release publishes; a manual run is
   always a dry run.
2. The workflow runs the full gate ([.github/workflows/gate.yml](.github/workflows/gate.yml)), then
   `publishToSonatype closeAndReleaseSonatypeStagingRepository` with `-Pknotengruen.version=<tag without v>`.

`gradle.properties` keeps the development version (`-SNAPSHOT`); the build refuses a Maven Central publication of a
`-SNAPSHOT` or malformed version or without a signing key (`releasePublicationCheck`).

Locally, publications are unsigned unless `-Psigning.keyId` (with `signing.password` and `signing.secretKeyRingFile`)
is given; `tools/publishing/publication-check.sh` (gate) publishes to `build/repo` unsigned and with a throwaway key,
checks signatures, sources and javadoc jars and the POM metadata of every publication, and tests the dry-run cleanup
against a local API stub.

## Test-driven development
- Write the failing test first. Port the matching Node-RED `*_spec.js` cases 1:1 where they exist and keep the original
  test name in the Kotlin test name.
- Tests live in `commonTest` unless they need a platform.

**Conformance tests:** the `ConformanceRunner` runs flow cases from `conformance/cases/**` against recorded outputs
("goldens") of the Node-RED 5.0.8 reference runtime. Add a case for behaviour the Node-RED specs do not cover and
generate its golden with `node tools/reference/golden.js <dir>`. Behaviour must match Node-RED 5.0.8: when unsure,
read the reference source in `tools/reference/node_modules/@node-red/...` or generate a golden, do not guess.

**Acceptance tests:** write the spec first (an `@acceptance` scenario in `docs/superpowers/specs/<area>.md`), then the
Cucumber scenario with the verbatim title in `acceptance-tests/src/test/resources/features/<area>/` and its steps; see
[acceptance-tests/README.md](acceptance-tests/README.md).

## Documentation is part of done
- Every unsupported feature and every behavioural divergence from Node-RED 5.0.8 goes into
  [docs/reference/compatibility.md](docs/reference/compatibility.md) (Node-RED vs Knotengruen behaviour, reference);
  removing a divergence removes or updates its row.
- Every change that adds, removes or changes a user-visible feature updates its row in
  [docs/reference/features.md](docs/reference/features.md).
- Relative Markdown links and anchors are checked by `MarkdownLinksTest`; keep them valid.

## Code style
- ktlint (`.editorconfig`, maximum line length 120) and detekt (`detekt.yml`) fail the build: fix findings, with
  `./gradlew ktlintFormat` for formatting; no baselines.
- Source files carry no copyright headers.
- Node-RED® is used as an adjective in factual statements ("compatible with Node-RED® flows"); own names are never
  derived from it (see the project-name rule in [.claude/CLAUDE.md](.claude/CLAUDE.md)). Do not add the Node-RED logo.

## Commits
Format: `<type>(KNOTENGRUEN-<n>): <imperative summary>` with a conventional-commit type (feat, fix, test, refactor,
docs, build, chore, perf); `<n>` is the number of the plan the change belongs to, without leading zeros. Example:
`docs(KNOTENGRUEN-70): add contributing guide`. Plans are in [docs/superpowers/plans](docs/superpowers/plans). If
your change has no plan, use the conventional-commit type without the ticket (`fix: …`); the maintainers assign a
number when needed.
