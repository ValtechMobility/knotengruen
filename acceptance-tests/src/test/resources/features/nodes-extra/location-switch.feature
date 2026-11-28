@acceptance @spec:nodes-extra
Feature: location_switch geofencing
  # The node reads the position from the LocationProvider passed to ExtraNodes(locationProvider = …).

  Background:
    Given a Knotengruen runtime with the common and host nodes
    # host in 'in' -> location_switch [inside square (0,0)-(2,2); otherwise] -> host out 'inside', 'outside';
    # catch -> host out 'errors'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["lsw"]]},
        {"id": "lsw", "type": "location_switch", "name": "", "rules": [
          {"t": "inside", "vt": "object", "v": {"type": "FeatureCollection", "features": [
            {"type": "Feature", "properties": {}, "geometry": {"type": "Polygon",
             "coordinates": [[[0, 0], [2, 0], [2, 2], [0, 2], [0, 0]]]}}]}},
          {"t": "else"}], "outputs": 2, "wires": [["inside"], ["outside"]]},
        {"id": "inside", "type": "host out", "channel": "inside", "wires": []},
        {"id": "outside", "type": "host out", "channel": "outside", "wires": []},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """

  Scenario: No position fix drops the message
    Given the location provider reports no location
    And the runtime is started
    When the host sends a message on channel "in"
    Then channels "inside" and "outside" receive nothing
    And channel "errors" receives nothing
    And the location provider was asked 1 time

  Scenario: A failing provider is reported to catch nodes
    Given the location provider throws "gps unavailable"
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "errors" receives a message whose "error.message" is "Error: gps unavailable"
    And channels "inside" and "outside" receive nothing
    And the location provider was asked 1 time
