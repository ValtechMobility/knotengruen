@acceptance @spec:nodes-function
Feature: filter state in node context

  Background:
    Given a Knotengruen runtime with the common, function and host nodes
    And a runtime with a localfilesystem default context store
    # host in 'in' -> filter (rbe) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["f"]]},
        {"id": "f", "type": "rbe", "func": "rbe", "gap": "", "start": "", "inout": "out", "septopics": true,
         "property": "payload", "topi": "topic", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """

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
