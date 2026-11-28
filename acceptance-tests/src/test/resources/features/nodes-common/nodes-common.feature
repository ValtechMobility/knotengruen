@acceptance @spec:nodes-common
Feature: Common nodes: inject, debug, catch, status, complete, link

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  # ---- inject ----

  Scenario: Inject once at start sends the configured payload
    # inject (once, payload str 'hello', topic 't') -> host out channel 'out'
    Given the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}, {"p": "topic", "vt": "str"}], "payload": "hello",
         "payloadType": "str", "topic": "t", "once": true, "onceDelay": 0.1, "repeat": "", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    When the host starts the runtime
    Then channel "out" receives one message with payload "hello" and topic "t"

  Scenario: Repeating inject sends at the configured interval
    # inject (repeat 1 s, payload timestamp) -> host out channel 'out'
    Given the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "", "payloadType": "date",
         "once": false, "repeat": "1", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the runtime runs for 3.5 seconds
    Then channel "out" has received 3 messages with increasing numeric payloads

  Scenario: Inject with a JSONata property fails visibly
    # inject (once, payload jsonata '1+1') -> host out 'out'; catch -> host out 'errors'
    Given the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "1+1", "payloadType": "jsonata",
         "once": true, "onceDelay": 0.1, "repeat": "", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    When the host starts the runtime
    Then channel "out" receives nothing
    And channel "errors" receives a message whose "error.message" is "unsupported: jsonata"

  # ---- debug ----

  Scenario: Debug output is visible to the host
    # host in 'in' -> debug (complete: payload)
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["dbg"]]},
        {"id": "dbg", "type": "debug", "active": true, "tosidebar": true, "complete": "payload", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload {"a": 1} on channel "in"
    Then debugMessages emits a message for debug node "dbg" with msg {"a": 1} and format "Object"

  Scenario: Debug node shows its output as status
    # host in 'in' -> debug (tostatus, statusType auto)
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["dbg"]]},
        {"id": "dbg", "type": "debug", "active": true, "tosidebar": false, "complete": "payload", "tostatus": true,
         "statusType": "auto", "statusVal": "", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload "on" on channel "in"
    Then the statuses flow reports "on" for node "dbg"

  Scenario: Inactive debug node publishes nothing
    # host in 'in' -> debug (active false)
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["dbg"]]},
        {"id": "dbg", "type": "debug", "active": false, "tosidebar": true, "complete": "payload", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then debugMessages emits nothing

  # ---- catch, status, complete ----

  Scenario: Catch receives a node error
    # host in 'in' -> link call (target 'missing'); catch (all) -> host out 'errors'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["lc"]]},
        {"id": "lc", "type": "link call", "links": ["missing"], "linkType": "static", "timeout": "30", "wires": [[]]},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "errors" receives a message whose "error.source.type" is "link call"

  Scenario: Complete fires when a node finishes
    # host in 'in' -> junction; complete (scope: junction) -> host out 'done'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["j"]]},
        {"id": "j", "type": "junction", "wires": [[]]},
        {"id": "cmp", "type": "complete", "scope": ["j"], "uncaught": false, "wires": [["done"]]},
        {"id": "done", "type": "host out", "channel": "done", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload 1 on channel "in"
    Then channel "done" receives a message with payload 1

  # ---- link nodes ----

  Scenario: Link out reaches link in on another tab
    # tab A: host in 'in' -> link out (links: L); tab B: link in L -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "ta", "type": "tab", "label": "A"},
        {"id": "tb", "type": "tab", "label": "B"},
        {"id": "hin", "type": "host in", "z": "ta", "channel": "in", "wires": [["lo"]]},
        {"id": "lo", "type": "link out", "z": "ta", "mode": "link", "links": ["L"], "wires": []},
        {"id": "L", "type": "link in", "z": "tb", "name": "L", "links": ["lo"], "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "tb", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload "x" on channel "in"
    Then channel "out" receives a message with payload "x"

  Scenario: Link call returns the result
    # host in 'in' -> link call (static L) -> host out 'out'; link in L -> change (payload = 'r') -> link out (return)
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["lc"]]},
        {"id": "lc", "type": "link call", "links": ["L"], "linkType": "static", "timeout": "30", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "L", "type": "link in", "name": "L", "links": [], "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [{"t": "set", "p": "payload", "pt": "msg", "to": "r", "tot": "str"}],
         "wires": [["ret"]]},
        {"id": "ret", "type": "link out", "mode": "return", "links": [], "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload "q" on channel "in"
    Then channel "out" receives a message with payload "r"

  # ---- inject crontab robustness ----

  Scenario: A crontab that can never fire does not freeze the runtime
    # an inject node with crontab "0 0 31 2 *" and a host in 'in' -> host out 'out' pair
    Given the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "", "payloadType": "date",
         "repeat": "", "crontab": "0 0 31 2 *", "once": false, "wires": [[]]},
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    When the runtime is started
    Then node "inj" logs the error 'crontab "0 0 31 2 *" never fires'
    And the host receives on channel "out" what it sends on channel "in"
