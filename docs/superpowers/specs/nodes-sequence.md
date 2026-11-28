# Sequence nodes (split, join, sort, batch)
- **Modules:** `:nodes-sequence` (`SequenceNodes`)
- **Decisions:** D8, D10, D26; deferred JSONata

## Scope
The Node-RED 5.0.8 `sequence` nodes split, join, sort and batch, and the `msg.parts` contract they share
(`docs/project/node-red-runtime-reference.md` §6). Shared JS helpers live in `SequenceSupport.kt`. Sequence repair in switch
is part of `nodes-function.md`.

## Requirements
- **R-SEQUENCE-1** `SequenceNodes` registers split (`node-red/split`), join (`node-red/split`, like Node-RED's
  `17-split.js`), sort (`node-red/sort`) and batch (`node-red/batch`).
- **R-SEQUENCE-2** split behaves as Node-RED 5.0.8: strings by delimiter (`str`), binary delimiter (`bin`) or fixed
  length (`len`), Buffers, arrays (`arraySplt`), objects (`addname`), stream mode, `msg.parts` incl. `ch`/`len`/`key`,
  and its quirks (last Buffer part `parts.count = node.c++`; undefined property dropped without `done`; stream-mode
  `done` deferred until the data is sent).
- **R-SEQUENCE-3** join behaves as Node-RED 5.0.8 in `auto` and `custom` modes: build string/Buffer/array/key-value
  object/merged object, `count`, `timeout`, `msg.complete`, `msg.reset`, `msg.restartTimeout`, `accumulate` (boolean
  `true` only), `joiner`/`joinerType`, `useparts`, JS `Object.assign` merge semantics.
- **R-SEQUENCE-4** join `reduce` mode fails every message with an `unsupported: jsonata` error (routed to catch; `error.message` is `Error: unsupported: jsonata`).
- **R-SEQUENCE-5** sort behaves as Node-RED 5.0.8: sort an array property or a message sequence by a message property,
  ascending/descending, `as_num`, JS comparison semantics and V8's sort order for < 64 elements, buffer limit; key-read
  errors report `TypeError … reading 'catch'` and drop the group (quirk).
- **R-SEQUENCE-6** sort by a JSONata key (`msgKeyType`/`seqKeyType` `jsonata`) fails every message with
  `done("unsupported: jsonata")`.
- **R-SEQUENCE-7** batch behaves as Node-RED 5.0.8: `count` (with `overlap`, `honourParts`), `interval` (with
  `allowEmptySequence`), `concat` of complete sequences of configured topics, `msg.reset`, and its overflow quirks.
- **R-SEQUENCE-8** All sequence nodes honour `nodeMessageBufferMaxLength` (read once per node) with Node-RED's
  "too many pending messages" errors, call `done` for every message as the messaging-API spec requires, and run timers
  in `nodeScope`.
- **R-SEQUENCE-9** Hardening: join never materialises a group array larger than 2^20 entries.
  A message that would write an array index ≥ 2^20 (1 048 576) into a group array (`msg.parts.index`, or an object
  key / merged key into a group that is an array) fails with `done("unsupported: sparse array index <n>")` (routed to
  catch) and is not added to its group; a message that would grow the group arrays of the node beyond 2^20 entries in
  total (all open groups together) fails with `unsupported: join group arrays with more than 1048576 entries in
  total`; the group and other groups are unaffected. Node-RED builds a sparse
  JS array instead.

## Acceptance criteria
- [x] Spec ports: `17-split_spec.js` SPLIT 20/20, JOIN 34/59 (+ messaging API 10/12) (`SplitNodeTest`,
  `JoinNodeTest`, `MessagingApiTest`); `18-sort_spec.js` 23/33 (`SortNodeTest`); `19-batch_spec.js` 28/28
  (`BatchNodeTest`, `MessagingApiTest`). All skips are JSONata (reduce mode, sort by expression), replaced by one
  `unsupported: jsonata` test each.
- [x] Conformance: `conformance/cases/sequence/**`, `corpus/gaps/{split,join,sort,batch}/**` and
  `corpus/nodered-examples/sequence/**` PASS on jvm, android host and node (`AggregateConformanceTest`, module
  `ConformanceTest`).
- [x] Gate `./gradlew :nodes-sequence:check :nodes-sequence:koverVerify` green (≥80 % line coverage; 92 % when added).
- [x] Divergences recorded in `docs/reference/compatibility.md`.

## Scenarios
```gherkin
@acceptance
Feature: split and join

  Scenario: Split an array into messages
    Given a flow "host in 'in' -> split -> host out 'out'"
    When the host sends payload [1,2,3] on channel "in"
    Then channel "out" receives 3 messages with payloads 1, 2, 3 and parts.index 0, 1, 2 and parts.count 3

  Scenario: Split then join restores the original payload
    Given a flow "host in 'in' -> split -> join (auto) -> host out 'out'"
    When the host sends payload "hello\nworld" on channel "in"
    Then channel "out" receives one message with payload "hello\nworld"

  Scenario: Join after a count into an array
    Given a flow "host in 'in' -> join (custom, array, count 3) -> host out 'out'"
    When the host sends payloads 1, 2, 3 on channel "in"
    Then channel "out" receives payload [1,2,3]

  Scenario: Join reduce mode fails visibly
    Given a flow "host in 'in' -> join (reduce) -> host out 'out'" and a catch node -> host out "errors"
    When the host sends a message on channel "in"
    Then channel "errors" receives the message with error.message "Error: unsupported: jsonata"
    And channel "out" receives nothing
```

```gherkin
Feature: split variants
  # covered by: SplitNodeTest ("should split a string on a specified char in stream mode", "should split a buffer on another buffer (streaming)",
  # "should split an object into pieces and overwrite their topics", "should handle invalid splt length");
  # conformance sequence/split/quirks, corpus/gaps/split/{stream,variants}

  Scenario: Stream mode carries the remainder
    Given a split on "\n" in stream mode
    When payloads "a\nb" and "c\n" arrive
    Then the messages "a" and "bc" are sent
```

```gherkin
Feature: join timing and control
  # covered by: JoinNodeTest ("should allow the timeout to be restarted", "should manually join things into an array, send when told complete",
  # "should accumulate a merged object"); MessagingApiTest "join - should call done() when the node is reset";
  # conformance sequence/join/quirks, corpus/gaps/join/{auto,complete-and-full,custom-builds,timeout,useparts}

  Scenario: Timeout sends the incomplete group
    Given a join with count 5 and timeout 1 s
    When 2 messages arrive
    Then after 1 s one message with the 2 payloads is sent
```

```gherkin
@acceptance
Feature: sort

  Scenario: Sort an array payload numerically
    Given a flow "host in 'in' -> sort (payload, as number, ascending) -> host out 'out'"
    When the host sends payload ["10","9","1"] on channel "in"
    Then channel "out" receives payload ["1","9","10"]

  Scenario: Sort a message sequence
    Given a flow "host in 'in' -> split -> sort (sequence by payload, descending) -> join (auto) -> host out 'out'"
    When the host sends payload [2,3,1] on channel "in"
    Then channel "out" receives payload [3,2,1]
```

```gherkin
Feature: sort limits and errors
  # covered by: SortNodeTest ("should handle too many pending messages", "sorts undefined elements last and keeps non-arrays unsent");
  # MessagingApiTest "sort - should call done() regardless of buffer overflow (same group)"; conformance sequence/sort/values, corpus/gaps/sort/array-and-sequence

  Scenario: Sort by JSONata expression
    Given a sort node with key type jsonata
    When a message arrives
    Then the message fails with "unsupported: jsonata"
```

```gherkin
@acceptance
Feature: batch

  Scenario: Batch by count
    Given a flow "host in 'in' -> batch (count 2) -> join (auto) -> host out 'out'"
    When the host sends payloads 1, 2, 3, 4 on channel "in"
    Then channel "out" receives payloads [1,2] and [3,4]
```

```gherkin
Feature: batch modes
  # covered by: BatchNodeTest ("should create seq with count and overlap", "should create seq with interval & send empty seq",
  # "should concat two seq (mixed)", "should handle reset (concat)"); MessagingApiTest batch cases;
  # conformance sequence/batch/modes, corpus/gaps/batch/{count,interval,concat-honour-parts}, corpus/nodered-examples/sequence/batch/03-concatenate-mode

  Scenario: Batch by interval
    Given a batch node with interval 1 s
    When 3 messages arrive within the first second
    Then one sequence of 3 messages is sent at 1 s
```

```gherkin
@acceptance
Feature: join robustness
  Scenario: A huge msg.parts.index is rejected without allocating
    Given a flow "host in 'in' -> join (auto) -> host out 'out'" and a catch node wired to "host out 'errors'"
    When the host sends {"payload": 1, "parts": {"id": "x", "index": 2000000000, "count": 2, "type": "array"}}
    Then channel "errors" receives a message whose "error.message" is "Error: unsupported: sparse array index 2000000000"
    And the runtime keeps processing messages
  # covered by: JoinNodeTest `join rejects a huge parts index (SEQ-1)`, `join rejects huge object keys and merged keys
  # into an array group (SEQ-1)`, `join bounds the group arrays of all groups together (SEQ-1)`
```

```gherkin
@acceptance
Feature: sequence node options

  Scenario Outline: Split strings, arrays and objects
    Given a flow "host in 'in' -> split (<options>) -> host out 'out'"
    When the host sends payload <payload> on channel "in"
    Then channel "out" receives payloads <parts>

  Scenario Outline: Join builds strings, objects and merged objects
    Given a flow "host in 'in' -> join (custom, <build>, count <count>) -> host out 'out'"
    When the host sends <messages> on channel "in"
    Then channel "out" receives a message with payload <result>

  Scenario: Join sends the group when msg.complete arrives
    Given a flow "host in 'in' -> join (custom, array, no count) -> host out 'out'"
    When the host sends payloads 1, 2 and a message with complete true on channel "in"
    Then channel "out" receives payload [1,2]

  Scenario: Join discards the group on msg.reset
    Given a flow "host in 'in' -> join (custom, array, count 2) -> host out 'out'"
    When the host sends payload 1, a message with reset true and payloads 2, 3 on channel "in"
    Then channel "out" receives payload [2,3]

  Scenario Outline: Batch by count with overlap
    Given a flow "host in 'in' -> batch (count <count>, overlap <overlap>) -> join (auto) -> host out 'out'"
    When the host sends payloads 1, 2, 3, 4, 5 on channel "in"
    Then channel "out" receives payloads <groups>

  Scenario Outline: Sort options
    Given a flow "host in 'in' -> sort (<target>, <order>, as number <as_num>) -> host out 'out'"
    When the host sends <msg> on channel "in"
    Then channel "out" receives a message whose "<target>" is <sorted>
    # mixed types sort with JS comparison semantics (e.g. [3, null, 1, "x"] -> ["x", null, 1, 3])
```

## Out of scope / deferred
- JSONata (join reduce, sort by expression): docs/project/DECISIONS.md › Deferred › JSONata.

## Divergences
- `docs/reference/compatibility.md` › 3. Behavioural divergences › Nodes: split (empty binary delimiter), sort (≥ 64 elements).
- › Runtime: `nodeMessageBufferMaxLength` (read once per node), Error texts (D26).
- › 2. Unsupported features: Expressions (JSONata), Messages (sparse array index, incl. join `parts.index`).

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `17-split_spec.js`: SPLIT 20/20; JOIN 34/59 and messaging API 10/12. Skipped 27, all JSONata reduce mode
  (`reduceExp`): the 21 "should reduce messages…" cases, "should handle too many pending messages for reduce mode", the
  4 "should handle invalid JSONata reduce/fixup expression…" cases, and messaging "should call done() when all messages
  are reduced" / "…regardless of buffer overflow". Replaced by one test that reduce mode fails each message with
  `unsupported: jsonata`.
- `18-sort_spec.js`: 23/33 — 10 JSONata sort-key cases skipped: the 4 "(exp, …)" cases, "should sort payload of
  objects", the 4 "…by context / persistable context (exp…)" cases and "should handle JSONata script error"; replaced
  by one `unsupported: jsonata` test.
- `19-batch_spec.js`: 28/28.
