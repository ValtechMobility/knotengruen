@acceptance @spec:nodes-network @real-time
Feature: http request
  # <server> in flows and expectations is the base URL of the local test server (com.sun.net.httpserver, loopback).

  Background:
    Given a Knotengruen runtime with the common, function, network and host nodes
    And a local HTTP test server

  Scenario: GET returns text
    # host in 'in' -> http request (GET <server>/text, ret txt) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/text",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives a message with payload "hello" and statusCode 200 and a headers object

  Scenario: POST a JSON object and parse the JSON response
    # host in 'in' -> http request (POST <server>/echo, ret obj) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "POST", "ret": "obj", "paytoqs": "ignore", "url": "<server>/echo",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends payload {"a": 1} on channel "in"
    Then channel "out" receives a message with payload {"a": 1}
    And the server saw content-type "application/json"

  Scenario: URL from the message with mustache substitution
    # host in 'in' -> http request (url '<server>/items/{{id}}') -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore",
         "url": "<server>/items/{{id}}", "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false,
         "authType": "", "senderr": false, "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message with id "42" on channel "in"
    Then the server receives a request for "/items/42"

  Scenario: Non-2xx responses are messages, not errors
    # host in 'in' -> http request (GET <server>/missing) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/missing",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives a message whose "statusCode" is 404

  Scenario: Redirects are followed and reported
    Given the server redirects "/old" to "/new"
    # host in 'in' -> http request (GET <server>/old) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/old",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives responseUrl ending in "/new" and a redirectList with one entry

  Scenario: Request timeout raises a catchable error
    Given the server delays "/slow" by 2 s
    # host in 'in' -> http request (GET <server>/slow); catch -> host out "errors"
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/slow",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [[]]},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message with requestTimeout 500 on channel "in"
    Then channel "errors" receives the message with a timeout error

  Scenario: Concurrent requests to one host run in parallel
    Given the server answers "/gate" only when 8 requests are open at the same time
    # host in 'in' -> http request (GET <server>/gate) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/gate",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends 8 messages on channel "in" at once
    Then channel "out" receives 8 messages with statusCode 200

  Scenario: Redirect to a non-ASCII location
    Given the server redirects "/umlaut" to "/café" (UTF-8 bytes in the Location header)
    # host in 'in' -> http request (GET <server>/umlaut) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/umlaut",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives responseUrl ending in "/caf%C3%A9" and redirectList location "/cafÃ©"

  Scenario: Concurrency caps are enforced
    Given the host registers NetworkNodes(transport = HttpTransports.okHttp(appClient, HttpRequestLimits(8, 2)))
    # host in 'in' -> http request (GET <server>/slow) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/slow",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends 6 messages on channel "in" at once
    Then channel "out" receives 6 messages with statusCode 200 and the server never saw more than 2 at the same time

  Scenario: Proxy configuration fails visibly
    # an "http proxy" config node "px"; host in 'in' -> http request (proxy px); catch -> host out "errors"
    Given the flows:
      """json
      [
        {"id": "px", "type": "http proxy", "url": "http://127.0.0.1:9", "noproxy": []},
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/text",
         "tls": "", "persist": false, "proxy": "px", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [[]]},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "errors" receives a message whose "error.message" is "Error: unsupported: proxy"

  Scenario: Host-supplied OkHttpClient is used
    Given the host registers NetworkNodes(transport = HttpTransports.okHttp(appClient)) with an interceptor that counts requests
    # host in 'in' -> http request (GET <server>/text) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/text",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives a message with payload "hello"
    And the interceptor has seen one request to "<server>/text"

  Scenario: A host answers http requests itself
    Given the host registers NetworkNodes(transport = HttpTransport) that answers "<server>/text" with "from the host"
    # host in 'in' -> http request (GET <server>/text) -> host out 'out'
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/text",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "out" receives a message with payload "from the host"
    And the server received no request

  Scenario: A host URL expander fills its placeholders before mustache
    # NetworkNodes(urlExpander) replacing "{base}"; host in 'in' -> http request (url '{base}/items/{{id}}') -> host out 'out'
    Given the host registers NetworkNodes(urlExpander) replacing "{base}" with "<server>"
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "{base}/items/{{id}}",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message with id "42" on channel "in"
    Then the server receives a request for "/items/42"
    And the URL expander saw "{base}/items/{{id}}"

  Scenario: Without a URL expander placeholders stay as they are
    # host in 'in' -> http request (url '<server>/items/{base}') -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/items/{base}",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then the server receives a request for "/items/%7Bbase%7D"

  Scenario: A failing URL expander is a catchable node error
    # NetworkNodes(urlExpander) throwing; host in 'in' -> http request (url '{base}/text'); catch -> host out "errors"
    Given the host registers NetworkNodes(urlExpander) that throws "no base URL configured"
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "{base}/text",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [[]]},
        {"id": "c", "type": "catch", "scope": null, "uncaught": false, "wires": [["errors"]]},
        {"id": "errors", "type": "host out", "channel": "errors", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then channel "errors" receives a message whose "error.message" is "no base URL configured"
    And the server received no request

  Scenario: msg.url does not go through the URL expander
    # NetworkNodes(urlExpander); host in 'in' -> http request (no url) -> host out 'out'
    Given the host registers NetworkNodes(urlExpander) replacing "{base}" with "<server>"
    And the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message with url "<server>/text" on channel "in"
    Then channel "out" receives a message whose "statusCode" is 200
    And the URL expander was not called

  Scenario: The HTTP client decides the User-Agent
    # host in 'in' -> http request (GET <server>/text) -> host out 'out'
    Given the flows:
      """json
      [
        {"id": "hin", "type": "host in", "channel": "in", "wires": [["req"]]},
        {"id": "req", "type": "http request", "method": "GET", "ret": "txt", "paytoqs": "ignore", "url": "<server>/text",
         "tls": "", "persist": false, "proxy": "", "insecureHTTPParser": false, "authType": "", "senderr": false,
         "headers": [], "wires": [["out"]]},
        {"id": "out", "type": "host out", "channel": "out", "wires": []}
      ]
      """
    And the runtime is started
    When the host sends a message on channel "in"
    Then the server saw User-Agent starting with "okhttp/"
    When the host sends a message with headers {"User-Agent": "my-app/1.0"} on channel "in"
    Then the server saw User-Agent "my-app/1.0"
