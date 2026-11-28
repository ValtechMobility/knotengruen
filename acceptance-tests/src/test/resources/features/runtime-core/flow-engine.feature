@acceptance @spec:runtime-core
Feature: Flow engine

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  Scenario: A message wired to two nodes reaches both as independent objects
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["a", "b"]]},
        {"id": "a", "type": "host out", "channel": "a", "wires": []},
        {"id": "b", "type": "host out", "channel": "b", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "a" and channel "b" each receive a message with payload 1
    And both messages have the same "_msgid"
    And changing the message from channel "a" does not change the message from channel "b"

  Scenario: An error reported by a node reaches the catch node of its tab
    Given a host node type "fail" that calls done with the error "boom"
    # host in 'in' -> fail; catch (all nodes) -> host out 'errors'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["f"]]},
        {"id": "f", "type": "fail", "wires": []},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "errors" receives a message whose "error.message" is "boom"
    And "error.source.type" is "fail"
    And no uncaught error is reported

  Scenario: A finished message triggers the complete node watching that node
    # host in 'in' -> change (set payload 'x') -> host out 'out'; complete (change) -> host out 'done'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [{"t": "set", "p": "payload", "pt": "msg", "to": "x", "tot": "str"}],
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "cmp", "type": "complete", "scope": ["chg"], "uncaught": false, "wires": [["done"]]},
        {"id": "done", "type": "host out", "channel": "done", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "done" receives a message with payload "x"

  Scenario: Node status reaches the status node of the tab and the host
    Given a host node type "probe" that sets status {"fill": "green", "shape": "dot", "text": "ok"} on input
    # host in 'in' -> probe; status (all nodes) -> host out 'status'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["probe1"]]},
        {"id": "probe1", "type": "probe", "wires": []},
        {"id": "st", "type": "status", "scope": null, "wires": [["status"]]},
        {"id": "status", "type": "host out", "channel": "status", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "status" receives a message whose "status.text" is "ok"
    And the statuses flow reports "ok" for node "probe1"

  Scenario: Link out reaches link in on another tab
    Given the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1"},
        {"id": "t2", "type": "tab", "label": "Tab 2"},
        {"id": "hin", "type": "host in", "z": "t1", "channel": "in", "wires": [["lo"]]},
        {"id": "lo", "type": "link out", "z": "t1", "mode": "link", "links": ["li"], "wires": []},
        {"id": "li", "type": "link in", "z": "t2", "links": ["lo"], "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "t2", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": "hi"} on channel "in"
    Then channel "out" receives a message with payload "hi"

  Scenario: Subflow instances use their own environment
    # subflow template (env NAME="template") with change (set payload to env NAME);
    # host in 'in' -> subflow instance (env NAME='instance') -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1"},
        {"id": "sf", "type": "subflow", "name": "SF", "env": [{"name": "NAME", "value": "template", "type": "str"}],
         "in": [{"x": 0, "y": 0, "wires": [{"id": "sf-chg"}]}], "out": [{"x": 0, "y": 0, "wires": [{"id": "sf-chg", "port": 0}]}]},
        {"id": "sf-chg", "type": "change", "z": "sf", "x": 10, "y": 10,
         "rules": [{"t": "set", "p": "payload", "pt": "msg", "to": "NAME", "tot": "env"}], "wires": [[]]},
        {"id": "hin", "type": "host in", "z": "t1", "channel": "in", "wires": [["inst"]]},
        {"id": "inst", "type": "subflow:sf", "z": "t1", "env": [{"name": "NAME", "value": "instance", "type": "str"}],
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "t1", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "out" receives a message with payload "instance"

  Scenario: Environment variables resolve through group, tab and host environment
    Given the host environment has GREETING="hello" and REGION="eu"
    # a tab with env REGION="tab" and a group with env REGION="group" containing
    # host in 'in' -> change (set payload to env REGION, set topic to env GREETING) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1", "env": [{"name": "REGION", "value": "tab", "type": "str"}]},
        {"id": "g1", "type": "group", "z": "t1", "nodes": ["hin", "chg", "out"],
         "env": [{"name": "REGION", "value": "group", "type": "str"}]},
        {"id": "hin", "type": "host in", "z": "t1", "g": "g1", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "z": "t1", "g": "g1", "rules": [
          {"t": "set", "p": "payload", "pt": "msg", "to": "REGION", "tot": "env"},
          {"t": "set", "p": "topic", "pt": "msg", "to": "GREETING", "tot": "env"}], "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "t1", "g": "g1", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "out" receives a message with payload "group" and topic "hello"

  Scenario: A modified-nodes deploy restarts only the changed node
    Given a host node type "probe" that counts starts and closes
    And the flows:
      """json
      [
        {"id": "p1", "type": "probe", "name": "one", "wires": []},
        {"id": "p2", "type": "probe", "name": "two", "wires": []}
      ]
      """
    And the runtime is started
    When the host deploys the flows with a changed name of "p2" as a "nodes" deploy
    Then "p2" was closed once and started twice
    And "p1" was started once and never closed

  Scenario: A flow that fails to start does not stop the other flows
    # tab 1: a config node that references itself; tab 2: host in 'in' -> host out 'out'
    Given a host config node type "loop-config" with credential "token"
    And the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1"},
        {"id": "cfg", "type": "loop-config", "z": "t1", "server": "cfg"},
        {"id": "t2", "type": "tab", "label": "Tab 2"},
        {"id": "hin", "type": "host in", "z": "t2", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "t2", "channel": "out", "wires": []}
      ]
      """
    When the runtime is started
    Then an ERROR log record with the flow id "t1" contains "Circular config node dependency detected"
    And sending {"payload": 1} on channel "in" delivers it to channel "out"

  Scenario: A global cred environment variable resolves after a deploy with inline credentials
    # global-config with env TOKEN (type cred) and inline credentials {"map": {"TOKEN": "s3cret"}};
    # host in 'in' -> change (set payload to env TOKEN) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1"},
        {"id": "gc", "type": "global-config", "env": [{"name": "TOKEN", "value": "", "type": "cred"}],
         "credentials": {"map": {"TOKEN": "s3cret"}}},
        {"id": "hin", "type": "host in", "z": "t1", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "z": "t1", "rules": [{"t": "set", "p": "payload", "pt": "msg", "to": "TOKEN", "tot": "env"}],
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "t1", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then channel "out" receives a message with payload "s3cret"
    And after redeploying the same flows with credentials {"map": {"TOKEN": "__PWRD__", "has_TOKEN": true}} the payload is still "s3cret"

  Scenario: A flow with cyclic group nesting starts
    Given the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1"},
        {"id": "g1", "type": "group", "z": "t1", "g": "g2", "nodes": ["hin", "out"]},
        {"id": "g2", "type": "group", "z": "t1", "g": "g1", "nodes": ["g1"]},
        {"id": "hin", "type": "host in", "z": "t1", "g": "g1", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "z": "t1", "g": "g1", "channel": "out", "wires": []}
      ]
      """
    When the runtime is started
    Then the host receives on channel "out" what it sends on channel "in"
