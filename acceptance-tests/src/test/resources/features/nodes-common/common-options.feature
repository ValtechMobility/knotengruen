@acceptance @spec:nodes-common
Feature: Common node options: inject properties, debug formats, catch and status scopes

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  Scenario Outline: Inject sets typed properties
    # host in 'in' -> inject (property x of type <type> = <value>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["inj"]]},
        {"id": "inj", "type": "inject", "props": [{"p": "payload", "v": "p", "vt": "str"}, {"p": "x", "v": "<value>", "vt": "<type>"}],
         "repeat": "", "crontab": "", "once": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives a message whose "x" is <result>

    Examples:
      | type | value             | result            |
      | str  | text              | "text"            |
      | num  | 1.5               | 1.5               |
      | bool | true              | true              |
      | json | {\"a\": [1, null]} | {"a": [1, null]}  |

  Scenario Outline: Debug shows values in the sidebar format
    # host in 'in' -> debug (<complete>)
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["dbg"]]},
        {"id": "dbg", "type": "debug", "active": true, "tosidebar": true, "complete": "<complete>", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends <msg> on channel "in"
    Then debugMessages emits a message for debug node "dbg" with msg <shown> and format "<format>"

    Examples:
      | complete  | msg                                        | shown              | format   |
      | payload   | {"payload": 1.5}                           | 1.5                | number   |
      | payload   | {"payload": true}                          | true               | boolean  |
      | payload   | {"payload": [1, "x", {"y": null}]}         | [1, "x", {"y": null}] | array[3] |
      | payload.a | {"payload": {"a": {"b": [1, 2]}}}          | {"b": [1, 2]}      | Object   |
      | topic     | {"payload": 1, "topic": {"t": 1}}          | {"t": 1}           | Object   |

  Scenario: A scoped catch handles an error and the uncaught catch stays silent
    # host in 'in' -> template (output JSON from invalid text); catch [chg] -> host out 'scoped'; catch (uncaught) -> host out 'uncaught'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "template", "field": "payload", "fieldType": "msg", "format": "handlebars",
         "syntax": "mustache", "template": "{bad", "output": "json", "wires": [[]]},
        {"id": "c1", "type": "catch", "scope": ["chg"], "uncaught": false, "wires": [["scoped"]]},
        {"id": "c2", "type": "catch", "scope": null, "uncaught": true, "wires": [["uncaught"]]},
        {"id": "scoped", "type": "host out", "channel": "scoped", "wires": []},
        {"id": "uncaught", "type": "host out", "channel": "uncaught", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "scoped" receives a message whose "error.source.id" is "chg"
    And channel "uncaught" receives nothing

  Scenario: A scoped status node only reports its nodes
    # host in 'a' -> debug d1 (status); host in 'b' -> debug d2 (status); status [d1] -> host out 'status'
    Given the flows:
      """json
      [
        {"id": "ha", "type": "host in", "channel": "a", "wires": [["d1"]]},
        {"id": "hb", "type": "host in", "channel": "b", "wires": [["d2"]]},
        {"id": "d1", "type": "debug", "active": true, "tosidebar": false, "complete": "payload", "tostatus": true,
         "statusType": "auto", "statusVal": "", "wires": []},
        {"id": "d2", "type": "debug", "active": true, "tosidebar": false, "complete": "payload", "tostatus": true,
         "statusType": "auto", "statusVal": "", "wires": []},
        {"id": "st", "type": "status", "scope": ["d1"], "wires": [["status"]]},
        {"id": "status", "type": "host out", "channel": "status", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload "first" on channel "a"
    And the host sends payload "second" on channel "b"
    Then channel "status" receives a message whose "status.text" is "first"
    And channel "status" receives a message whose "status.source.id" is "d1"
    And channel "status" received exactly 1 message
