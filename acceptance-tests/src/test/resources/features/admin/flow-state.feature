@acceptance @spec:admin @real-time
Feature: Editor stops and starts the flows
  # The editor's Deploy menu "Stop flows"/"Start flows" (POST /flows/state, R-ADMIN-21), over java.net.http.

  Background:
    Given a Knotengruen runtime with the common, function and host node modules
    And the runtime has a FileFlowStorage in a temporary directory
    # host in 'in' -> host out 'out'
    And the flows:
      """json
      [
        {"id": "in", "type": "host in", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """

  Scenario: Stopping the flows from the Deploy menu keeps them deployed
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    When the client sends POST /flows/state with {"state": "stop"}
    Then the response is 200 {"state": "stop"}
    And "/comms" delivers a "runtime-state" notification {"state": "stop"}
    And sending on channel "in" returns 0
    And "GET /flows" still returns the deployed flows
    And "GET /settings" reports "runtimeState" {"enabled": true, "ui": true}

  Scenario: Starting the flows again runs them
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the client sent POST /flows/state with {"state": "stop"}
    When the client sends POST /flows/state with {"state": "start"}
    Then the response is 200 {"state": "start"}
    And sending {"payload": 1} on channel "in" delivers a message with payload 1 to channel "out"

  Scenario: Stopped flows stay stopped after a restart
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the client sent POST /flows/state with {"state": "stop"}
    When the admin and the runtime are restarted on the same storage directory
    Then "GET /flows/state" answers {"state": "stop"}
    And sending on channel "in" returns 0
    And the storage file ".config.runtime.json" is {"runtimeFlowState": "stop"} indented with 4 spaces

  Scenario: A deploy while the flows are stopped stores them without starting them
    Given the runtime setting runtimeState is {"enabled": true, "ui": true}
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the client sent POST /flows/state with {"state": "stop"}
    # inject -> change -> debug
    When the client posts these flows to "/flows" with deployment type "full":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hello","payloadType":"str","x":100,"y":80,"wires":[["chg"]]},{"id":"chg","type":"change","z":"t1","rules":[{"t":"set","p":"payload","pt":"msg","to":"world","tot":"str"}],"x":300,"y":80,"wires":[["dbg"]]},{"id":"dbg","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","tostatus":true,"statusType":"auto","x":500,"y":80,"wires":[]}]
      """
    Then the response contains a new revision
    And the flow storage contains the deployed flows
    And "GET /flows/state" answers {"state": "stop"}

  Scenario: Without runtimeState the flows cannot be stopped from the editor
    Given the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    When the client sends POST /flows/state with {"state": "stop"}
    Then the response status is 404
    And "GET /flows/state" answers {"state": "start"}
    And "GET /settings" reports "runtimeState" {"enabled": false, "ui": false}
