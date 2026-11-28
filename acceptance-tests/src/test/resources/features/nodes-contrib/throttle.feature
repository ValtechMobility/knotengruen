@acceptance @spec:nodes-contrib
Feature: contrib nodes: throttle

  Scenario: throttle in count mode passes every n-th message
    Given a Knotengruen runtime with the contrib and host nodes
    # host in 'in' -> throttle (count, 3) -> host out 'out'  (the spec's inject is the host's input here)
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["thr"]]},
        {"id": "thr", "type": "throttle", "name": "", "throttleType": "count", "countLimit": 3, "timeLimit": 0,
         "timeLimitType": "seconds", "blockSize": 0, "locked": false, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends 6 messages on channel "in"
    Then channel "out" receives payloads 0, 3
