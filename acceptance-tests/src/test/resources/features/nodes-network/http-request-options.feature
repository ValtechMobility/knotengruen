@acceptance @spec:nodes-network @real-time
Feature: http request options
  # <server> in flows is the base URL of the local test server (com.sun.net.httpserver, loopback).

  Background:
    Given a Knotengruen runtime with the common, function, network and host nodes
    And a local HTTP test server

  Scenario Outline: Request options shape the request and the result
    # host in 'in' -> http request (<method> <server><path>, ret <ret>, paytoqs <paytoqs>, auth <auth>) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "<method>", "ret": "<ret>", "paytoqs": "<paytoqs>",
         "url": "<url>", "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "<auth>",
         "senderr": false, "headers": [], "credentials": {"user": "u", "password": "<password>"}, "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends <msg> on channel "in"
    Then channel "out" receives a message whose "<property>" is <value>

    Examples:
      | method | url                  | ret | paytoqs | auth  | password | msg                                                    | property                     | value            |
      | GET    | <server>/json        | obj | ignore  |       |          | {"payload": 1}                                         | payload.list                 | [true, null]     |
      | GET    | <server>/json        | txt | ignore  |       |          | {"payload": 1}                                         | payload                      | "{\"a\":1,\"list\":[true,null]}" |
      | POST   | <server>/echo        | txt | ignore  |       |          | {"payload": "raw body"}                                | payload                      | "raw body"       |
      | GET    | <server>/query?x=1   | txt | query   |       |          | {"payload": {"q": "a b", "n": [1, 2]}}                 | payload                      | "x=1&q=a%20b&n=1&n=2" |
      | use    | <server>/method      | txt | ignore  |       |          | {"payload": 1, "method": "PUT"}                        | payload                      | "PUT"            |
      | GET    |                      | txt | ignore  |       |          | {"payload": 1, "url": "<server>/method"}               | payload                      | "GET"            |
      | GET    | <server>/header      | txt | ignore  |       |          | {"payload": 1, "headers": {"X-Custom": "from msg"}}    | payload                      | "from msg"       |
      | GET    | <server>/basic       | txt | ignore  | basic | p        | {"payload": 1}                                         | payload                      | "basic ok"       |
      | GET    | <server>/basic       | txt | ignore  |       |          | {"payload": 1}                                         | statusCode                   | 401              |
      | GET    | <server>/cookie      | txt | ignore  |       |          | {"payload": 1}                                         | responseCookies.session.value | "abc"           |
      | GET    | <server>/json        | obj | ignore  |       |          | {"payload": 1, "requestTimeout": "not a number"}       | payload.a                    | 1                |

  Scenario: Errors of a request are sent as a message and reach catch nodes
    # host in 'in' -> http request (GET a closed port) -> host out 'out'; catch -> host out 'errors'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore",
         "url": "http://127.0.0.1:1/nothing", "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false,
         "authType": "", "senderr": false, "headers": [], "wires": [["out"]]},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives a message whose "statusCode" is "ECONNREFUSED"
    And channel "errors" receives a message whose "error.source.id" is "req"
