# Function nodes (switch, change, range, template, delay, trigger, filter)
- **Modules:** `:nodes-function` (`FunctionNodes`), `:mustache` (mustache.js port used by template and http request URLs)
- **Decisions:** D5, D8, D10, D26; deferred JSONata, function/exec nodes, template YAML

## Scope
The in-scope nodes of Node-RED 5.0.8's `function` category: switch, change, range, template, delay, trigger and
filter (type `rbe`), plus the `:mustache` engine (mustache.js 4.2.0 port, `Mustache.parse/render`, `MustacheContext`
lookup hook). Shared JS-semantics helpers: `JsRegExp` (core-model), `JsOps`, `JsTimers`. The `function` and `exec`
nodes are not in scope (deferred).

## Requirements
- **R-FUNCTION-1** `FunctionNodes` registers switch, change, range, template, delay, trigger and rbe with their
  Node-RED set names.
- **R-FUNCTION-2** switch behaves as Node-RED 5.0.8: all rule types (eq, neq, lt, lte, gt, gte, btwn, cont, regex,
  true, false, null, nnull, istype, empty, nempty, head, tail, index, hask, else), `checkall`, `repair` (recreate
  message sequences, `msg.parts` rewriting), property types msg/flow/global/env; it never calls `done` and handles one
  queued message per tick (D10).
- **R-FUNCTION-3** switch with a JSONata property, rule value or `jsonata_exp` rule reports `unsupported: jsonata` once at
  start and ignores all input (Node-RED's invalid-expression path).
- **R-FUNCTION-4** change behaves as Node-RED 5.0.8: set/change/delete/move rules on msg/flow/global, all
  `pt`/`tot`/`fromt` types except JSONata, JS `String.replace` semantics for regex replacement (`$1`, `$&`, global),
  deep copy of set values (`dc`), legacy rule format, and its quirks (failing rule passes the msg on; flow/global
  `change` mismatch drops the msg without `done`).
- **R-FUNCTION-5** change with a JSONata `to` value reports `unsupported: jsonata` at start and ignores input.
- **R-FUNCTION-6** Regular expressions (switch `regex`, change `fromt: re`) follow JS RegExp syntax via `JsRegExp`;
  the remaining platform differences are listed in COMPATIBILITY.
- **R-FUNCTION-7** range behaves as Node-RED 5.0.8: scale, clamp, roll (wrap), drop, `round`, non-numeric input.
- **R-FUNCTION-8** template behaves as Node-RED 5.0.8: syntax mustache/plain, output str/json/yaml, target
  msg/flow/global (incl. `#:(store)::`), `msg.template` fallback, `flow.x`/`global.x`/`env.X` references with stores,
  JSON-mode escaping, and its quirks (partials → "tokens.forEach is not a function"; unknown `fieldType` neither sends
  nor calls done).
- **R-FUNCTION-9** template YAML output supports the flat js-yaml subset (empty doc, single scalar, flat `key: value`
  mapping); any other construct fails with `unsupported: yaml <construct>`.
- **R-FUNCTION-10** The mustache engine renders like mustache.js 4.2.0 (escape table, sections/inverted, dotted names
  incl. the context-precedence deviation, set delimiters, standalone lines, partials hook); lambdas are not supported.
- **R-FUNCTION-11** delay behaves as Node-RED 5.0.8: delay/delayv/random, rate limit (all/per topic, queue/drop,
  `allowrate`, `msg.rate`), burst, `msg.reset`, `msg.flush`, `msg.toFront`, `nodeMessageBufferMaxLength`, status texts,
  incl. the repeated `done` for flush/reset control messages.
- **R-FUNCTION-12** trigger behaves as Node-RED 5.0.8: send/wait/extend/until-reset/repeat, second output, by topic,
  typed op1/op2 incl. `pay`/`payl`/`nul`/mustache payloads, `msg.reset`, reset value, `msg.delay` override.
- **R-FUNCTION-13** filter (`rbe`) behaves as Node-RED 5.0.8: rbe/rbei/deadband/deadbandEq/narrowband/narrowbandEq,
  `inout`, `septopics`, property; it never calls `done` (D10).
- **R-FUNCTION-14** All timers run in `nodeScope` with Node.js timer coercion (NaN/<1/>2^31-1 ms → 1 ms) so tests run
  in virtual time.
- **R-FUNCTION-15** (Knotengruen extension) `FunctionNodes(filterStateInContext = true)` keeps the filter's
  last values per topic (Node-RED `node.previous`, all modes incl. dead/narrow band, `inout`, `msg.reset`) in its node
  context, key `previous` (an object topic → value), default store: read once before the first message, written
  after every message that changed it; no extra flush (the store's `flushInterval` and the flush on close apply).
  Key `previousConfig` holds the node's configuration (all properties except `x`, `y`, `wires`, as Node-RED's
  `diffNodes` compares them). The stored values are discarded exactly when Node-RED would have created the node with
  a changed configuration (R-CORE-24): the deploy counts the node as changed (any compared property, e.g.
  name, settings, group; its group or a subflow template containing it changed; its tab's or the global env changed)
  or it was added. Moving the node or changing only its wires keeps them, as do restarts without a configuration
  change (runtime restart, full deploy, `stopFlows`/`startFlows`). When the runtime cannot tell (the first flows of a
  new runtime, e.g. loaded from storage after a process restart) the stored `previousConfig` is compared like
  `diffNodes`. Outputs are the same as with the option off in every
  mode. With a persistent default store (`localfilesystem`) a value seen before a restart is still filtered after it;
  the runtime's context clean-up deletes the state when a deploy removes the node. Store errors are reported like errors thrown by the input handler (`node.error(err, msg)`).
  `FunctionNodes` (the object) is the default: exactly Node-RED's in-memory state.

## Acceptance criteria
- [x] Spec ports: switch 105/112 (`SwitchNodeTest`), change 88/93 (`ChangeNodeTest`), range 17/17 (`RangeNodeTest`),
  template 25/25 (`TemplateNodeTest`), delay 56/56 (`DelayNodeTest`), trigger 39 `it`s / 53 cases (`TriggerNodeTest`),
  rbe 14/14 (`FilterNodeTest`); all skips are JSONata (listed in History).
- [x] Mustache: official mustache spec (comments, delimiters, interpolation, inverted, partials, sections) in
  `MustacheSpecTest`, plus `MustacheTest`, `TemplateNodeHookTest`.
- [x] Conformance: `conformance/cases/function/**`, `corpus/gaps/{switch,change,range,template,delay,trigger,rbe}/**`
  and `corpus/nodered-examples/function/**` PASS on jvm, android host and node, except the allowlisted
  `corpus/gaps/template/formats` (`conformance/expected-failures.json`).
- [x] Gate `./gradlew :nodes-function:check :nodes-function:koverVerify` and `:mustache:check :mustache:koverVerify`
  green (≥80 % line coverage).
- [x] Divergences recorded in `docs/reference/compatibility.md`.

## Scenarios
```gherkin
@acceptance
Feature: switch

  Scenario: Route by value to the matching output
    Given a flow "host in 'in' -> switch (payload: == 'a' -> 1, else -> 2)" with output 1 -> host out "a" and output 2 -> host out "other"
    When the host sends payloads "a" and "b" on channel "in"
    Then channel "a" receives payload "a" and channel "other" receives payload "b"

  Scenario: Switch with a JSONata rule fails visibly
    Given a flow "host in 'in' -> switch (rule jsonata_exp) -> host out 'out'"
    When the host starts the runtime and sends a message on channel "in"
    Then the logs contain an error "unsupported: jsonata" for the switch node
    And channel "out" receives nothing
```

```gherkin
Feature: switch rules and sequences
  # covered by: SwitchNodeTest (all rule types, "should match regex with ignore-case flag set true", repair cases);
  # conformance corpus/gaps/switch/*, function/switch/regex-errors-and-types, corpus/nodered-examples/function/switch/07-recreate-message-sequence

  Scenario: Recreate message sequences
    Given a switch with repair enabled after a split node
    When a 4-part sequence passes
    Then each output carries a new sequence with consistent msg.parts
```

```gherkin
@acceptance
Feature: change

  Scenario: Set, move and delete properties
    Given a flow "host in 'in' -> change (set payload.b = 2, move payload.a to topic, delete payload.c) -> host out 'out'"
    When the host sends payload {"a":"t","c":3} on channel "in"
    Then channel "out" receives payload {"b":2} and topic "t"

  Scenario: Set flow context from a message
    Given a flow "host in 'in' -> change (set flow.last = msg.payload)"
    When the host sends payload 42 on channel "in"
    Then the flow context "last" of that tab is 42
```

```gherkin
Feature: change details
  # covered by: ChangeNodeTest ("change - supports regex groups", "set - deep copies the property if selected",
  # "set - reports invalid jsonata expression"); conformance corpus/gaps/change/*, function/change/quirks

  Scenario: Regex replacement uses JS substitution rules
    Given a change rule replacing regex "(\w+)@" with "$1 at "
    When payload "me@x" arrives
    Then the payload is "me at x"
```

```gherkin
Feature: range
  # covered by: RangeNodeTest; conformance function/range/round-and-roll, corpus/gaps/range/*, corpus/nodered-examples/function/range/*

  Scenario: Scale and round
    Given a range node 0..10 -> 0..100 with round
    When payload 3.33 arrives
    Then the payload is 33
```

```gherkin
@acceptance
Feature: template

  Scenario: Render a mustache template from the message
    Given a flow "host in 'in' -> template ('Hello {{payload.name}}!') -> host out 'out'"
    When the host sends payload {"name":"Ada"} on channel "in"
    Then channel "out" receives payload "Hello Ada!"

  Scenario: Parse the result as JSON
    Given a flow "host in 'in' -> template ('{\"v\": {{payload}} }', output json) -> host out 'out'"
    When the host sends payload 5 on channel "in"
    Then channel "out" receives payload {"v":5}
```

```gherkin
Feature: template details
  # covered by: TemplateNodeTest ("should modify payload from persistable flow context", "should raise error if passed bad template",
  # "should handle escape characters in Mustache format and JSON output mode"); TemplateNodeYamlTest;
  # conformance function/template/{json-output,yaml-output,quirks}, corpus/gaps/template/{field-context,mustache-features,output-errors}

  Scenario: Unsupported YAML construct
    Given a template with output yaml whose result is an indented (nested) mapping
    When a message arrives
    Then the node reports "unsupported: yaml indentation"
```

```gherkin
@acceptance
Feature: delay and trigger

  Scenario: Delay a message
    Given a flow "host in 'in' -> delay (2 s) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives it after 2 seconds, not before

  Scenario: Rate limit drops intermediate messages
    Given a flow "host in 'in' -> delay (rate 1 msg/s, drop) -> host out 'out'"
    When the host sends 5 messages within 100 ms
    Then channel "out" receives only the first message

  Scenario: Watchdog trigger
    Given a flow "host in 'in' -> trigger (send nothing, then 'timeout' after 1 s, extend) -> host out 'out'"
    When the host sends a message every 500 ms for 2 s and then stops
    Then channel "out" receives exactly one payload "timeout", 1 s after the last message
```

```gherkin
Feature: delay/trigger details
  # covered by: DelayNodeTest ("can reset delay queue", "can part flush and reset rate limit queue",
  # "calls done when rated message is flushed"); TriggerNodeTest ("should handle multiple topics individually, and extend one, if asked to do so",
  # "should be able to apply mustache templates to payloads"); conformance function/delay/*, function/trigger/*, corpus/gaps/delay/*, corpus/gaps/trigger/*

  Scenario: msg.flush releases queued messages
    Given a delay node in rate-limit queue mode holding 3 messages
    When a message with flush = 2 arrives
    Then 2 queued messages are sent immediately
```

```gherkin
@acceptance
Feature: filter (rbe)

  Scenario: Report by exception
    Given a flow "host in 'in' -> filter (rbe) -> host out 'out'"
    When the host sends payloads 1, 1, 2, 2, 1 on channel "in"
    Then channel "out" receives payloads 1, 2, 1
```

```gherkin
Feature: filter bands
  # covered by: FilterNodeTest ("should only send output if x away from original value (deadbandEq)",
  # "should warn if no number found in deadband mode"); conformance function/rbe/quirks, corpus/gaps/rbe/*

  Scenario: Deadband
    Given a filter in deadband mode with gap 10
    When payloads 0, 5, 11 arrive
    Then payloads 0 and 11 are sent
```

```gherkin
@acceptance
Feature: filter state in node context

  Background:
    Given a Knotengruen runtime with the common, function and host nodes
    And a runtime with a localfilesystem default context store
    And a flow "host in 'in' -> filter (rbe) -> host out 'out'"

  Scenario: The filter blocks a value seen before a restart when its state is in node context
    Given the host keeps the filter state in node context
    And the runtime is started
    And the host sends payloads 1 on channel "in"
    And channel "out" receives payloads 1
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    And the host sends payloads 1, 2 on channel "in"
    Then channel "out" receives payloads 2

  Scenario: The filter passes a value seen before a restart by default
    Given the runtime is started
    And the host sends payloads 1 on channel "in"
    And channel "out" receives payloads 1
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    And the host sends payloads 1, 2 on channel "in"
    Then channel "out" receives payloads 1, 2

  Scenario: Removing the filter deletes its state in node context
    Given the host keeps the filter state in node context
    And the runtime is started
    And the host sends payloads 1 on channel "in"
    And channel "out" receives payloads 1
    When the host deploys the flows without node "f"
    And then deploys the original flows again
    And the host sends payloads 1 on channel "in"
    Then channel "out" receives payloads 1, 1
```

```gherkin
@acceptance
Feature: function node options

  Scenario Outline: Switch rule types decide the output
    Given a flow "host in 'in' -> switch (payload: <rule>, else) -> host out 'match' / host out 'other'"
    When the host sends payload <payload> on channel "in"
    Then channel "<channel>" receives it and the other channel receives nothing
    # rules: neq, lt/lte/gt/gte with JS loose comparison, btwn, cont, regex (case, lookbehind), true, false, null,
    # nnull, istype (array, number, json), empty, nempty, hask, eq of "1" and 1

  Scenario Outline: Change rules set, change and move typed values
    Given a flow "host in 'in' -> change (<rule>) -> host out 'out'"
    When the host sends <msg> on channel "in"
    Then channel "out" receives a message whose "<path>" is <value>
    # set num/bool/json/msg (deep copy), change a substring, a regex with $-groups, a whole number; move

  Scenario Outline: Range scales, clamps, rolls and rounds
    Given a flow "host in 'in' -> range (0..10 -> 0..100, <action>, round <round>) -> host out 'out'"
    When the host sends payload <in> on channel "in"
    Then channel "out" receives a message with payload <out>

  Scenario: Range drops values outside the input range
    Given a flow "host in 'in' -> range (0..10 -> 0..100, drop) -> host out 'out'"
    When the host sends payloads 15, 5 on channel "in"
    Then channel "out" receives payloads 50

  Scenario Outline: Trigger sends a first and a second message
    Given a flow "host in 'in' -> trigger (<op1> then <op2> after 1 s, <outputs> output(s)) -> host out 'out' / 'second'"
    When the host sends payload "go" on channel "in"
    Then channel "out" receives payloads <first> and channel "<second channel>" receives payload <second>

  Scenario: Trigger is reset by a reset payload
    Given a flow "host in 'in' -> trigger ('start' then 'end' after 1 s, reset payload 'stop') -> host out 'out'"
    When the host sends payloads "go", "stop" on channel "in"
    Then channel "out" receives payloads "start"

  Scenario Outline: Delay queues, overrides, flushes and resets
    Given a flow "host in 'in' -> delay (<mode>) -> host out 'out'"
    When the host sends <messages> on channel "in"
    Then channel "out" <received>
    # rate limit queueing all messages, per-topic queue, msg.delay override, msg.reset, msg.flush

  Scenario Outline: Template output formats
    Given a flow "host in 'in' -> template (<template>, output <output>) -> host out 'out'"
    When the host sends payload {"n": 2, "s": "x"} on channel "in"
    Then channel "out" receives a message with payload <result>

  Scenario Outline: Regular expressions in change rules behave like JavaScript
    Given a flow "host in 'in' -> change (replace regex <regex> with <replacement> in payload) -> host out 'out'"
    When the host sends payload <in> on channel "in"
    Then channel "out" receives a message with payload <out>
    # groups $1/$2, named groups $<n>, $&, $` and $', backreferences, \b, lookahead, negated classes,
    # empty matches

  Scenario Outline: Numbers are rendered like JavaScript
    Given a flow "host in 'in' -> template ('{{payload}}') -> host out 'out'"
    When the host sends payload <number> on channel "in"
    Then channel "out" receives a message with payload "<text>"

  Scenario Outline: Filter bands block small changes
    Given a flow "host in 'in' -> filter (<func>, gap <gap>) -> host out 'out'"
    When the host sends payloads <in> on channel "in"
    Then channel "out" receives payloads <out>
```

## Out of scope / deferred
- JSONata (switch/change/typed inputs, trigger/typed-input `jsonata`): docs/project/DECISIONS.md › Deferred › JSONata.
- `function` and `exec` nodes: docs/project/DECISIONS.md › Deferred.
- Template YAML beyond the flat subset: docs/project/DECISIONS.md › Deferred › Template node YAML output.
- Mustache lambdas, `~inheritance`, `~dynamic-names` (no JS functions in the value model; unsupported by mustache.js).

## Divergences
- `docs/reference/compatibility.md` › 3. Behavioural divergences › Nodes: delay (rate limit, drop mode).
- › Runtime: Message ordering (microtask, template), Regular expressions, `nodeMessageBufferMaxLength`, Message value
  model (mustache lambdas), Error texts (D26).
- › 2. Unsupported features: template YAML, Expressions (JSONata).

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `10-switch_spec.js`, JSONata deferred: "should handle JSONata expression", "should handle flow and global
  contexts with JSONata expression", "should handle persistable flow and global contexts with JSONata expression",
  "should take head of message sequence (w. JSONata)", "should check JSONata expression is true", "should be able to
  use $I in JSONata expression", "should be able to use $N in JSONata expression". "should handle invalid jsonata
  expression" is adapted to the construction-time `unsupported: jsonata` error.
- `15-change_spec.js`, JSONata deferred: "changes the value using jsonata", "changes the value using flow context
  with jsonata", "… global context with jsonata", "… persistable flow context with jsonata", "… persistable global
  context with jsonata". "reports invalid jsonata expression" is adapted like the switch case.
- `16-range_spec.js`, `80-template_spec.js`, `89-delay_spec.js`, `89-trigger_spec.js`, `rbe_spec.js`: all ported.
- mustache spec: the optional files `~lambdas` (no functions in the value model), `~inheritance` and
  `~dynamic-names` (not supported by mustache.js either) are not run.
