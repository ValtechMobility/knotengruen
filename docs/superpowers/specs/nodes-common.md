# Common nodes (inject, debug, complete, catch, status, link, comment, junction, global-config, unknown)
- **Modules:** `:nodes-common` (`CommonNodes`)
- **Decisions:** D6, D8, D10, D26, D36, D61; deferred JSONata

## Scope
The Node-RED 5.0.8 `common` node family, ported from `@node-red/nodes/core/common`: inject, debug, complete, catch,
status, link in, link out, link call, comment, junction, global-config, unknown. Routing of catch/status/complete
events, groups and link targets is done by the runtime (see `runtime-core.md`); these nodes configure and forward it.
Helpers in the module: `CronExpression` (cronosjs 1.7.1 port), `EncodeObject` (`util.encodeObject` port for the debug
sidebar). `group` is not a node type here; the runtime handles it.

## Requirements
- **R-COMMON-1** `CommonNodes` registers exactly these types with their Node-RED set names (`node-red/inject`, …):
  inject, debug, complete, catch, status, link in, link out, link call, comment, junction, global-config, unknown.
- **R-COMMON-2** inject behaves as Node-RED 5.0.8: `props` with all typed-input types except JSONata (incl. legacy
  `payload`/`payloadType`/`topic` configs), `once` + `onceDelay`, `repeat` interval (too long → `inject.errors.toolong`),
  `crontab` schedules (interval, interval-between-times, at a specific time) evaluated in the host's local time zone
  with cronosjs DST rules, input-triggered injection, and the admin route `POST /inject/:id` (incl. custom
  `__user_inject_props__`).
- **R-COMMON-3** inject with a JSONata property does not send; each injection fails with `done("unsupported: jsonata")`
  (routed to catch). Property evaluation errors are joined with `; ` and reported the same way.
- **R-COMMON-4** inject timers run in `nodeScope`; crontab schedules read the runtime's wall clock (`Red.clock`,
  `KnotengruenConfig.clock`) in an injectable `KnotengruenTimeZone` (`InjectNode.type(timeZone)`); on close all timers
  are cancelled. debug's status counter and timestamps read the same clock.
- **R-COMMON-5** debug behaves as Node-RED 5.0.8: `tosidebar` publishes `RED.comms.publish("debug", …)` in the
  `util.encodeObject` format (truncation by `debugMaxLength`, Buffers as hex, circular refs), `console` logs via the
  node log (`util.inspect` format), `tostatus` with `statusType` auto/msg/counter (`debugStatusLength`), `complete`
  = `true`/property, `active` toggle via the admin routes `POST /debug/:state`, `POST /debug/:id/:state`.
- **R-COMMON-6** debug with `targetType` or `statusType` `jsonata` reports `unsupported: jsonata` at start and fails
  every message with it.
- **R-COMMON-7** Runtime WARN/ERROR log records reach the debug sidebar through `DebugNode.publishLogEvent`, wired by
  the admin host (`admin-embed`) when the debug type is registered.
- **R-COMMON-8** catch, status and complete behave as Node-RED 5.0.8 (scope all/group/list of nodes, `uncaught` for
  catch); they forward the event message the runtime routes to them.
- **R-COMMON-9** link in / link out / link call behave as Node-RED 5.0.8: link out mode `link` delivers to all linked
  link-in nodes (also across tabs) and mode `return` returns to the calling link call; link call supports static
  (by link-in id only) and dynamic (`msg.target`, by id or name; name lookup prefers the caller's flow and otherwise
  ignores link-in nodes inside subflow instances) targets, fails on unknown or ambiguous targets with Node-RED's texts and
  reports `"timeout"` with the original message after `timeout` seconds (default 30).
- **R-COMMON-10** comment and unknown do nothing; junction passes every message to all wired nodes; global-config
  provides global environment variables (`env`) to the env-var chain.
- **R-COMMON-11** Error texts from Node-RED's message catalog match exactly (`red.t`); behavioural quirks are
  reproduced (D10).
- **R-COMMON-12** Hardening: the next-date search of a crontab is bounded (400 candidate
  years per year-field item, as the calendar repeats every 400 years, and never past year 275759, the last JS date
  year).
  A crontab that never matches (e.g. `0 0 31 2 *`) makes the inject node report the error
  `crontab "<expr>" never fires` once and schedule nothing; the runtime keeps running. Node-RED (cronosjs) loops
  forever and freezes the process.
- **R-COMMON-13** Wall-clock jumps (D42): crontab schedules ("at a time", "between
  times") follow the wall clock. The inject node sleeps at most 60 s at a time and recomputes the next fire time from
  the wall clock on every wake: after a backward jump it fires at the next matching wall-clock time (a time may fire
  again); after a forward jump a fire time at most 60 s in the past, or one the node was already sleeping
  towards (the last sleep before it), fires once (late); other missed times are skipped (no catch-up). A
  time-zone change of the device is picked up on the next wake (the default `InjectNode.type()` resolves the system
  zone each time). Interval repeats ("every N
  s") stay on the monotonic clock like Node-RED. Node-RED sleeps until the instant computed once, so a jump shifts the
  schedule.

## Acceptance criteria
- [x] Spec ports (`test/nodes/core/common/*_spec.js`): inject 41/41 (`InjectNodeTest`), debug 33/35 (`DebugNodeTest`),
  link 12/12 (`LinkNodeTest`), catch/status/complete/comment/unknown 1/1 each, global-config 2/3, junction
  (`JunctionNodeTest`); `util_spec` encodeObject 32/52 (`EncodeObjectTest`). Skipped cases listed in "Skipped spec cases".
- [x] Cron: `CronTest` (cronosjs goldens), `CronDstTest` (JVM, TZ Europe/Berlin goldens from cronosjs 1.7.1).
- [x] Conformance: `conformance/cases/corpus/gaps/{inject,debug,catch,status,complete,link,junction,global-config}/**`
  and `corpus/nodered-examples/common/**` PASS on jvm, android host and node (`AggregateConformanceTest`, module
  `ConformanceTest`).
- [x] Gate `./gradlew :nodes-common:check :nodes-common:koverVerify` green (≥80 % line coverage; 98.8 % when added).
- [x] Divergences recorded in `docs/reference/compatibility.md` (inject close, debug log records).

## Scenarios
```gherkin
@acceptance
Feature: inject

  Scenario: Inject once at start sends the configured payload
    Given a flow "inject (once, payload str 'hello', topic 't') -> host out channel 'out'"
    When the host starts the runtime
    Then channel "out" receives one message with payload "hello" and topic "t"

  Scenario: Repeating inject sends at the configured interval
    Given a flow "inject (repeat 1 s, payload timestamp) -> host out channel 'out'"
    When the runtime runs for 3.5 seconds
    Then channel "out" receives 3 messages with increasing numeric payloads

  Scenario: Inject with a JSONata property fails visibly
    Given a flow "inject (once, payload jsonata '1+1') -> host out 'out'" and a catch node -> host out "errors"
    When the host starts the runtime
    Then channel "out" receives nothing
    And channel "errors" receives a message whose error.message is "unsupported: jsonata"
```

```gherkin
Feature: inject schedules
  # covered by: InjectNodeTest "should inject with cron", "cron at a specific local time fires at the next match";
  # CronDstTest; conformance corpus/gaps/inject/crontab-interval-time, crontab-time

  Scenario: Crontab at a specific time
    Given an inject node with crontab "00 12 * * *" in time zone Europe/Berlin
    When the clock passes 12:00 local time
    Then one message is injected
```

```gherkin
Feature: inject button
  # covered by: InjectNodeTest "post - should inject message", "post - should inject custom properties in posted message"

  Scenario: Editor inject button
    When the editor posts to /inject/<id>
    Then the inject node sends its message
```

```gherkin
@acceptance
Feature: debug

  Scenario: Debug output is visible to the host
    Given a flow "host in 'in' -> debug (complete: payload)"
    When the host sends payload {"a":1} on channel "in"
    Then the host's debugMessages flow emits a message for that debug node with msg {"a":1} and format "Object"

  Scenario: Debug node shows its output as status
    Given a flow "host in 'in' -> debug (tostatus, statusType auto)"
    When the host sends payload "on" on channel "in"
    Then the host's statuses flow emits status text "on" for the debug node

  Scenario: Inactive debug node publishes nothing
    Given a flow "host in 'in' -> debug (active false)"
    When the host sends a message on channel "in"
    Then debugMessages emits nothing
```

```gherkin
Feature: debug formatting
  # covered by: DebugNodeTest "should truncate a long message", "should convert Buffer to hex",
  # "should publish an object with circular references"; EncodeObjectTest

  Scenario: Long values are truncated like Node-RED
    Given debugMaxLength 1000
    When a 1500 character string is debugged
    Then the sidebar message is cut to 1000 characters plus "..."
```

```gherkin
@acceptance
Feature: catch, status, complete

  Scenario: Catch receives a node error
    Given a flow "host in 'in' -> link call (target 'missing')" and a catch (all) -> host out "errors"
    When the host sends a message on channel "in"
    Then channel "errors" receives the message with error.source.type "link call"

  Scenario: Complete fires when a node finishes
    Given a flow "host in 'in' -> junction" and complete (scope: junction) -> host out "done"
    When the host sends payload 1 on channel "in"
    Then channel "done" receives payload 1
```

```gherkin
Feature: catch/status scopes
  # covered by: CatchNodeTest, StatusNodeTest, CompleteNodeTest; conformance corpus/gaps/catch/scope-{all,group,target,uncaught},
  # corpus/gaps/status/scope-{all,group,target}, corpus/gaps/complete/scope-target{,-uncaught}

  Scenario: Catch with uncaught only ignores errors handled by a scoped catch
    Given a scoped catch and an "uncaught" catch on the same tab
    When the scoped node raises an error
    Then only the scoped catch receives it
```

```gherkin
@acceptance
Feature: link nodes

  Scenario: Link out reaches link in on another tab
    Given tab A "host in 'in' -> link out (links: L)" and tab B "link in L -> host out 'out'"
    When the host sends payload "x" on channel "in"
    Then channel "out" receives payload "x"

  Scenario: Link call returns the result
    Given "host in 'in' -> link call (static L) -> host out 'out'" and "link in L -> change (payload = 'r') -> link out (return)"
    When the host sends payload "q" on channel "in"
    Then channel "out" receives payload "r"
```

```gherkin
Feature: link call errors
  # covered by: LinkNodeTest "link-call node - should timeout waiting for link return",
  # "link-call node - should raise error due to multiple targets on same tab", "link call reports unknown targets, static names and late returns";
  # conformance corpus/gaps/link/call-timeout, call-return

  Scenario: Dynamic link call by name ignores link-in nodes inside subflow instances
    # covered by: LinkNodeTest "link call by name ignores link-in nodes inside subflow instances"
    Given a tab link-in named "L" and a subflow instance containing a link-in named "L"
    When a dynamic link call on another tab receives msg.target "L"
    Then the message is delivered to the tab link-in

  Scenario: Static link call resolves its target by id only
    # covered by: LinkNodeTest "static link call does not resolve targets by name"
    Given a static link call whose target id no longer exists and two link-in nodes named like that id
    When a message arrives
    Then the node reports "target link-in node '<id>' not found"

  Scenario: Link call without a return times out
    Given a link call with timeout 1 s whose target never returns
    When a message arrives
    Then after 1 s the node reports error "timeout" with the original message
```

```gherkin
Feature: junction, comment, unknown, global-config
  # covered by: JunctionNodeTest "passes messages to all wired nodes"; CommentNodeTest; UnknownNodeTest;
  # GlobalConfigNodeTest "should access global environment variable"; conformance corpus/gaps/junction/fan-out, corpus/gaps/global-config/env

  Scenario: global-config env is visible to all flows
    Given a global-config node with env FOO = "bar"
    When an inject node injects env FOO
    Then the payload is "bar"
```

```gherkin
Feature: inject crontab robustness
  # covered by: CronTest `never-matching expressions end (NODES1-1)`, InjectNodeTest `crontab that never fires reports an error`,
  # InjectNodeTest `crontab follows a forward wall-clock jump`, `crontab follows a backward wall-clock jump`

  @acceptance
  Scenario: A crontab that can never fire does not freeze the runtime
    Given a flow with an inject node with crontab "0 0 31 2 *" and a "host in 'in' -> host out 'out'" pair
    When the runtime is started
    Then the inject node logs the error 'crontab "0 0 31 2 *" never fires'
    And the host receives on channel "out" what it sends on channel "in"

  Scenario: A forward wall-clock jump does not shift the crontab schedule
    Given an inject node with crontab "0 8 * * *" and a wall clock at 06:00
    When the wall clock jumps forward to 07:59:30
    Then the node injects at 08:00 wall-clock time

  Scenario: A backward wall-clock jump does not delay the crontab schedule
    Given an inject node with crontab "0 8 * * *" and a wall clock at 07:00
    When the wall clock jumps back to 06:00 and two hours pass
    Then the node injects at 08:00 wall-clock time, not at 09:00
```

```gherkin
@acceptance
Feature: common node options

  Scenario Outline: Inject sets typed properties
    Given a flow "host in 'in' -> inject (property x of type <type> = <value>) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives a message whose "x" is <result>

  Scenario Outline: Debug shows values in the sidebar format
    Given a flow "host in 'in' -> debug (<complete>)"
    When the host sends <msg> on channel "in"
    Then debugMessages emits a message for debug node "dbg" with msg <shown> and format "<format>"

  Scenario: A scoped catch handles an error and the uncaught catch stays silent
    Given a flow "host in 'in' -> template (JSON output of invalid text)" with a catch scoped to it -> host out 'scoped'
    And a catch for uncaught errors -> host out 'uncaught'
    When the host sends a message on channel "in"
    Then channel "scoped" receives the error of the template node and channel "uncaught" receives nothing

  Scenario: A scoped status node only reports its nodes
    Given two debug nodes showing status and a status node scoped to the first one -> host out 'status'
    When the host sends payload "a" to the first and "b" to the second debug node
    Then channel "status" receives only the status "a"
```

## Out of scope / deferred
- JSONata typed inputs and debug JSONata output: docs/project/DECISIONS.md › Deferred › JSONata.
- debug's `view.html` route (served by `admin-api`), debug's own `RED.log` handler (hosts call `publishLogEvent`).

## Divergences
- `docs/reference/compatibility.md` › 3. Behavioural divergences › Nodes: inject (close, never-matching crontab, wall-clock jumps), debug (log records in the sidebar).
- › Runtime: Message value model (no typed arrays/BigInt in `encodeObject`), Error texts (D26).
- › 2. Unsupported features: Expressions (JSONata).

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `21-debug_spec.js`: 33/35 — "should publish complete message with edit" (JSONata) and "get should return the
  view.html" (the static view files are served by admin-api, covered there).
- `91-global-config_spec.js`: 2/3 — the JSONata env value case.
- `60-link_spec.js`: 12/12 (the subflow case is commented out in the spec itself); catch, status, complete, comment,
  unknown: all ported.
- `util_spec.js` `encodeObject`: 32/52 — typed arrays and BigInt (12, no representation in the value model, D4),
  custom JS constructors `MyErrorObj`/`IncomingMessage`/`ServerResponse`/`Socket` (4), `toJSON` throwing (2),
  `Buffer.prototype.toJSON` restoring (2).
