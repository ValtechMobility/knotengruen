@acceptance @spec:nodes-extra
Feature: start node

  Background:
    Given a Knotengruen runtime with the common, extra and host nodes
    # start -> host out 'out'
    And the flows:
      """json
      [
        {"id": "s", "type": "start", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """

  Scenario: Fires once on the first start
    Given a runtime with a localfilesystem default context store
    When the host starts the runtime
    Then channel "out" receives one message after 100 ms

  Scenario: Does not fire again after a restart
    Given a runtime with a localfilesystem default context store
    And the flow has already fired once in this user directory
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    Then channel "out" receives nothing

  Scenario: Fires again after the node was removed and added again
    Given a runtime with a localfilesystem default context store
    And the flow has already fired once in this user directory
    When the host deploys the flows without node "s"
    And then deploys the original flows again
    Then channel "out" receives one message
