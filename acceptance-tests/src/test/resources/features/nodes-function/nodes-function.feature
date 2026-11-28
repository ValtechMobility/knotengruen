@acceptance @spec:nodes-function
Feature: Function nodes: switch, change, template, delay, trigger, filter

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  # ---- switch ----

  Scenario: Route by value to the matching output
    # host in 'in' -> switch (payload: == 'a' -> 1, else -> 2); output 1 -> host out "a", output 2 -> host out "other"
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["sw"]]},
        {"id": "sw", "type": "switch", "property": "payload", "propertyType": "msg",
         "rules": [{"t": "eq", "v": "a", "vt": "str"}, {"t": "else"}], "checkall": "true", "repair": false,
         "outputs": 2, "wires": [["a"], ["other"]]},
        {"id": "a", "type": "host out", "channel": "a", "wires": []},
        {"id": "other", "type": "host out", "channel": "other", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads "a" and "b" on channel "in"
    Then channel "a" receives payloads "a"
    And channel "other" receives payloads "b"

  Scenario: Switch with a JSONata rule fails visibly
    # host in 'in' -> switch (rule jsonata_exp) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["sw"]]},
        {"id": "sw", "type": "switch", "property": "payload", "propertyType": "msg",
         "rules": [{"t": "jsonata_exp", "v": "payload = 1", "vt": "jsonata"}], "checkall": "true", "repair": false,
         "outputs": 1, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    When the host starts the runtime
    And the host sends a message on channel "in"
    Then the logs contain an error "unsupported: jsonata" for node "sw"
    And channel "out" receives nothing

  # ---- change ----

  Scenario: Set, move and delete properties
    # host in 'in' -> change (set payload.b = 2, move payload.a to topic, delete payload.c) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [
          {"t": "set", "p": "payload.b", "pt": "msg", "to": "2", "tot": "num"},
          {"t": "move", "p": "payload.a", "pt": "msg", "to": "topic", "tot": "msg"},
          {"t": "delete", "p": "payload.c", "pt": "msg"}], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload {"a": "t", "c": 3} on channel "in"
    Then channel "out" receives a message with payload {"b": 2} and topic "t"

  Scenario: Set flow context from a message
    # host in 'in' -> change (set flow.last = msg.payload)
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [{"t": "set", "p": "last", "pt": "flow", "to": "payload", "tot": "msg"}],
         "wires": [[]]}
      ]
      """
    And the runtime is started
    When the host sends payload 42 on channel "in"
    Then the flow context "last" of tab "t1" is 42

  # ---- template ----

  Scenario: Render a mustache template from the message
    # host in 'in' -> template ('Hello {{payload.name}}!') -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["tpl"]]},
        {"id": "tpl", "type": "template", "field": "payload", "fieldType": "msg", "format": "handlebars",
         "syntax": "mustache", "template": "Hello {{payload.name}}!", "output": "str", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload {"name": "Ada"} on channel "in"
    Then channel "out" receives a message with payload "Hello Ada!"

  Scenario: Parse the result as JSON
    # host in 'in' -> template ('{"v": {{payload}} }', output json) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["tpl"]]},
        {"id": "tpl", "type": "template", "field": "payload", "fieldType": "msg", "format": "json",
         "syntax": "mustache", "template": "{\"v\": {{payload}} }", "output": "json", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload 5 on channel "in"
    Then channel "out" receives a message with payload {"v": 5}

  # ---- delay and trigger ----

  Scenario: Delay a message
    # host in 'in' -> delay (2 s) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["d"]]},
        {"id": "d", "type": "delay", "pauseType": "delay", "timeout": "2", "timeoutUnits": "seconds", "rate": "1",
         "nbRateUnits": "1", "rateUnits": "second", "randomFirst": "1", "randomLast": "5", "randomUnits": "seconds",
         "drop": false, "allowrate": false, "outputs": 1, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives it after 2 seconds, not before

  Scenario: Rate limit drops intermediate messages
    # host in 'in' -> delay (rate 1 msg/s, drop) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["d"]]},
        {"id": "d", "type": "delay", "pauseType": "rate", "timeout": "5", "timeoutUnits": "seconds", "rate": "1",
         "nbRateUnits": "1", "rateUnits": "second", "drop": true, "allowrate": false, "outputs": 1, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends 5 messages within 100 ms on channel "in"
    Then channel "out" receives only the first message

  Scenario: Watchdog trigger
    # host in 'in' -> trigger (send nothing, then 'timeout' after 1 s, extend) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["t"]]},
        {"id": "t", "type": "trigger", "op1": "", "op1type": "nul", "op2": "timeout", "op2type": "str",
         "duration": "1", "extend": true, "overrideDelay": false, "units": "s", "reset": "", "bytopic": "all",
         "topic": "topic", "outputs": 1, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message every 500 ms for 2 s on channel "in" and then stops
    Then channel "out" receives exactly one payload "timeout", 1 s after the last message

  # ---- filter (rbe) ----

  Scenario: Report by exception
    # host in 'in' -> filter (rbe) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["f"]]},
        {"id": "f", "type": "rbe", "func": "rbe", "gap": "", "start": "", "inout": "out", "septopics": true,
         "property": "payload", "topi": "topic", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payloads 1, 1, 2, 2, 1 on channel "in"
    Then channel "out" receives payloads 1, 2, 1
