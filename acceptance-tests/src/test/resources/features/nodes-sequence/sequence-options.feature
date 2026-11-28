@acceptance @spec:nodes-sequence
Feature: Sequence node options: split, join, batch and sort variants

  Background:
    Given a Knotengruen runtime with the common, function, sequence and host nodes

  Scenario Outline: Split strings, arrays and objects
    # host in 'in' -> split (<options>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["sp"]]},
        {"id": "sp", "type": "split", "splt": "<splt>", "spltType": "<spltType>", "arraySplt": <arraySplt>,
         "arraySpltType": "len", "stream": false, "addname": "<addname>", "property": "payload", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload <payload> on channel "in"
    Then channel "out" receives payloads <parts>

    Examples:
      | splt | spltType | arraySplt | addname | payload             | parts               |
      | ,    | str      | 1         |         | "a,b,,c"            | "a", "b", "", "c"   |
      | 2    | len      | 1         |         | "abcde"             | "ab", "cd", "e"     |
      | \\n  | str      | 2         |         | [1, 2, 3, 4, 5]     | [1, 2], [3, 4], [5] |
      | \\n  | str      | 1         | key     | {"x": 1, "y": "two"} | 1, "two"           |

  Scenario Outline: Join builds strings, objects and merged objects
    # host in 'in' -> join (custom, <build>, count <count>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "custom", "build": "<build>", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "<joiner>", "joinerType": "str", "useparts": false, "accumulate": false,
         "timeout": "", "count": "<count>", "reduceRight": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends <messages> on channel "in"
    Then channel "out" receives a message with payload <result>

    Examples:
      | build  | joiner | count | messages                                                                     | result             |
      | string | -      | 3     | {"payload": 1} and {"payload": "b"} and {"payload": true}                    | "1-b-true"         |
      | object |        | 2     | {"payload": 1, "topic": "a"} and {"payload": 2, "topic": "b"}                | {"a": 1, "b": 2}   |
      | merged |        | 3     | {"payload": {"x": 1, "y": 1}} and {"payload": {"y": 2, "z": 3}}              | {"x": 1, "y": 2, "z": 3} |
      | array  |        | 2     | {"payload": [1]} and {"payload": 2}                                          | [[1], 2]           |

  Scenario: Join sends the group when msg.complete arrives
    # host in 'in' -> join (custom, array, no count) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "custom", "build": "array", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "useparts": false, "accumulate": false,
         "timeout": "", "count": "", "reduceRight": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} and {"payload": 2} and {"complete": true} on channel "in"
    Then channel "out" receives a message with payload [1, 2]

  Scenario: Join discards the group on msg.reset
    # host in 'in' -> join (custom, array, count 2) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "custom", "build": "array", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "useparts": false, "accumulate": false,
         "timeout": "", "count": "2", "reduceRight": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} and {"reset": true} and {"payload": 2} and {"payload": 3} on channel "in"
    Then channel "out" receives payloads [2, 3]

  Scenario Outline: Batch by count with overlap
    # host in 'in' -> batch (count <count>, overlap <overlap>) -> join (auto) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["b"]]},
        {"id": "b", "type": "batch", "mode": "count", "count": <count>, "overlap": <overlap>, "interval": 1,
         "allowEmptySequence": false, "topics": [{"topic": ""}], "honourParts": false, "wires": [["j"]]},
        {"id": "j", "type": "join", "mode": "auto", "build": "array", "property": "payload", "propertyType": "msg",
         "key": "topic", "joiner": "\\n", "joinerType": "str", "useparts": false, "accumulate": false,
         "timeout": "", "count": "", "reduceRight": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads 1, 2, 3, 4, 5 on channel "in"
    Then channel "out" receives payloads <groups>

    Examples:
      | count | overlap | groups                 |
      | 2     | 0       | [1, 2], [3, 4]         |
      | 3     | 1       | [1, 2, 3], [3, 4, 5]   |
      | 2     | 1       | [1, 2], [2, 3], [3, 4], [4, 5] |

  Scenario Outline: Sort options
    # host in 'in' -> sort (<target>, <order>, as number <as_num>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["s"]]},
        {"id": "s", "type": "sort", "order": "<order>", "as_num": <as_num>, "target": "<target>", "targetType": "msg",
         "msgKey": "payload", "msgKeyType": "elem", "seqKey": "payload", "seqKeyType": "msg", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends <msg> on channel "in"
    Then channel "out" receives a message whose "<target>" is <sorted>

    Examples:
      | target  | order      | as_num | msg                                       | sorted                  |
      | payload | ascending  | false  | {"payload": ["b", "a", "10", "9"]}        | ["10", "9", "a", "b"]   |
      | payload | descending | true   | {"payload": ["10", "9", "100", "1"]}      | ["100", "10", "9", "1"] |
      | data    | ascending  | false  | {"data": [3, 1, 2]}                       | [1, 2, 3]               |
      | payload | ascending  | false  | {"payload": [3, null, 1, "x"]}            | ["x", null, 1, 3]       |
