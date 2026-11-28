@acceptance @spec:nodes-sequence
Feature: Sequence nodes: split, join, sort, batch

  Background:
    Given a Knotengruen runtime with the common, function, sequence and host nodes

  # ---- split and join ----

  Scenario: Split an array into messages
    # host in 'in' -> split -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["s"]]},
        {"id": "s", "type": "split", "splt": "\\n", "spltType": "str", "arraySplt": 1, "arraySpltType": "len",
         "stream": false, "addname": "", "property": "payload", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload [1, 2, 3] on channel "in"
    Then channel "out" receives 3 messages with payloads 1, 2, 3 and parts.index 0, 1, 2 and parts.count 3

  Scenario: Split then join restores the original payload
    # host in 'in' -> split -> join (auto) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["s"]]},
        {"id": "s", "type": "split", "splt": "\\n", "spltType": "str", "arraySplt": 1, "arraySpltType": "len",
         "stream": false, "addname": "", "property": "payload", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "auto", "build": "object", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "accumulate": "false", "timeout": "", "count": "",
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload "hello\nworld" on channel "in"
    Then channel "out" receives payloads "hello\nworld"

  Scenario: Join after a count into an array
    # host in 'in' -> join (custom, array, count 3) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "custom", "build": "array", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "useparts": false, "accumulate": false, "timeout": "",
         "count": "3", "reduceRight": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads 1, 2, 3 on channel "in"
    Then channel "out" receives payloads [1, 2, 3]

  Scenario: Join reduce mode fails visibly
    # host in 'in' -> join (reduce) -> host out 'out'; catch -> host out "errors"
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "reduce", "build": "array", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "accumulate": false, "timeout": "", "count": "",
         "reduceRight": false, "reduceExp": "$A + payload", "reduceInit": "0", "reduceInitType": "num",
         "reduceFixup": "", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "errors" receives a message whose "error.message" is "Error: unsupported: jsonata"
    And channel "out" receives nothing

  # ---- sort ----

  Scenario: Sort an array payload numerically
    # host in 'in' -> sort (payload, as number, ascending) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["s"]]},
        {"id": "s", "type": "sort", "order": "ascending", "as_num": true, "target": "payload", "targetType": "msg",
         "msgKey": "payload", "msgKeyType": "elem", "seqKey": "payload", "seqKeyType": "msg", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload ["10", "9", "1"] on channel "in"
    Then channel "out" receives payloads ["1", "9", "10"]

  Scenario: Sort a message sequence
    # host in 'in' -> split -> sort (sequence by payload, descending) -> join (auto) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["sp"]]},
        {"id": "sp", "type": "split", "splt": "\\n", "spltType": "str", "arraySplt": 1, "arraySpltType": "len",
         "stream": false, "addname": "", "property": "payload", "wires": [["s"]]},
        {"id": "s", "type": "sort", "order": "descending", "as_num": false, "target": "", "targetType": "seq",
         "msgKey": "payload", "msgKeyType": "elem", "seqKey": "payload", "seqKeyType": "msg", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "auto", "build": "object", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "accumulate": "false", "timeout": "", "count": "",
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload [2, 3, 1] on channel "in"
    Then channel "out" receives payloads [3, 2, 1]

  # ---- batch ----

  Scenario: Batch by count
    # host in 'in' -> batch (count 2) -> join (auto) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["b"]]},
        {"id": "b", "type": "batch", "mode": "count", "count": 2, "overlap": 0, "interval": 1,
         "allowEmptySequence": false, "topics": [{"topic": ""}], "honourParts": false, "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "auto", "build": "object", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "accumulate": "false", "timeout": "", "count": "",
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads 1, 2, 3, 4 on channel "in"
    Then channel "out" receives payloads [1, 2] and [3, 4]

  # ---- join robustness ----

  Scenario: A huge msg.parts.index is rejected without allocating
    # host in 'in' -> join (auto) -> host out 'out'; catch -> host out 'errors'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "auto", "build": "object", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "accumulate": "false", "timeout": "", "count": "",
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1, "parts": {"id": "x", "index": 2000000000, "count": 2, "type": "array"}} on channel "in"
    Then channel "errors" receives a message whose "error.message" is "Error: unsupported: sparse array index 2000000000"
    And the runtime keeps processing messages: a complete 2-part sequence on channel "in" reaches channel "out" as ["a", "b"]
