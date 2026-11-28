@acceptance @spec:embedding-api
Feature: Embedding API

  Background:
    Given a Knotengruen runtime with the common, function and host nodes

  Scenario: Deployed flows run after start and their debug output is observable
    Given the host collects debugMessages
    # inject (payload 'hello', once) -> debug (to sidebar)
    And the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "hello", "payloadType": "str",
         "once": true, "onceDelay": 0.1, "repeat": "", "wires": [["dbg"]]},
        {"id": "dbg", "type": "debug", "active": true, "tosidebar": true, "complete": "payload", "wires": []}
      ]
      """
    When the host calls setFlows and then start
    Then debugMessages receives an object whose "msg" is "hello"
    And state is STARTED

  Scenario: setFlows returns Node-RED's revision and getFlows hides credentials
    Given a host node type "secret echo" with credential "token" that sends it as payload
    And the flows:
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"n1","type":"secret echo","z":"t1","name":"secret","x":100,"y":80,"wires":[],"credentials":{"token":"t0p"}}]
      """
    When the host calls setFlows
    # golden: Node.js crypto.createHash("sha256").update(JSON.stringify(flows without "credentials")).digest("hex")
    Then the returned revision is "79633f16c9d20550e30cd434de789afc1b90e742aaa6b29cfa518ca34581e2f4"
    And getFlows returns that revision and the flows without the "credentials" object

  Scenario: Flows with unknown node types are rejected and running flows keep running
    Given the runtime has a FileFlowStorage in a temporary directory
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host calls setFlows with flows using node types "mqtt in" and "exec"
    Then it fails with MissingTypesException listing "mqtt in" and "exec"
    And events receives MissingTypes ["mqtt in", "exec"]
    And sending {"payload": 1} on channel "in" delivers it to channel "out"
    And the stored flows are unchanged

  Scenario: A restarted host runs the flows and credentials it stored
    Given the runtime has a FileFlowStorage in a temporary directory
    And a host node type "secret echo" with credential "token" that sends it as payload
    # host in 'in' -> secret echo (credentials token "t0p") -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["echo"]]},
        {"id": "echo", "type": "secret echo", "credentials": {"token": "t0p"}, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    And the host closes the runtime
    When a new runtime with the same storage directory is started without setFlows
    Then sending {"payload": 1} on channel "in" delivers a message with payload "t0p" to channel "out"
    And "flows.json" and "flows_cred.json" exist and the credentials file is plain JSON

  Scenario: reload deploys what the storage holds
    Given the runtime has a FileFlowStorage in a temporary directory
    # flows A: inject (payload "A", once) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "A", "payloadType": "str",
         "once": true, "onceDelay": 0.1, "repeat": "", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    And channel "out" receives a message with payload "A"
    # flows B: inject (payload "B", once) -> host out 'out'
    When another process writes these flows into the storage and the host calls reload:
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"B","payloadType":"str","once":true,"onceDelay":0.1,"repeat":"","x":100,"y":80,"wires":[["out"]]},{"id":"out","type":"host out","z":"t1","channel":"out","x":300,"y":80,"wires":[]}]
      """
    Then channel "out" receives a message with payload "B"
    And getFlows returns the revision of these flows
    And reload on a runtime without storage fails with IllegalStateException mentioning "FlowStorage"

  Scenario: A redeploy emits lifecycle events in order
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "name": "before", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    And the host collects events
    When the host calls setFlows with a changed name of "hin" as a "nodes" deploy
    Then events receives FlowsStopped, FlowsStarted and Deployed with the new revision, in this order

  Scenario: Lifecycle calls are idempotent and closed runtimes reject calls
    Given the host collects events
    When the host calls start twice, stop twice and start again
    Then events receives FlowsStarted, FlowsStopped, FlowsStarted
    When the host calls close twice
    Then state is CLOSED
    And start, setFlows, getFlows, reload and advanced.withRuntime fail with IllegalStateException

  Scenario: Errors that no catch node handles are reported to the host
    Given a host node type "fail" that calls done with the error "boom"
    # host in 'in' -> fail, without a catch node
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["f"]]},
        {"id": "f", "type": "fail", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends {"payload": 1} on channel "in"
    Then uncaughtErrors receives an error for node "f" with message "boom" and the sent msg
    And logs(ERROR) receives a record for node "f"

  Scenario: Log records are filtered by level
    Given a logger registered for level WARN
    And a host node type "chatty" that logs "i" at INFO, "w" at WARN and "e" at ERROR on input
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["n"]]},
        {"id": "n", "type": "chatty", "wires": []}
      ]
      """
    And the runtime is started
    When a node logs at INFO, WARN and ERROR
    Then the logger receives the WARN and ERROR records only
    And logs(INFO) receives all three

  Scenario: Two runtimes in one process stay isolated
    Given two Knotengruen runtimes "A" and "B" with identical flows, node ids, link names and channel names
    And each has its own HostNodes, FileFlowStorage directory and userDir with localfilesystem context
    When the host sends different payloads on channel "in" of each runtime
    Then each runtime's channel "out" receives only its own payload
    And each runtime's statuses, debugMessages and logs carry only its own events
    And context and storage files are written only to each runtime's own directories

  Scenario: The editor path stores flows with missing types without starting them
    Given the runtime has a FileFlowStorage in a temporary directory
    And the runtime is started
    And the host collects events
    When the host calls advanced.setFlowsAllowingMissingTypes with flows using an unknown type:
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"inj","type":"inject","z":"t1","props":[{"p":"payload"}],"payload":"x","payloadType":"str","once":true,"onceDelay":0.1,"repeat":"","x":100,"y":80,"wires":[["out"]]},{"id":"out","type":"host out","z":"t1","channel":"out","x":300,"y":80,"wires":[]},{"id":"u","type":"not-installed","z":"t1","x":100,"y":200,"wires":[]}]
      """
    Then the flows are stored, a Deployed and a MissingTypes event are emitted
    And no node of those flows runs
    And a later reload of the stored flows fails with MissingTypesException

  Scenario: An interrupted close still closes the runtime
    Given a node close timeout of 2000 ms
    And a host node type "slow close" that ticks every second and whose onClose never finishes
    And the flows:
      """json
      [{"id": "slow", "type": "slow close", "wires": []}]
      """
    And the runtime is started
    When the host starts close and cancels it while the node is closing
    Then state becomes CLOSED within the node close timeout
    And the node's timer does not fire any more

  Scenario: A close that fails still closes the runtime
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    And stopping the flows throws an exception "listener failed"
    When the host calls close
    # close fails with that exception
    Then it fails with IllegalStateException "listener failed"
    And state is CLOSED and start fails with IllegalStateException

  Scenario: Flows deployed after a failed start run without another start
    Given the runtime has a FileFlowStorage in a temporary directory whose stored flows use the unknown type "mqtt in"
    When the host calls start
    Then it fails with MissingTypesException
    And state is not STARTED
    # inject (once) -> host out 'out'
    When the host calls setFlows with valid flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "injected", "payloadType": "str",
         "once": true, "onceDelay": 0.1, "repeat": "", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    Then state is STARTED
    And channel "out" receives a message with payload "injected"

  Scenario: A throwing logger does not break the runtime
    Given a logger that throws for every record
    And a host node type "fail" that calls done with the error "boom"
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["f"]]},
        {"id": "f", "type": "fail", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then uncaughtErrors receives the error "boom"
    And logs(WARN) receives one record saying the logger failed
    And stop and close succeed

  Scenario: setFlows credentials replace those of the named nodes only
    Given a host node type "secret echo" with credential "token" that sends it as payload
    # host in 'a' -> secret echo "a" -> host out 'a'; host in 'b' -> secret echo "b" -> host out 'b'
    And the flows:
      """json
      [
        {"id": "in-a", "type": "host in", "channel": "in-a", "wires": [["a"]]},
        {"id": "a", "type": "secret echo", "wires": [["out-a"]]},
        {"id": "out-a", "type": "host out", "channel": "a", "wires": []},
        {"id": "in-b", "type": "host in", "channel": "in-b", "wires": [["b"]]},
        {"id": "b", "type": "secret echo", "wires": [["out-b"]]},
        {"id": "out-b", "type": "host out", "channel": "b", "wires": []}
      ]
      """
    And the host deployed them with credentials {"a": {"token": "a1"}, "b": {"token": "b1"}} and started the runtime
    When the host calls setFlows with the same flows and credentials {"a": {"token": "a2"}}
    Then node "a" has credentials {"token": "a2"} and node "b" keeps {"token": "b1"}
    When the host calls setFlows with flows without node "b"
    Then the credentials of "b" are removed

  Scenario: The host stops the flows and a restarted runtime keeps them stopped
    Given the runtime has a FileFlowStorage in a temporary directory
    # host in 'in' -> host out 'out'
    And the flows:
      """json
      [
        {"id": "in", "type": "host in", "channel": "in", "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host calls stopFlows
    Then flowState is STOPPED and state is STARTED
    And sending on channel "in" returns 0
    When the host closes the runtime
    And a new runtime with the same storage directory is started without setFlows
    Then flowState is STOPPED and state is STARTED
    When the host calls startFlows
    Then flowState is STARTED and state is STARTED
    And sending {"payload": 1} on channel "in" delivers a message with payload 1 to channel "out"

  Scenario: A host test moves wall time and timers together in virtual time
    # every scenario without @real-time runs its runtimes on a StandardTestDispatcher; KnotengruenConfig.clock is
    # bound to its scheduler (testkit TestCoroutineScheduler.asKnotengruenClock), so the inject interval and Date.now()
    # advance together
    Given the runtime runs on a StandardTestDispatcher with a clock bound to its scheduler
    And the local time is 2024-03-12T10:30:00
    # inject (every hour, payload Date.now()) -> datetime_switch [T08:00..T12:00; otherwise] -> host out 'day', 'night'
    And the flows:
      """json
      [
        {"id": "inj", "type": "inject", "props": [{"p": "payload"}], "payload": "", "payloadType": "date",
         "repeat": "3600", "once": false, "wires": [["dts"]]},
        {"id": "dts", "type": "datetime_switch", "name": "", "rules": [
          {"t": "btwn", "v": "T08:00", "vt": "str", "v2": "T12:00", "v2t": "str"},
          {"t": "else"}], "outputs": 2, "wires": [["day"], ["night"]]},
        {"id": "day", "type": "host out", "channel": "day", "wires": []},
        {"id": "night", "type": "host out", "channel": "night", "wires": []}
      ]
      """
    And the runtime is started
    When 10800 seconds pass
    # 2024-03-12T11:30:00Z
    Then channel "day" receives payloads 1710243000000
    # 12:30 and 13:30
    And channel "night" receives payloads 1710246600000 and 1710250200000
