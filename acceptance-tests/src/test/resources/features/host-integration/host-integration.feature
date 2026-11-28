@acceptance @spec:host-integration
Feature: Host integration

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  Scenario: The host sends into a flow and receives its result
    # host in 'in' -> switch (payload > 10) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["sw"]]},
        {"id": "sw", "type": "switch", "property": "payload", "propertyType": "msg",
         "rules": [{"t": "gt", "v": "10", "vt": "num"}], "checkall": "true", "outputs": 1, "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    And the host collects channel "out"
    When the host sends {"payload": 5} and {"payload": 20} on channel "in"
    Then channel "out" receives exactly one message with payload 20

  Scenario: send reports how many host in nodes received the message
    Given the flows:
      """json
      [
        {"id": "in1", "type": "host in", "channel": "in", "wires": []},
        {"id": "in2", "type": "host in", "channel": "in", "wires": []},
        {"id": "other", "type": "host in", "channel": "other", "wires": []}
      ]
      """
    When the runtime is not started
    Then sending on channel "in" returns 0
    When the runtime is started
    Then sending on channel "in" returns 2

  Scenario: Every collector of a channel receives every message
    # inject (payload 'hi', once) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "hi", "payloadType": "str",
         "once": true, "onceDelay": 0.1, "repeat": "", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And two collectors of channel "out"
    When the runtime is started
    Then both collectors receive a message with payload "hi"

  Scenario: Messages without a collector are dropped with one warning
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And nobody collects channel "out"
    And the runtime is started
    When the host sends 3 messages on channel "in"
    Then exactly one WARN log record says "no collector for host channel 'out': message dropped"

  Scenario: A host node type gets host services through its factory
    Given a host service that returns 88 for "speed"
    And a host node type "vehicle signal" whose factory passes that service to the node
    # host in 'in' -> vehicle signal (signal "speed") -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["vs"]]},
        {"id": "vs", "type": "vehicle signal", "signal": "speed", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives a message with payload 88

  Scenario: A custom config node with credentials is found by the node using it
    Given a host config node type "asset-server" with credential "token"
    And a host node type "asset" that looks up its "server" config node with red.getNode and sends its url and token
    # asset-server config node (no x/y/wires) + host in 'in' -> asset -> host out 'out'
    And the flows:
      """json
      [
        {"id": "srv", "type": "asset-server", "url": "https://a.example", "credentials": {"token": "t1"}},
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["asset"]]},
        {"id": "asset", "type": "asset", "server": "srv", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives a message with payload {"url": "https://a.example", "token": "t1"}
    And getFlows returns the asset-server node "srv" without credentials

  Scenario: A later node type registration replaces an earlier one
    Given the host registers node type "probe" returning "v1" and then node type "probe" returning "v2"
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["p"]]},
        {"id": "p", "type": "probe", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives a message with payload "v2"

  Scenario: One HostNodes instance cannot serve two runtimes
    Given one HostNodes instance registered with two Knotengruen runtimes "first" and "second"
    When the host uses the host bridge of runtime "first"
    Then using the host bridge of runtime "second" fails with an IllegalStateException mentioning "one Knotengruen"

  Scenario: A message sent during a deploy reaches the redeployed flows
    Given a host node type "slow close" whose close takes 1 s
    # host in 'in' -> host out 'out' plus a node whose close takes 1 s
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []},
        {"id": "slow", "type": "slow close", "wires": []}
      ]
      """
    And the runtime is started
    And the host collects channel "out"
    When the host redeploys the flows and sends {"payload": 1} on channel "in" while the deploy is closing nodes
    Then send returns 1 after the deploy has finished
    And channel "out" receives a message with payload 1

  Scenario: A HostNodes instance serves a new runtime after the old one is closed
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["hout"]]},
        {"id": "hout", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And one HostNodes instance registered with runtime "A", which is started with these flows
    And the host collects channel "out" of runtime "A"
    When runtime "A" is closed
    Then the collector of channel "out" of runtime "A" completes
    When a new runtime "B" is created with the same HostNodes instance and the same flows
    Then sending on channel "in" of runtime "B" reaches channel "out" of runtime "B"

  Scenario: Two HostNodes instances in one runtime are rejected
    Given a runtime created with nodes(HostNodes(), HostNodes())
    Then using knotengruen.host fails with an IllegalStateException mentioning "one HostNodes"
