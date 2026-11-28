# Contrib nodes (throttle, counter)
- **Modules:** `:nodes-contrib` (`ContribNodes`, node behaviour), `:nodes-contrib-editor` (`ContribNodeSet`: the
  packages' editor files taken unchanged from their npm tarballs), `:nodes-contrib-messages` (`ContribMessages`: the
  packages' texts, upstream wording, as catalog keys) — split by D48
- **Decisions:** D47, D48

## Scope
Ports of two community packages, behaviour-identical to the published versions:
`node-red-contrib-throttle@0.1.7` (Apache-2.0) and `node-red-contrib-counter@0.1.6` (Apache-2.0). Neither ships
tests: tests are written new and pinned by goldens from the reference runtime with the packages installed
(`tools/reference`).

## Requirements
- **R-CONTRIB-1** `ContribNodes` registers `throttle` and `counter` with the packages' module/set names
  (`node-red-contrib-throttle/throttle`, `node-red-contrib-counter/counter`); the packages' editor HTML (unchanged,
  attribution in NOTICE) and icons are served via `EditorNodeSet` (R-ADMIN-19).
- **R-CONTRIB-2** throttle: modes time/count/block/reset, `locked`, `msg.reset`, `Number(x || 0)` coercion and error
  texts as 0.1.7; time mode uses the runtime clock; never calls `done()` (no complete events), errors via `node.error(…, msg)`.
- **R-CONTRIB-3** counter: init/step/lower/upper/mode/outputs, `msg.increment`/`msg.decrement`/`msg.reset`, limit
  flags, split output, JS coercion quirks and error texts as 0.1.6; never calls `done()`.
- **R-CONTRIB-5** Behavioural divergences (e.g. timers cancelled on close) are recorded in COMPATIBILITY.
- **R-CONTRIB-6** (Knotengruen extension, not in the package) `ContribNodes(counterStateInContext = true)` keeps
  the counter's count in its node context, key `count`, default store: read once before the first message (missing →
  `init`), written after every message that changed it; no extra flush (the store's `flushInterval` and the flush on
  close apply). Key `countConfig` holds the node's configuration; the count starts over at `init` exactly when the
  filter's stored values would be discarded (R-FUNCTION-15: any change the deploy counts, e.g. step,
  limits, name; not moves, wire-only changes or restarts). Outputs, `msg.reset`,
  limits and errors are the same as with the option off. With a persistent default store (`localfilesystem`) the
  count continues after a restart; the runtime's context clean-up deletes it when a deploy removes the node. A count
  the store cannot represent (NaN, ±Infinity are JSON `null` in `localfilesystem`) is read back as NaN. Store errors
  are reported like errors thrown by the input handler. Default (`ContribNodes()`): the package's in-memory count.

## Acceptance criteria
- [x] Per node a commonTest suite plus conformance cases with goldens from the reference runtime (packages installed).
- [x] Editor sets and icons served (admin tests); palette shows the right icons.
- [x] NOTICE entries; docs/reference/upstream.md records package versions.
- [x] Gate `./gradlew :nodes-contrib:check :nodes-contrib:koverVerify` green; docs/reference/features.md rows.
- [x] R-CONTRIB-6: the counter cases also run with the count in context, reloaded before every message
  (`CounterNodeStateInContextTest`); the contrib conformance cases pass with the option on and off
  (`ConformanceTest`); acceptance `nodes-contrib/counter-state.feature`.
- [x] the count starts over by the deploy-diff rule (R-CORE-24); acceptance scenarios for an edit (starts
  over) and a move (kept).
- [x] D48: `nodes-contrib` holds behaviour only; `ContribNodeSet` in `nodes-contrib-editor` with the packages' files from their npm tarballs (byte-identical to `tools/reference`, `ContribNodeSetTest`); texts as keys in `nodes-contrib-messages`, upstream wording (`ContribMessagesTest`).

## Scenarios
```gherkin
Feature: contrib nodes
  @acceptance
  Scenario: throttle in count mode passes every n-th message
    Given a flow "inject -> throttle (count, 3) -> host out 'out'"
    When the host sends 6 messages
    Then channel "out" receives 2 messages
```

```gherkin
@acceptance
Feature: counter state in node context

  Background:
    Given a Knotengruen runtime with the contrib and host nodes
    And a runtime with a localfilesystem default context store
    And a flow "host in 'in' -> counter (init 0, step 1) -> host out 'out'"

  Scenario: The counter continues after a restart when its state is in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    And the host sends a message on channel "in"
    Then channel "out" receives counts 3

  Scenario: The counter starts at its initial value after a restart by default
    Given the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1

  Scenario: Removing the counter deletes its state in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host deploys the flows without node "cnt"
    And then deploys the original flows again
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1, 2, 1

  Scenario: Editing the counter starts over when its state is in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host deploys the flows with "step" of node "cnt" set to "5"
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1, 2, 5

  Scenario: Moving the counter keeps its state in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host deploys the flows with node "cnt" moved
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1, 2, 3
```
