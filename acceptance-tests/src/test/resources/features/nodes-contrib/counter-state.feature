@acceptance @spec:nodes-contrib
Feature: counter state in node context

  Background:
    Given a Knotengruen runtime with the contrib and host nodes
    And a runtime with a localfilesystem default context store
    # host in 'in' -> counter (init 0, step 1) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["cnt"]]},
        {"id": "cnt", "type": "counter", "name": "", "init": "0", "step": "1", "lower": null, "upper": null,
         "mode": "increment", "outputs": "1", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """

  Scenario: The counter continues after a restart when its state is in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    And the host sends a message on channel "in"
    Then channel "out" receives counts 3

  Scenario: The counter starts at its initial value after a restart by default
    Given the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1

  Scenario: Removing the counter deletes its state in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host deploys the flows without node "cnt"
    And then deploys the original flows again
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1, 2, 1

  Scenario: Editing the counter starts over when its state is in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host deploys the flows with "step" of node "cnt" set to "5"
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1, 2, 5

  Scenario: Moving the counter keeps its state in node context
    Given the host keeps the counter state in node context
    And the runtime is started
    And the host sends 2 messages on channel "in"
    And channel "out" receives counts 1, 2
    When the host deploys the flows with node "cnt" moved
    And the host sends a message on channel "in"
    Then channel "out" receives counts 1, 2, 3
