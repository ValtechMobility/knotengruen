# acceptance-tests

Cucumber-JVM features that mirror every `@acceptance` scenario of `docs/superpowers/specs/*.md` (DECISIONS D39). JVM only, not published, no production code. They drive the real runtime through the Kotlin embedding API
(`Knotengruen`, `nodes-host` channels) and, for the admin spec, `admin-embed`'s HTTP server on a loopback port.

```
./gradlew :acceptance-tests:check     # scenarios + acceptanceCoverageCheck + lint (part of the gate)
./gradlew :acceptance-tests:test      # scenarios only; report: build/reports/cucumber.html
# gate: `check` only — a test-only module without production code has no koverVerify
```

## Layout
- `src/test/resources/features/<area>/*.feature` — one directory per spec area. Every scenario is tagged
  `@acceptance` and `@spec:<area>` (usually at feature level) and keeps the spec scenario's **title verbatim**
  (`Feature:` names are free: one file may hold the scenarios of several spec features of an area).
- `src/test/kotlin/io/github/valtechmobility/knotengruen/acceptance/RunCucumberTest.kt` — JUnit Platform suite; configuration in
  `src/test/resources/junit-platform.properties` (glue `io.github.valtechmobility.knotengruen.acceptance.steps`, plugins `pretty`, `summary`,
  `html:build/reports/cucumber.html`). Undefined, pending and ambiguous steps fail the scenario.
- `steps/` — the shared step library: `World` (one per scenario: runtimes, observers, temp dirs, servers; closed after
  every scenario: it closes every runtime and fails the scenario if one does not reach CLOSED), `Clock` (virtual or real time), steps per
  area, `TestNodes` (host node types the scenarios register).
- `pending.txt` — spec scenarios without a feature scenario yet (`<area> | <title> | <reason>`).

## Flow notation
Flows are JSON doc strings (`Given the flows:` + `"""json`), the Node-RED flow format, with two conveniences
(`flowsOf` in `Json.kt`): nodes with `wires` and no `x`/`y` get a position (Node-RED treats nodes without one as config
nodes), and without a `tab` node a tab `t1` is added and nodes with `wires` and no `z` are put on it. The spec's
compact notation stays above the step as a Gherkin comment. `<server>` is replaced by the local HTTP test server URL.

`host out` channels of deployed flows are collected automatically (unless a scenario says `nobody collects channel`);
a collector records every message since the runtime was created. `"…" is …` and `both messages …` refer to the
messages the previous Then step matched.

## Time
Scenarios run on **virtual time** by default: the runtime's dispatcher is a `StandardTestDispatcher` that only the
step thread drives (`VirtualClock`); timers fire exactly when a step lets time pass, negative checks ("receives
nothing") let 2 s of virtual time pass. Work on other threads (file storage) is awaited while virtual time moves on in
1 ms steps once a step has waited 50 ms of real time (fast file I/O completes without timers firing in between).
Configuration steps (settings, node types, modules) must come before the first step that uses the runtime; a late
one fails instead of being ignored. Scenarios tagged `@real-time` (admin HTTP API, http request) run on `Dispatchers.Default` with generous
real-time waits for positive outcomes. No `Thread.sleep` in steps (the HTTP test server's `/slow` handler simulates a
slow backend on its own thread).

## Adding a scenario
1. Spec first: add or change the scenario in `docs/superpowers/specs/<area>.md` and tag it `@acceptance` (or tag the
   feature).
2. Add a scenario with the same title to `features/<area>/…feature` (tagged `@spec:<area>` via the feature).
3. Reuse steps (`grep -rn '@Given\|@When\|@Then' src/test/kotlin`); new steps go into the area's step class and must
   assert on mismatch (Truth) — never a step that only waits.
4. Prove it fails for the right reason (invert an expectation once), then `./gradlew :acceptance-tests:check`.
   A spec scenario whose feature is not merged yet goes to `pending.txt` with the reason; `acceptanceCoverageCheck`
   fails on scenarios that are neither implemented nor pending, on feature titles that match no spec scenario, and on
   stale pending entries.
