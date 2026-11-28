# Nodes

Knotengruen runs the flows of the Node-RED® 5.0.8 core nodes it implements, plus a few of its own. Node modules are
opt-in: register the ones a flow needs with `nodes(...)` in the `Knotengruen { }` builder
([embedding.md](embedding.md)). A flow that uses an unregistered type fails to deploy with `MissingTypesException`.

| Module (artifact `knotengruen-<module>`) | Registered as | Node types | Details |
|---|---|---|---|
| `nodes-common` | `CommonNodes` | inject, debug, complete, catch, status, link in / out / call, comment, junction, global-config, unknown | [spec](../superpowers/specs/nodes-common.md) |
| `nodes-function` | `FunctionNodes` | switch, change, range, template, delay, trigger, filter (rbe) | [spec](../superpowers/specs/nodes-function.md) |
| `nodes-sequence` | `SequenceNodes` | split, join, sort, batch | [spec](../superpowers/specs/nodes-sequence.md) |
| `nodes-network` | `NetworkNodes` | http request (OkHttp on Android/JVM, Ktor on Node.js), tls-config, http proxy (config nodes that load but are inert, D49) | [spec](../superpowers/specs/nodes-network.md) |
| `nodes-host` | `HostNodes()` | host in, host out (bridge to the host application, not in Node-RED) | [embedding.md](embedding.md#2-host-channels) |
| `nodes-extra` | `ExtraNodes()` | start, datetime_switch, location_switch (Knotengruen's own, opt-in) | [spec](../superpowers/specs/nodes-extra.md) |
| `nodes-contrib` | `ContribNodes()` | throttle, counter (ports of community packages, opt-in) | [spec](../superpowers/specs/nodes-contrib.md) |

The `start` node (`nodes-extra`) sends one message the first time its flow starts, built from a property list like
inject's: an empty property name means `msg.payload`, a property without a type is the current time in ms
(`KnotengruenConfig.clock`); without properties the message is empty (`{_msgid}`). Details:
[nodes-extra spec](../superpowers/specs/nodes-extra.md) (R-EXTRA-3, R-EXTRA-19).

Not available: function, exec, mqtt, http in / response, websocket, tcp, udp, csv, html, json, xml, yaml, file nodes
(not planned, D49), and everything that needs JSONata (deferred; such flows load and the node fails with an
`unsupported: jsonata` error). Custom node types are written in Kotlin ([embedding.md](embedding.md#3-custom-node-types-and-config-nodes)).

- Per-node option status (supported, differs, deferred): [features.md](../reference/features.md#nodes).
- Exact behavioural differences from Node-RED 5.0.8: [compatibility.md](../reference/compatibility.md#nodes).
- Option-level test coverage: [conformance/coverage-matrix.md](../../conformance/coverage-matrix.md).
