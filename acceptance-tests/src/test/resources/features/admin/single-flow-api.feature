@acceptance @spec:admin @real-time
Feature: Admin API: single-flow API, its errors and editor resources

  Background:
    Given a Knotengruen runtime with the common, function and host node modules
    And a KnotengruenAdmin for it started on a free port of 127.0.0.1
    And these flows are deployed through "/flows":
      """json
      [{"id":"t1","type":"tab","label":"Flow 1"},{"id":"chg","type":"change","z":"t1","rules":[],"x":100,"y":80,"wires":[[]]}]
      """

  Scenario: The single-flow API adds, reads, updates and removes a tab
    When the client sends POST /flow with {"label": "New", "nodes": [{"id": "n1", "type": "change", "rules": [], "x": 1, "y": 1, "wires": [[]]}]}
    Then the response status is 200
    And "GET /flow/t1" answers 200 with "label" "Flow 1"
    And "GET /flow/t1" answers 200 with "nodes[0].id" "chg"
    When the client sends PUT /flow/t1 with {"id": "t1", "label": "Renamed", "nodes": []}
    Then the response status is 200
    And "GET /flow/t1" answers 200 with "label" "Renamed"
    When the client sends DELETE /flow/t1
    Then the response status is 204
    And "GET /flow/t1" answers 404

  Scenario Outline: Single-flow API errors answer like Node-RED
    When the client sends <request>
    Then the response status is <status>

    Examples:
      | request                                                        | status |
      | GET /flow/missing                                              | 404    |
      | DELETE /flow/missing                                           | 404    |
      | POST /flow with {"label": "no nodes"}                          | 400    |
      | POST /flow with {"nodes": [{"id": "chg", "type": "change"}]}   | 400    |
      | DELETE /flow/global                                            | 400    |
      | PUT /flow/missing with {"id": "missing", "nodes": []}          | 404    |

  Scenario Outline: Editor resources are served
    Then "GET <path>" answers 200

    Examples:
      | path                     |
      | /                        |
      | /theme                   |
      | /locales/editor          |
      | /locales/node-red        |
      | /icons                   |
      | /nodes/messages          |
      | /nodes/node-red/inject   |
      | /debug/view/view.html    |
      | /flow/global             |
