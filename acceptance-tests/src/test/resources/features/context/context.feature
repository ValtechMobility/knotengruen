@acceptance @spec:context
Feature: Context

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  Scenario: Flow context is per tab, global context is shared
    # tab 1: host in 'set1' -> change (set flow.x and global.y to payload)
    #        host in 'get1' -> change (set payload to flow.x, topic to global.y) -> host out 'out1'
    # tab 2: host in 'get2' -> change (set payload to flow.x, topic to global.y) -> host out 'out2'
    Given the flows:
      """json
      [
        {"id": "t1", "type": "tab", "label": "Tab 1"},
        {"id": "t2", "type": "tab", "label": "Tab 2"},
        {"id": "set1", "type": "host in", "z": "t1", "channel": "set1", "wires": [["store"]]},
        {"id": "store", "type": "change", "z": "t1", "rules": [
          {"t": "set", "p": "x", "pt": "flow", "to": "payload", "tot": "msg"},
          {"t": "set", "p": "y", "pt": "global", "to": "payload", "tot": "msg"}], "wires": [[]]},
        {"id": "get1", "type": "host in", "z": "t1", "channel": "get1", "wires": [["read1"]]},
        {"id": "read1", "type": "change", "z": "t1", "rules": [
          {"t": "set", "p": "payload", "pt": "msg", "to": "x", "tot": "flow"},
          {"t": "set", "p": "topic", "pt": "msg", "to": "y", "tot": "global"}], "wires": [["out1"]]},
        {"id": "out1", "type": "host out", "z": "t1", "channel": "out1", "wires": []},
        {"id": "get2", "type": "host in", "z": "t2", "channel": "get2", "wires": [["read2"]]},
        {"id": "read2", "type": "change", "z": "t2", "rules": [
          {"t": "set", "p": "payload", "pt": "msg", "to": "x", "tot": "flow"},
          {"t": "set", "p": "topic", "pt": "msg", "to": "y", "tot": "global"}], "wires": [["out2"]]},
        {"id": "out2", "type": "host out", "z": "t2", "channel": "out2", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": "v"} on channel "set1"
    And the host sends {} on channels "get1" and "get2"
    Then channel "out1" receives a message with payload "v" and topic "v"
    And channel "out2" receives a message without payload and with topic "v"

  Scenario: Global context starts with functionGlobalContext
    Given the runtime setting functionGlobalContext {"site": "berlin"}
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [{"t": "set", "p": "payload", "pt": "msg", "to": "site", "tot": "global"}],
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {} on channel "in"
    Then channel "out" receives a message with payload "berlin"

  Scenario: localfilesystem context survives a restart of the host
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "localfilesystem"}}
    # host in 'set' -> change (set global.count to payload); host in 'get' -> change (set payload to global.count) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "set", "type": "host in", "channel": "set", "wires": [["store"]]},
        {"id": "store", "type": "change", "rules": [{"t": "set", "p": "count", "pt": "global", "to": "payload", "tot": "msg"}],
         "wires": [[]]},
        {"id": "get", "type": "host in", "channel": "get", "wires": [["read"]]},
        {"id": "read", "type": "change", "rules": [{"t": "set", "p": "payload", "pt": "msg", "to": "count", "tot": "global"}],
         "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 42} on channel "set"
    And the host closes the runtime
    Then the file "context/global/global.json" in the userDir contains {"count": 42} indented with 4 spaces
    When a new runtime with the same userDir and flows is started
    And the host sends {} on channel "get"
    Then channel "out" receives a message with payload 42

  Scenario: A store prefix selects a named store
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "memory"}, "file": {"module": "localfilesystem"}}
    # host in 'in' -> change (set global '#:(file)::a' to payload, set global 'b' to payload)
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["chg"]]},
        {"id": "chg", "type": "change", "rules": [
          {"t": "set", "p": "#:(file)::a", "pt": "global", "to": "payload", "tot": "msg"},
          {"t": "set", "p": "b", "pt": "global", "to": "payload", "tot": "msg"}], "wires": [[]]}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    And the host closes the runtime
    Then the file "context/global/global.json" in the userDir contains key "a" and not key "b"

  Scenario: A deploy removes the context of deleted nodes but keeps global context
    # with contextStorage configured: without it, Node-RED deletes the node context of every node a deploy closes
    Given contextStorage {"default": {"module": "memory"}}
    And a host node type "writer" that writes msg.payload to its node context and to the global context key of its id
    # host in 'keep' -> writer "keep"; host in 'gone' -> writer "gone"
    And the flows:
      """json
      [
        {"id": "in-keep", "type": "host in", "channel": "keep", "wires": [["keep"]]},
        {"id": "keep", "type": "writer", "wires": []},
        {"id": "in-gone", "type": "host in", "channel": "gone", "wires": [["gone"]]},
        {"id": "gone", "type": "writer", "wires": []}
      ]
      """
    And the runtime is started
    And the host sends {"payload": "k"} on channel "keep"
    And the host sends {"payload": "g"} on channel "gone"
    And the node context of "gone" holds "g"
    When the host deploys the flows without node "gone"
    Then the node context of "gone" is empty
    And the node context of "keep" holds "k"
    And the global context holds {"keep": "k", "gone": "g"}

  Scenario: clearContext removes all context while flows are stopped
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "localfilesystem"}}
    And the runtime setting functionGlobalContext {"site": "berlin"}
    And a host node type "writer" that writes msg.payload to its node context and to the global context key of its id
    And a host node type "flow writer" that writes msg.payload to its flow context
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["w", "fw"]]},
        {"id": "w", "type": "writer", "wires": []},
        {"id": "fw", "type": "flow writer", "wires": []}
      ]
      """
    And the runtime is started
    And the host sends {"payload": "x"} on channel "in"
    And the node context of "w" holds "x"
    And 31 seconds pass
    And the userDir has files below "context"
    When the host calls clearContext
    Then it fails with IllegalStateException
    When the host stops the runtime and calls clearContext
    Then no context files remain below "context" in the userDir
    And after start the global context holds only {"site": "berlin"}

  Scenario: A node reads and writes several context keys with one call
    Given a userDir in a temporary directory
    And contextStorage {"default": {"module": "memory"}, "file": {"module": "localfilesystem", "config": {"cache": false}}}
    And a host node type "pair" that sets flow keys "a" and "b" of store "file" to payload and topic with one call
    # host in 'in' -> pair -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["pair"]]},
        {"id": "pair", "type": "pair", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1, "topic": "t"} on channel "in"
    Then channel "out" receives a message with payload [1, "t"]
    And the file "context/t1/flow.json" in the userDir contains {"a": 1, "b": "t"} indented with 4 spaces
