@acceptance @spec:admin @real-time
Feature: Editor deploys flows onto an embedded runtime
  # The admin HTTP API and /comms are driven with java.net.http on a loopback port (real time).

  Background:
    Given a Knotengruen runtime with the common, function and host node modules

  Scenario: A deploy over the Admin API runs the flows
    Given a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    # inject -> change -> debug
    When the client posts these flows to "/flows" with deployment type "full":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hello","payloadType":"str","x":100,"y":80,"wires":[["chg"]]},{"id":"chg","type":"change","z":"t1","rules":[{"t":"set","p":"payload","pt":"msg","to":"world","tot":"str"}],"x":300,"y":80,"wires":[["dbg"]]},{"id":"dbg","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","tostatus":true,"statusType":"auto","x":500,"y":80,"wires":[]}]
      """
    Then the response contains a new revision
    And the runtime reports the deployed flows
    And "/comms" delivers a retained "notification/runtime-deploy" with that revision

  Scenario: The inject button reaches the debug sidebar
    Given a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    # inject -> change -> debug (status: auto)
    And these flows are deployed through "/flows":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hello","payloadType":"str","x":100,"y":80,"wires":[["chg"]]},{"id":"chg","type":"change","z":"t1","rules":[{"t":"set","p":"payload","pt":"msg","to":"world","tot":"str"}],"x":300,"y":80,"wires":[["dbg"]]},{"id":"dbg","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","tostatus":true,"statusType":"auto","x":500,"y":80,"wires":[]}]
      """
    When the client posts to "/inject/inj"
    Then "/comms" delivers a "debug" message with msg "world"
    And "/comms" delivers a "status/dbg" update with text "world"

  Scenario: A stale revision is rejected
    Given a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And flows were deployed with revision "r1" and redeployed since
    When the client posts flows with rev "r1" and deployment type "nodes"
    Then the response status is 409 with code "version_mismatch"
    And the running flows are unchanged

  Scenario: Editor deploys with unknown node types are stored and wait
    Given the runtime has a FileFlowStorage in a temporary directory
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    And these flows are deployed through "/flows":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"dbg","type":"debug","z":"t1","active":true,"tosidebar":true,"complete":"payload","tostatus":true,"statusType":"counter","x":500,"y":80,"wires":[]}]
      """
    And node "dbg" is running
    When the client deploys a flow that contains a node of type "not-installed"
    Then the response status is 200
    And the running flows are stopped
    And "/comms" delivers a "missing-types" runtime notification naming "not-installed"
    And the flow storage contains the deployed flows

  Scenario: Host bridge nodes deployed from the editor reach the host
    Given a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the host collects channel "out"
    # inject -> host out (channel "out")
    When the client deploys these flows and presses the inject button "inj":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"hi","payloadType":"str","x":100,"y":80,"wires":[["out"]]},{"id":"out","type":"host out","z":"t1","channel":"out","x":300,"y":80,"wires":[]}]
      """
    Then channel "out" receives a message with payload "hi"

  Scenario: Credentials are stored but never returned
    Given a host node type "secret" with credential "password" that sends it as payload
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the host collects channel "out"
    When the client deploys these flows with a password credential "s3cret":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"hin","type":"host in","z":"t1","channel":"in","x":100,"y":80,"wires":[["s"]]},{"id":"s","type":"secret","z":"t1","credentials":{"password":"s3cret"},"x":300,"y":80,"wires":[["out"]]},{"id":"out","type":"host out","z":"t1","channel":"out","x":500,"y":80,"wires":[]}]
      """
    Then "GET /credentials/secret/s" returns "has_password": true and no password value
    And the runtime node sees the credential "s3cret"

  Scenario: Runtime warnings appear in the debug sidebar
    Given a host node type "warner" that warns "careful" on input
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["w"]]},
        {"id": "w", "type": "warner", "wires": []}
      ]
      """
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    When the host sends a message on channel "in"
    Then "/comms" delivers a "debug" message carrying the WARN record "careful" of node "w"
    But with logsToDebugSidebar switched off no such message is delivered

  Scenario: Retained notifications are replayed when the admin starts late
    Given flows with the status nodes "keep" and "gone" are running before the admin is started
    And a later deploy removed the node "gone"
    When a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And an editor client connected to "/comms"
    Then the client receives the retained runtime-deploy and the status of node "keep"
    But no status of node "gone"

  Scenario: adminRoot prefixes all routes
    Given a KnotengruenAdmin for it started on a free port of 127.0.0.1 with adminRoot "/admin/"
    Then "GET /admin/settings" answers 200
    And "GET /settings" answers 404

  Scenario Outline: Unsupported admin features fail clearly
    Given a KnotengruenAdmin for it started on a free port of 127.0.0.1
    When the client sends <request>
    Then the response status is 400 with message starting "unsupported: "

    Examples:
      | request                            |
      | POST /nodes                        |
      | DELETE /nodes/node-red             |
      | POST /library/local/flows/x.json   |
