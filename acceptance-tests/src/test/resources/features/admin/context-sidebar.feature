@acceptance @spec:admin @real-time
Feature: Editor Context Data sidebar
  # The Admin API context endpoints the editor's Context Data sidebar calls (R-ADMIN-20), over java.net.http.

  Background:
    Given a Knotengruen runtime with the common, function and host node modules
    And contextStorage {"memory": {"module": "memory"}, "file": {"module": "memory"}}
    And a host node type "writer" that writes msg.payload to its node context and to the global context key of its id
    # host in 'in' -> writer "w"
    And the flows:
      """json
      [
        {"id": "in", "type": "host in", "channel": "in", "wires": [["w"]]},
        {"id": "w", "type": "writer", "wires": []}
      ]
      """
    And the runtime is started
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And the host sends {"payload": 5} on channel "in"
    And the node context of "w" holds 5

  Scenario: The sidebar lists the node context of every store
    When the client sends GET /context/node/w
    Then the response is 200 {"memory": {"v": {"msg": "5", "format": "number"}}, "file": {}}

  Scenario: The sidebar reads one key of a store
    When the client sends GET /context/global/w?store=memory
    Then the response is 200 {"msg": "5", "format": "number"}
    When the client sends GET /context/global/w?store=file
    Then the response is 200 {"msg": "(undefined)", "format": "undefined", "store": "file"}

  Scenario: The sidebar deletes a key
    When the client sends DELETE /context/node/w/v
    Then the response status is 204
    And the node context of "w" is empty
    And "GET /settings" reports the context stores {"default": "memory", "stores": ["memory", "file"]}

  Scenario Outline: Unknown stores and scopes answer like Node-RED
    When the client sends <request>
    Then the response is <status> <body>

    Examples:
      | request                         | status | body                                    |
      | GET /context/global?store=nope  | 404    | {"code":"not_found","message":"Error"}  |
      | GET /context/node/unknown       | 200    | {}                                      |
      | GET /context/flow/unknown       | 200    | {"memory":{},"file":{}}                 |
      | DELETE /context/global/         | 404    | {"code":"not_found","message":"Error"}  |
