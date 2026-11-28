# Network nodes (http request)
- **Modules:** `:nodes-network` (`NetworkNodes`, `HttpTransport`, `HttpTransports`)
- **Decisions:** D12, D26, D27, D32, D33, D36; deferred network nodes, proxy/tls-config

## Scope
The Node-RED 5.0.8 `http request` node (`21-httprequest.js`, which uses `got`) with all Node-RED semantics in
commonMain (got-style redirects, cookies, digest auth, form data, URL handling) on the public `HttpTransport` interface
(one exchange without redirects, which a host can implement itself): built-in implementations are OkHttp 4.x (4.9.3–4.12.x)
used directly on Android/JVM (default client or a host-supplied `OkHttpClient`; no Ktor on the Android/JVM runtime
classpath) and Node's `http`/`https` modules directly on Node.js (no
Ktor on js). All other network nodes are out of scope.

## Requirements
- **R-NETWORK-1** `NetworkNodes` registers `http request` with the platform default transport
  (`HttpTransports.default`); `NetworkNodes(transport = …)` registers it with a host-supplied transport (e.g.
  `HttpTransports.okHttp(appClient)` on Android/JVM, or the host's own `HttpTransport`).
- **R-NETWORK-2** http request behaves as Node-RED 5.0.8: method from config or `msg.method`; URL from config or
  `msg.url` (mustache `{{}}` substitution, missing `http://` prefix added, non-http schemes rejected,
  `common.errors.nooverride` warning); `paytoqs` ignore/query/body; config headers and `msg.headers` (case kept,
  `x-node-red-request-node` handling); `msg.cookies`; basic/digest (MD5, SHA-256, SHA-512-256, `-sess`)/bearer auth;
  `ret` txt/bin/obj (fallback to text when JSON fails to parse); output `msg.statusCode`, `msg.headers`,
  `msg.responseUrl`, `msg.redirectList`, `msg.retry`; file upload (multipart); non-2xx responses sent as messages;
  `senderr` routes non-2xx to catch. `msg.responseUrl` is got's `response.url`, the full href: `user:password@` and the
  `#fragment` of the URL are kept, although neither is sent in the request line. **Security:** credentials
  written into the URL (`http://user:password@host/…`) therefore reach every downstream node, the debug sidebar and
  logs that print the message — as in Node-RED 5.0.8 (verified against its golden
  `gaps/http-request/url-credentials-and-encoding`). Use the node's basic/digest/bearer credentials instead (stored
  as node credentials, never copied into the message).
- **R-NETWORK-3** Redirects are followed manually like got (`redirectList`, 303 → GET, cross-origin header and cookie
  stripping, per-request cookie jar).
- **R-NETWORK-4** Request timeout as Node-RED (`httpRequestTimeout` setting, `msg.requestTimeout` with the Node-RED
  warnings for non-numeric / ≤ 0 values); errors carry got-compatible `msg.error.code`/`cause` where flows branch on
  them.
- **R-NETWORK-5** `https://` with publicly trusted certificates works on Android, JVM and Node.js (D12): Android/JVM
  use the platform TLS stack (TLS 1.2 and 1.3) and trust store, Node.js its bundled CAs (+ `NODE_EXTRA_CA_CERTS`).
- **R-NETWORK-6** The `tls-config` and `http proxy` config node types are registered (`NetworkNodes`), so flows
  containing them load and keep their properties and credentials; they have no function. Deferred options fail per
  message with `done(err)` (routed to catch): a configured `tls` config →
  `unsupported: tls-config`; a configured `proxy` → `unsupported: proxy`; `msg.rejectUnauthorized = false` →
  `unsupported: rejectUnauthorized=false`. Proxy environment variables are ignored.
- **R-NETWORK-7** GET/HEAD with a body (`paytoqs: body`) fails with `unsupported: request body with GET (paytoqs: body)`
  on all platforms (OkHttp and the Js client cannot send it).
  `insecureHTTPParser` fails per message with `unsupported: insecureHTTPParser` on Node.js; on Android/JVM it needs
  nothing (OkHttp always parses leniently) and requests run normally.
- **R-NETWORK-8** A host-supplied `OkHttpClient` is used via `newBuilder()`: its executor (threads), connection pool,
  interceptors, authenticator, socket factory, DNS, TLS/trust/pinning, connection specs and proxy apply to every node
  request; the node only sets HTTP/1.1, no redirects/retries/OkHttp timeouts, no cookie jar/cache, no transparent gzip,
  its own request queue (R-NETWORK-10), and never closes the host's client.
- **R-NETWORK-9** Published Android/JVM artifacts require OkHttp `strictly [4.9.3,4.13)` (`prefer 4.12.0`,
  the jvm tests also run with 4.9.3 in `jvmTestOkHttpMinimum`) and work in
  the consumer toolchain (D59, R-ANDROID-1). Objects shared between runtimes (D36) are thread-safe and never closed by nodes: the
  default `OkHttpClient` and the transport of the default `http request` node type (`HttpRequestNode.type`,
  created on first use).
- **R-NETWORK-10** Concurrent requests (Node's agents: `maxSockets: Infinity`): on Android/JVM the derived OkHttp
  client has its own `Dispatcher` on the base client's executor, so flow requests neither wait for nor block the host
  app's own OkHttp calls; it caps requests in flight at 256 in total and 64 per host per transport
  (`HttpRequestLimits`, configurable with `HttpTransports.okHttp(client, limits)`) to bound threads and sockets. Queue
  time above a cap counts toward the request timeout (default 120 s as Node-RED).
- **R-NETWORK-11** Response header text is the same on all platforms as in Node.js (each header byte as one Latin-1
  char): `msg.headers`, `msg.responseCookies`, `msg.redirectList[].location`; a redirect `Location` is decoded as UTF-8
  before it is resolved (got's `Buffer.from(location, 'binary').toString()`), e.g. `Location: /café` (UTF-8) →
  `responseUrl` `…/caf%C3%A9`.
- **R-NETWORK-12** Outgoing header values with characters outside `\t`, `0x20–0x7E`, `0x80–0xFF` fail per message
  like Node.js (`RequestError: Invalid character in header content ["<name>"]`, `code` `ERR_INVALID_CHAR`). Values
  with `0x80–0xFF` are sent as Latin-1 bytes on Node.js and fail with `unsupported: non-ASCII header value (<name>)`
  on Android/JVM (OkHttp writes header values only as ASCII/UTF-8).
- **R-NETWORK-13** Digest auth: `uri=` is the path and query of the request that received the 401 challenge (after
  redirects, as got's `response.request.requestUrl`); the `cnonce` is 32 hex chars from a cryptographically secure
  random source (Node-RED: `crypto.randomUUID()` without dashes).
- **R-NETWORK-14** Runtime modules (`runtime-embed`, `core-*`, `nodes-*`, `*-messages`, `mustache`) have no Ktor
  artifact on their jvm/android runtime classpath (`noKtorRuntimeCheck`, part of `check`; root aggregate
  `./gradlew noKtorRuntimeCheck`), so host apps can use any Ktor version; `admin-api`/`admin-embed` keep Ktor 3. The
  Android/JVM transport sends requests exactly as Ktor's OkHttp engine did before (header merging, body rules;
  `OkHttpTransportTest`), except that the query string is sent as given and no `User-Agent` is added (R-NETWORK-16).
- **R-NETWORK-15** Host URL expander: `NetworkNodes(transport = …, urlExpander = HttpUrlExpander { url,
  msg -> … })` (Node.js: `createRuntime` option `httpUrlExpander`, R-NODEJS-18) lets the host expand its own
  placeholders in the **configured** URL of every http request node of that module. Per message the node takes
  the configured URL → calls the hook (on the runtime dispatcher, suspending; `msg` is a copy, changes are ignored) →
  checks the **result** for `{{` and renders mustache → `httpin.errors.no-url` if empty → non-http scheme check →
  adds `http://`. `msg.url` (used when no URL is configured) never goes through the hook; the `nooverride` warning
  still compares the configured URL. A hook that throws is a node error like "No url specified":
  `node.error(<exception message>, msg)`, no request, the message completes, catch nodes receive it. Without a hook
  the behaviour is exactly Node-RED's.
- **R-NETWORK-16** No `User-Agent` of our own: the HTTP transport decides — on Android/JVM a host-supplied
  `OkHttpClient`'s interceptors or OkHttp's default `okhttp/<version>`, on Node.js none (Node's `http` module sends
  none). A `User-Agent` in `msg.headers` or the node's headers is
  sent as given.
- **R-NETWORK-17** Public `HttpTransport` (`fun interface`, one `suspend fun exchange(HttpTransportRequest):
  HttpTransportResponse`): `NetworkNodes(transport = …, urlExpander = …)` lets the host make the http request node's
  requests itself — send, rewrite, answer or refuse them. The built-ins are `HttpTransports.default` (a host wraps it to
  delegate) and `HttpTransports.okHttp(client, limits)`; the old `HttpClients`/`HttpClientFactory`/`httpClient =` API is
  removed. Responsibilities: all Node-RED semantics (URL, headers, auth, cookies, redirects, retries of digest auth,
  timeouts, response to `msg`) stay in the node; a transport is one wire exchange (no redirects, cookies, retries,
  caching or decompression; no auth from the URL). `tls-config`, `http proxy`, `msg.rejectUnauthorized=false` and GET
  bodies stay `unsupported:` even with a custom transport.
- **R-NETWORK-18** Transport failures: a transport throws `HttpTransportException(code, message?)` (Node.js
  error code) and the node produces Node-RED's error output (`msg.payload` `<name>: <message> : <url>`,
  `msg.statusCode` = code, `msg.error` with `code`/`cause`, `ETIMEDOUT` as "no response from server"); built-ins throw the
  exception with their exact Node.js error, so a wrapper can inspect `code` and the node's output stays unchanged;
  `UnsupportedFeatureException` fails the message as `unsupported:`; any other exception becomes a `RequestError`
  (OkHttp's `IOException`s keep their Node codes, e.g. `ConnectException` → `ECONNREFUSED`).
- **R-NETWORK-19** Cancellation and threading: the node calls `exchange` per exchange (each redirect hop and
  the digest retry) under its request timeout and cancels the coroutine on timeout, node close and redeploy; a transport
  must abort the underlying call and let `CancellationException` propagate. A `CancellationException` the transport
  throws on its own while the node is active is a transport failure (`ETIMEDOUT` for a timeout). One transport serves
  all nodes concurrently from `Dispatchers.Default` (Node.js: the event loop): thread-safe and non-blocking. Bodies are
  fully buffered in both directions.

## Acceptance criteria
- [x] Spec port `21-httprequest_spec.js` 73/94 (`HttpRequestNodeTest`, test server `SpecServer`); the 21 skipped cases
  are proxy/tls-config (D12), replaced by `unsupported:` tests.
- [x] HTTPS with a test-only CA on jvm, android host and node (`HttpsTest`); host client behaviour on jvm/android host
  (`HostClientTest`, `HostTransportTest`, `OkHttpErrorMappingTest`, `OkHttpTransportTest`); helpers (`HttpHelpersTest`).
- [x] Conformance: `conformance/cases/network/http-request/https`, `corpus/gaps/http-request/{auth,methods,options,
  returns,url-and-payload,get-body,insecure-parser}` PASS on all targets (aggregate module starts `tools/corpus/http-test-server.js`),
  except `get-body` allowlisted for all targets and `insecure-parser` (split out of `options`) for node
  (`conformance/expected-failures.json`).
- [x] `noKtorRuntimeCheck` green for every runtime module.
- [x] Gate `./gradlew :nodes-network:check :nodes-network:koverVerify` green (≥80 %; 96.1 % when added).
- [x] Android consumer check (`samples/android-compat-consumer/verify.sh`) and on-device smoke (https over TLS 1.3 via a
  host client, cleartext blocked by the network security config).
- [x] Divergences recorded in `docs/reference/compatibility.md`.
- [x] concurrent requests to one host (`HttpRequestNodeTest` "concurrency - should not queue concurrent
  requests to one host"), UTF-8 `Location` and header text ("redirect - should follow a non-ASCII location"),
  outgoing header values ("HTTP header - should reject invalid characters in header values", `OkHttpErrorMappingTest`
  "Latin-1 header values are unsupported on JVM and Android"), digest after a redirect ("authentication - should
  authenticate on server - digest after redirect"), config nodes (`NetworkConfigNodesTest`), secure cnonce
  (`HttpHelpersTest`) on all targets; caps (`HostClientTest` "request limits cap concurrent calls per host").

## Scenarios
```gherkin
@acceptance
Feature: http request

  Background:
    Given a local HTTP test server
    And the runtime has the network node types registered

  Scenario: GET returns text
    Given a flow "host in 'in' -> http request (GET <server>/text, ret txt) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives payload "hello" with statusCode 200 and a headers object

  Scenario: POST a JSON object and parse the JSON response
    Given a flow "host in 'in' -> http request (POST <server>/echo, ret obj) -> host out 'out'"
    When the host sends payload {"a":1} on channel "in"
    Then channel "out" receives payload {"a":1} and the server saw content-type "application/json"

  Scenario: URL from the message with mustache substitution
    Given a flow "host in 'in' -> http request (url '<server>/items/{{id}}') -> host out 'out'"
    When the host sends a message with id "42" on channel "in"
    Then the server receives a request for "/items/42"

  Scenario: Non-2xx responses are messages, not errors
    Given a flow "host in 'in' -> http request (GET <server>/missing) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives a message with statusCode 404

  Scenario: Redirects are followed and reported
    Given the server redirects "/old" to "/new"
    And a flow "host in 'in' -> http request (GET <server>/old) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives responseUrl ending in "/new" and a redirectList with one entry

  Scenario: Request timeout raises a catchable error
    Given the server delays "/slow" by 2 s
    And a flow "host in 'in' -> http request (GET <server>/slow)" and a catch node -> host out "errors"
    When the host sends a message with requestTimeout 500 on channel "in"
    Then channel "errors" receives the message with an error

  Scenario: Concurrent requests to one host run in parallel
    Given the server answers "/gate" only when 8 requests are open at the same time
    And a flow "host in 'in' -> http request (GET <server>/gate) -> host out 'out'"
    When the host sends 8 messages on channel "in" at once
    Then channel "out" receives 8 messages with statusCode 200

  Scenario: Redirect to a non-ASCII location
    Given the server redirects "/umlaut" to "/café" (UTF-8 bytes in the Location header)
    And a flow "host in 'in' -> http request (GET <server>/umlaut) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives responseUrl ending in "/caf%C3%A9" and redirectList location "/cafÃ©"

  Scenario: Concurrency caps are enforced
    Given the host registers NetworkNodes(transport = HttpTransports.okHttp(appClient, HttpRequestLimits(8, 2)))
    And a flow "host in 'in' -> http request (GET <server>/slow) -> host out 'out'"
    When the host sends 6 messages on channel "in" at once
    Then channel "out" receives 6 messages with statusCode 200 and the server never saw more than 2 at the same time

  Scenario: Proxy configuration fails visibly
    Given a flow with an "http proxy" config node "px"
    And "host in 'in' -> http request (proxy px)" and a catch node -> host out "errors"
    When the host sends a message on channel "in"
    Then channel "errors" receives the message with error.message "Error: unsupported: proxy"

  Scenario: A host URL expander fills its placeholders before mustache
    Given the host registers NetworkNodes(urlExpander) replacing "{base}" with "<server>"
    And a flow "host in 'in' -> http request (url '{base}/items/{{id}}') -> host out 'out'"
    When the host sends a message with id "42" on channel "in"
    Then the server receives a request for "/items/42"
    And the URL expander saw "{base}/items/{{id}}"

  Scenario: Without a URL expander placeholders stay as they are
    Given a flow "host in 'in' -> http request (url '<server>/items/{base}') -> host out 'out'"
    When the host sends a message on channel "in"
    Then the server receives a request for "/items/%7Bbase%7D"

  Scenario: A failing URL expander is a catchable node error
    Given the host registers NetworkNodes(urlExpander) that throws "no base URL configured"
    And a flow "host in 'in' -> http request (url '{base}/text')" and a catch node -> host out "errors"
    When the host sends a message on channel "in"
    Then channel "errors" receives the message with error.message "no base URL configured"
    And the server received no request

  Scenario: msg.url does not go through the URL expander
    Given the host registers NetworkNodes(urlExpander) replacing "{base}" with "<server>"
    And a flow "host in 'in' -> http request (no url) -> host out 'out'"
    When the host sends a message with url "<server>/text" on channel "in"
    Then channel "out" receives a message with statusCode 200
    And the URL expander was not called

  Scenario: The HTTP client decides the User-Agent
    Given a flow "host in 'in' -> http request (GET <server>/text) -> host out 'out'"
    When the host sends a message on channel "in"
    Then the server saw User-Agent starting with "okhttp/"
    When the host sends a message with headers {"User-Agent": "my-app/1.0"} on channel "in"
    Then the server saw User-Agent "my-app/1.0"

  Scenario: Host-supplied OkHttpClient is used
    Given the host registers NetworkNodes(transport = HttpTransports.okHttp(appClient)) with an interceptor that counts requests
    And a flow "host in 'in' -> http request (GET <server>/text) -> host out 'out'"
    When the host sends a message on channel "in"
    Then the interceptor has seen one request to "<server>/text"

  Scenario: A host answers http requests itself
    Given the host registers NetworkNodes(transport = HttpTransport) that answers "<server>/text" with "from the host"
    And a flow "host in 'in' -> http request (GET <server>/text) -> host out 'out'"
    When the host sends a message on channel "in"
    Then channel "out" receives a message with payload "from the host"
    And the server received no request
```

```gherkin
Feature: http request details
  # covered by: HttpRequestNodeTest ("authentication - should authenticate on server - digest SHA-256",
  # "HTTP header - should send cookie with object data", "file-upload - should upload a file",
  # "redirect-cookie - should not send cookies to the different domain when redirected(msg_cookies)",
  # "request - should append query params to url - obj", "protocol - should use tls-config - unsupported");
  # conformance corpus/gaps/http-request/{auth,methods,options,returns,url-and-payload}

  Scenario: Digest authentication
    Given a server requiring digest SHA-256 auth
    When the node requests with matching credentials
    Then the response status is 200

  Scenario: Digest authentication after a redirect
    Given "/redirectToDigest" redirects to a URL requiring digest auth
    When the node requests "/redirectToDigest" with matching credentials
    Then the digest uri is the redirect target's path and the response status is 200
```

```gherkin
Feature: outgoing header values
  # covered by: HttpRequestNodeTest "HTTP header - should reject invalid characters in header values";
  # OkHttpErrorMappingTest "Latin-1 header values are unsupported on JVM and Android"

  Scenario: A header value with a character above U+00FF
    Given an http request node and msg.headers {"X-Name": "Āx"}
    When the message arrives
    Then msg.statusCode is "ERR_INVALID_CHAR"
    And msg.payload starts with "RequestError: Invalid character in header content"

  Scenario: A Latin-1 header value on Android/JVM
    Given an http request node and msg.headers {"X-Name": "Müller"}
    When the message arrives on Android or JVM
    Then the message fails with "unsupported: non-ASCII header value (X-Name)"
```

```gherkin
Feature: https and host client
  # covered by: HttpsTest ("https - should get content from a server with a trusted certificate",
  # "https - the default client does not trust the test CA on JVM and Android"); HostClientTest
  # ("host socket factory and dns are used", "host trust store is used instead of the global one",
  # "host client stays usable after the runtime unloads"); conformance network/http-request/https

  Scenario: Untrusted certificate is rejected
    Given an HTTPS server with a self-signed certificate
    When the node requests it with the default client
    Then the message fails with a certificate error
```

```gherkin
Feature: GET with body
  # covered by: HttpRequestNodeTest "GET with a body is unsupported"; conformance corpus/gaps/http-request/get-body
  # (allowlisted on all targets)

  Scenario: GET with a body
    Given an http request node with method GET and paytoqs "body"
    When a message arrives
    Then the message fails with "unsupported: request body with GET (paytoqs: body)"

Feature: insecureHTTPParser
  # covered by: HttpRequestNodeTest "should parse broken headers - should accept broken headers";
  # conformance corpus/gaps/http-request/insecure-parser (allowlisted on node)

  Scenario: insecureHTTPParser on Node.js
    Given an http request node with insecureHTTPParser set
    When a message arrives on Node.js
    Then the message fails with "unsupported: insecureHTTPParser"

  Scenario: insecureHTTPParser on Android/JVM
    Given an http request node with insecureHTTPParser set and a server sending a malformed status line
    When a message arrives on Android or JVM
    Then the response is parsed leniently and sent on
```

```gherkin
Feature: host URL expander details
  # covered by: HttpUrlExpanderTest ("the hook result may contain mustache placeholders", "mustache placeholders
  # produced by the hook are rendered", "an empty hook result is no-url", "a hook result with a non-http scheme is
  # rejected", "the hook gets a copy of the message", "a hook exception is a node error with the message", "a timeout
  # inside the hook is a node error", "a hook exception without a message", "no hook call for msg_url", "the hook is
  # called for every message");
  # KnotengruenRuntimeFacadeTest "httpUrlExpander option ..." (Node.js)

  Scenario: The hook result decides about mustache
    Given an http request node with url "{base}/te{{p}}" and a hook replacing "{base}"
    When a message with p "xt" arrives
    Then the request goes to "<server>/text"
```

```gherkin
@acceptance
Feature: http request options

  Scenario Outline: Request options shape the request and the result
    Given a flow "host in 'in' -> http request (<method> <server><path>, ret <ret>, paytoqs <paytoqs>, auth <auth>) -> host out 'out'"
    When the host sends <msg> on channel "in"
    Then channel "out" receives a message whose "<property>" is <value>
    # JSON/text results, POST body, payload as query, method from msg, msg.url, msg.headers, basic auth via
    # credentials, response cookies, 401 without credentials

  Scenario: Errors of a request are sent as a message and reach catch nodes
    Given a flow "host in 'in' -> http request (GET a closed port) -> host out 'out'" and a catch node -> host out 'errors'
    When the host sends a message on channel "in"
    Then channel "out" receives a message whose statusCode is "ECONNREFUSED" and channel "errors" receives the error of node "req"
```

## Out of scope / deferred
- Proxy support and `tls-config` (custom CA, client certs, verify off): docs/project/DECISIONS.md D12 and Deferred › Network nodes.
- mqtt, http in/response, websocket, tcp, udp, tls, http proxy nodes: docs/project/DECISIONS.md › Deferred › Network nodes.
- Metrics/timing logs (Node-RED only emits them with metrics enabled).

## Divergences
- `docs/reference/compatibility.md` › 3. Behavioural divergences › Nodes: http request (User-Agent, `persist`, env proxies,
  formerly also Node.js query parameter regrouping).
- › Android host: http request engine, host-supplied `OkHttpClient`, cleartext URLs, trusted CAs.
- › 2. Unsupported features: http request proxy/tls-config, GET/HEAD with a body, `insecureHTTPParser` on Node.js.
- › Admin API / editor: http request dialog (TLS/proxy selectors).

## Skipped spec cases
Node-RED 5.0.8 `*_spec.js` cases that are not ported 1:1, with the reason.
- `21-httprequest_spec.js`: 73/94. Skipped 21: protocol 17 (tls-config ×3, pfx, `msg.rejectUnauthorized`, 12
  proxy env/config cases — D12, replaced by 3 tests asserting the `unsupported:` errors) and authentication 4 (proxy
  authentication, D12). Adapted: the express test app is re-implemented in `SpecServer`; "should encode the url" checks
  the request target only (no `qs` bracket parsing); "should reject broken headers" runs on Node.js only (OkHttp
  always parses that response leniently, `gradle/skipped-tests.txt`); "should accept broken headers" expects
  `unsupported: insecureHTTPParser` on Node.js.
