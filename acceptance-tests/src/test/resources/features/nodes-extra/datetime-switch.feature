@acceptance @spec:nodes-extra
Feature: datetime_switch routing
  # The node reads the local time from the runtime's clock (KnotengruenConfig.clock) in the time zone of
  # ExtraNodes(timeZone): "the local time is" sets that clock (it follows virtual time from there), UTC here.

  Background:
    Given a Knotengruen runtime with the common and host nodes
    # host in 'in' -> datetime_switch [between T08:00 and T12:00; between T10:00 and T18:00; otherwise] -> host out 'a', 'b', 'c'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["dts"]]},
        {"id": "dts", "type": "datetime_switch", "name": "", "rules": [
          {"t": "btwn", "v": "T08:00", "vt": "str", "v2": "T12:00", "v2t": "str"},
          {"t": "btwn", "v": "T10:00", "vt": "str", "v2": "T18:00", "v2t": "str"},
          {"t": "else"}], "outputs": 3, "wires": [["a"], ["b"], ["c"]]},
        {"id": "a", "type": "host out", "channel": "a", "wires": []},
        {"id": "b", "type": "host out", "channel": "b", "wires": []},
        {"id": "c", "type": "host out", "channel": "c", "wires": []}
      ]
      """

  Scenario: The first matching rule gets the message
    Given the local time is 2024-03-12T11:00:00
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "a" receives the message unchanged
    And channels "b" and "c" receive nothing

  Scenario: Otherwise catches everything else
    Given the local time is 2024-03-12T20:00:00
    And the runtime is started
    When the host sends a message on channel "in"
    Then only channel "c" receives the message

  Scenario: No matching rule and no otherwise drops the message
    # host in 'in' -> datetime_switch [between T08:00 and T12:00] -> host out 'a'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["dts"]]},
        {"id": "dts", "type": "datetime_switch", "name": "", "rules": [
          {"t": "btwn", "v": "T08:00", "vt": "str", "v2": "T12:00", "v2t": "str"}], "outputs": 1, "wires": [["a"]]},
        {"id": "a", "type": "host out", "channel": "a", "wires": []}
      ]
      """
    And the local time is 2024-03-12T20:00:00
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "a" receives nothing
