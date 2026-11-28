# Extra nodes (Knotengruen's own node types)
- **Modules:** `:nodes-extra` (`ExtraNodes`, node behaviour), `:nodes-extra-editor` (`ExtraNodeSet`: HTML, help, editor
  catalogs, Leaflet / leaflet-geoman from their npm tarballs), `:nodes-extra-messages` (`ExtraMessages`: warning, error
  and status texts) — split by D48
- **Decisions:** D46, D48

## Scope
Node types that are not part of Node-RED 5.0.8 or a contrib package, ported from an earlier Node-RED port.
Editor module name `knotengruen-extra`, one node set per type (`knotengruen-extra/start`, …). Shipped like the other
node modules (Android/JVM and Node.js), opt-in via `nodes(…, ExtraNodes())`.

## Requirements
- **R-EXTRA-1** `ExtraNodes` registers `start` with node set `knotengruen-extra/start`; the editor HTML is served as an
  `EditorNodeSet` (module `knotengruen-extra`, version = library version).
- **R-EXTRA-2** Editor: category `common`, colour `#a6bbcf`, icon `inject.svg`, 0 inputs, 1 output, properties `name`
  and `props` (inject's property list, R-EXTRA-19; default `[]`, so existing and new nodes send `{_msgid}` until
  properties are added; a new row is `msg.payload` = timestamp; an empty name is saved as `payload`), label
  `name || "start"`, no inject button, short help text.
- **R-EXTRA-3** On start the node schedules one send 100 ms later (fixed, `nodeScope` timer, cancelled on close). When
  it fires: if node context key `started` (default store) is `true`, nothing happens; otherwise it builds the message from
  `props` (R-EXTRA-19; without `props` `{_msgid}` only, no payload, no topic), sets `started` to `true`, flushes the
  default store (R-CTX-13) without awaiting the flush before sending, and sends the message.
- **R-EXTRA-4** The flag is node context, so it survives restarts and redeploys while the node id stays in the flows,
  and is removed by the runtime's context `clean` when a deploy removes the node (R-CTX-8). Persistence across process
  restarts requires a persistent default store (`localfilesystem`); with `memory` it triggers on every process start.
  Node-RED context semantics apply unchanged: without any `contextStorage` setting, closing a node
  deletes its context, so the node fires again after every restart/full deploy; inside a subflow the scope is
  `<templateNodeId>:<instanceId>` and the context clean keeps it while the template node exists (a removed and re-added
  instance with the same id does not fire again in the same process; with `localfilesystem` the clean removes the
  instance's `<base>/<instanceId>/` directory, so after a process restart it fires again; a new instance id fires).
- **R-EXTRA-5** A failed flag read or write/flush logs a WARN on the node and the message is still sent.
- **R-EXTRA-19** (Knotengruen behaviour, not Node-RED behaviour) `props` is an array of
  `{p, v, vt}` like inject's; each entry sets message property `p` to the typed input `v`/`vt`, evaluated like inject
  (`str`, `num`, `bool`, `json`, `bin`, `date`, `env`, `msg`, `flow`, `global`, …; JSONata unsupported), in order.
  Unlike inject a missing or empty `p` means `payload` (inject skips the entry) and a missing `vt` means `date`
  (inject: string); `date` with an empty `v` is the runtime clock (`KnotengruenConfig.clock`) in ms, a number. Missing
  `props` or `[]` give `{_msgid}`. Evaluation errors are reported like inject's (one node error, texts joined with
  `; `); then nothing is sent and the flag is not set, so the node tries again on the next start. Examples (clock
  1234556677): `[{"p":"payloadOutput","v":"","vt":"date"}]` → `{"payloadOutput":1234556677}`; `[{}]` →
  `{"payload":1234556677}`; `[{"p":"payloadOutput","vt":"str","v":"exampleValue"}]` →
  `{"payloadOutput":"exampleValue"}`.

### datetime_switch
Routes each incoming message by the **current local time** (the runtime clock `KnotengruenConfig.clock` in the `KnotengruenTimeZone` of `ExtraNodes(timeZone)`, default system zone) —
not by a message property — using "between" rules with partial ISO timestamps. Ported from an earlier port with
the fixes agreed on 2026-10-18 (overnight/New-Year wrap, impossible dates, strict format, editor bugs).
- **R-EXTRA-6** Type `datetime_switch`, set `knotengruen-extra/datetime_switch`. Config: `name`, `rules` (array of
  `{t, v, vt, v2, v2t}`; `t` ∈ `btwn`, `else`; anything else = unknown), `outputs`. Legacy keys `vt2`, `property`,
  `propertyType`, `checkall`, `repair` are accepted and ignored.
- **R-EXTRA-7** Routing: rules are evaluated in order; the first matching rule wins and the message object is sent
  unchanged on that rule's output only (other outputs null). No match → nothing is sent. `else` always matches;
  unknown types never match (WARN once at start).
- **R-EXTRA-8** Value format: `[date][T time] | [T]time` (a time after a date needs the `T`; a time alone may omit
  it), date `[YYYY]-[MM]-[DD]` (both dashes required when a date is given),
  time `[HH]:[mm][:[ss]]` (at least one colon; each given part exactly two digits; month 1–12, day 1–31, hour 0–23,
  minute/second 0–59). At least one part must be given. Examples: `2024-01-05`, `-12-24`, `--15`, `2023-12-`,
  `T13:00`, `13:00:45`, `T13:00:`, `T:00:00`, `T12::00`, `2024-01-05T08:30`, `2023-12-T13:00`
  (`2023-12-13:00` is invalid). An invalid value makes its rule never
  match and the node reports an error with the value at start (red status).
- **R-EXTRA-9** Resolution, over the parts year, month, day, hour, minute, second:
  parts **before the first given part** come from now (they define how often the range repeats: no year → yearly,
  … only minute/second given → hourly); **all other missing parts** (gaps and parts after the last given one) take
  the lowest value for the start (month/day 1, time 0) and the highest for the end (last day of the month, 23, 59).
  A day beyond the month's length is clamped to the month's last day. The start is inclusive; the end includes its
  last second (match while `now < end + 1 s`).
- **R-EXTRA-10** Wrap: if the resolved start is after the resolved end and **neither value has a year**, the rule
  matches when `now ≥ start` or `now < end + 1 s` (overnight, across New Year, across month ends, within the hour).
  If either value has a year, start after end never matches (WARN at start if both have a year).
- **R-EXTRA-11** Empty `v` = no lower bound, empty `v2` = no upper bound (both empty = always matches).
- **R-EXTRA-12** Editor: category `function`, colour `#E2D96E`, icon `switch.svg`, palette label "Datetime Switch",
  1 input, `outputs` = number of rules; editable rule list (between / otherwise) with date and time fields, format
  hints and inline validation, rule order kept as entered (no sorting of `else`, so wires stay on their outputs);
  output labels show the range; help registered for `datetime_switch` (not `switch`); messages in the
  `knotengruen-extra/datetime_switch` catalog.

### location_switch
Routes each incoming message by the **current position** from a host-supplied `LocationProvider` (geofencing) —
not by a message property. Ported from an earlier port with the fixes agreed on 2026-10-18.
- **R-EXTRA-13** Host API: `fun interface LocationProvider { suspend fun getLocation(): Location? }`,
  `data class Location(val lat: Double, val lng: Double)`, passed as `ExtraNodes(locationProvider = …)`; Node.js:
  option `locationProvider: () => Promise<{lat, lng} | null>`. Without a provider the node fails to start with
  `location_switch: no location provider configured`.
- **R-EXTRA-14** Type `location_switch`, set `knotengruen-extra/location_switch`. Config: `name`, `rules` (array of
  `{t, v, vt}`; `t` ∈ `inside`, `else`; anything else = unknown, never matches, WARN once at start), `outputs`.
  `v` is a GeoJSON `FeatureCollection` (`vt` = `"object"`); features with `Polygon` and `MultiPolygon` geometry count,
  others are ignored with a WARN at start; malformed GeoJSON makes that rule never match and reports an error at start
  (red status). Also accepted: a bare `Feature`, `Polygon` or `MultiPolygon`, and the GeoJSON as JSON text;
  `vt` is ignored. The GeoJSON is parsed once at start.
- **R-EXTRA-15** Per message: the node awaits `getLocation()` (in `nodeScope`, messages handled in arrival order,
  cancelled on close). `null`, `NaN` or out-of-range coordinates → the message is dropped (debug log only). A throwing
  provider → `done(error)` (catch nodes), nothing sent; this includes the provider's own cancellation (e.g.
  `withTimeout`) while the node is running. Otherwise the first matching rule wins and the message object
  is sent unchanged on that output only; no match → nothing sent.
- **R-EXTRA-16** "inside": the point (GeoJSON order `[lng, lat]`, `Double`) lies inside any polygon of the collection —
  inside its outer ring and outside all its holes (even-odd ray casting per ring). Points exactly on an edge are
  unspecified. A ring needs at least 3 distinct positions (`[lng, lat]` numbers, extra altitude ignored); an unclosed
  ring is closed implicitly. Polygons crossing the antimeridian are not supported (the editor cannot draw them).
  Positions outside lng -180..180 / lat -90..90 are kept but WARNed at start (those parts never match); ignored
  geometries are WARNed once per rule with a count per type.
- **R-EXTRA-17** Editor: category `function`, colour `#a6bbcf`, icon `switch.svg`, palette label "Location Switch",
  1 input, `outputs` = number of rules; rule list (inside / otherwise) with a Leaflet map per inside-rule to draw
  polygons/rectangles/circles and cut holes (circles converted to 32-point polygons), winding rewound to RFC 7946,
  full coordinate precision, one world without copies (no longitudes beyond ±180), validation flags inside rules
  without an area or with out-of-range positions; rule order kept
  as entered (no sorting of `else`); unique map ids per editor session, maps disposed on close; tiles from the
  configured tile server (R-EXTRA-18) with its attribution (the editor needs network access to show tiles). Leaflet
  and leaflet-geoman-free are bundled as editor files (R-ADMIN-19) and loaded once; NOTICE lists Leaflet (BSD-2),
  leaflet-geoman-free (MIT), geojson-rewind (ISC); their licence texts ship in the editor artifacts (R-BUILD-32).
- **R-EXTRA-18** The tile server of the location_switch editor map is a host setting: `MapTiles(urlTemplate,
  attribution, maxZoom = 19)` (`nodes-extra-editor`; the template must contain `{z}`, `{x}`, `{y}`, `maxZoom` 1..30),
  passed as `ExtraNodeSet.forTypes(types, mapTiles)` / `ExtraNodeSet.locationSwitch(mapTiles)`,
  `KnotengruenAdminConfig.locationSwitchMapTiles` (`admin-embed`) (the `startAdmin` option
  `mapTiles: { url, attribution, maxZoom? }` of the Node.js admin is not part of the repository for now).
  Default `MapTiles.OPEN_STREET_MAP` (`https://tile.openstreetmap.org/{z}/{x}/{y}.png`, "© OpenStreetMap
  contributors" linked to the copyright page). The set serves it as `resources/knotengruen-extra/location_switch/
  map-tiles.json`; the editor loads it with Leaflet and shows its load error (no map, no fallback to OpenStreetMap) if
  it cannot be read. Background: the OpenStreetMap tile usage policy.

```gherkin
Feature: location_switch geofencing
  # reference: the earlier port's tests (behaviour, not wording)
  Background:
    Given a location_switch with rules [inside square (0,0)-(2,2); otherwise]

  Scenario Outline: The position decides the output
    Given the location provider reports lat <lat> and lng <lng>
    When a message arrives
    Then the message leaves on output <output>

    Examples:
      | lat | lng | output |
      | 1   | 1   | 1      |
      | 1   | 3   | 2      |
      | 3   | 1   | 2      |
      | -1  | -1  | 2      |

  Scenario: A hole is outside
    Given the inside rule is a square (0,0)-(4,4) with a hole (1,1)-(3,3)
    And the location provider reports lat 2 and lng 2
    When a message arrives
    Then the message leaves on output 2

  Scenario: Any polygon of a MultiPolygon counts
    Given the inside rule is a MultiPolygon of squares (0,0)-(1,1) and (5,5)-(6,6)
    And the location provider reports lat 5.5 and lng 5.5
    When a message arrives
    Then the message leaves on output 1

  @acceptance
  Scenario: No position fix drops the message
    Given the location provider reports no location
    When a message arrives
    Then no output receives a message

  @acceptance
  Scenario: A failing provider is reported to catch nodes
    Given the location provider throws "gps unavailable"
    When a message arrives
    Then a catch node receives the message with error.message "Error: gps unavailable" (Node-RED `err.toString()`)
    And no output receives a message
```

## Acceptance criteria
- [x] `StartNodeTest` (commonTest, virtual time) covers R-EXTRA-3..5; persistence with a real `localfilesystem` store.
- [x] `StartNodeTest` covers R-EXTRA-19 (examples, typed inputs, empty/missing `props`, errors); editor
  property list (R-EXTRA-2).
- [x] Editor set served by `admin-embed` when `ExtraNodes` is registered (test).
- [x] Gate `./gradlew :nodes-extra:check :nodes-extra:koverVerify` green; docs/reference/features.md row.
- [x] datetime_switch: `DateTimeRangeTest` covers every Examples row of "datetime_switch ranges" (R-EXTRA-8..11);
  `DatetimeSwitchNodeTest` covers R-EXTRA-6/7/10 warnings and the routing scenarios.
- [x] datetime_switch editor (R-EXTRA-12) and catalog served by `admin-embed` (tests); checked in a
  browser; docs/reference/features.md row; gate green.
- [x] `@acceptance` scenarios of "datetime_switch routing" as Cucumber features.
- [x] location_switch: `GeoJsonAreasTest` covers the "location_switch geofencing" rows, holes, MultiPolygon, winding,
  Double precision and malformed GeoJSON (R-EXTRA-14/16); `LocationSwitchNodeTest` covers R-EXTRA-13..15 (provider
  null/NaN/out of range/throwing, order while suspended, cancellation on close, legacy configs); Node.js option tested
  in `KnotengruenRuntimeFacadeTest`.
- [x] location_switch editor (R-EXTRA-17) and files served by `admin-embed` (tests); checked in a
  browser.
- [x] `@acceptance` scenarios of "location_switch geofencing" as Cucumber features.
- [x] tile server configurable (R-EXTRA-18) — `ExtraNodeSetTest` (default, custom, validation),
  `KnotengruenAdminTest` (served file, configured server), `StartAdminTest` (`mapTiles` option, invalid values); checked in
  a browser.
- [x] D48: `nodes-extra` holds behaviour only (no editor content, `runtimeArtifactsCheck`); `ExtraNodeSet` in `nodes-extra-editor`, Leaflet / leaflet-geoman from npm; texts as keys in `nodes-extra-messages` (default texts unchanged).

## Scenarios
```gherkin
Feature: start node
  @acceptance
  Scenario: Fires once on the first start
    Given a runtime with a localfilesystem default context store
    And a flow "start -> host out 'out'"
    When the host starts the runtime
    Then channel "out" receives one message after 100 ms

  @acceptance
  Scenario: Does not fire again after a restart
    Given the flow "start -> host out 'out'" has already fired once in this user directory
    When the host closes the runtime and starts a new runtime on the same user directory with the same flows
    Then channel "out" receives nothing

  @acceptance
  Scenario: Fires again after the node was removed and added again
    Given the flow "start -> host out 'out'" has already fired once
    When the host deploys flows without the start node
    And then deploys the original flows again
    Then channel "out" receives one message after the second deploy
```

```gherkin
Feature: datetime_switch ranges
  # reference: the earlier port's tests (behaviour, not wording); the date used for time-only cases is any fixed day
  Scenario Outline: A time or date is inside or outside a range
    Given a datetime_switch rule between "<start>" and "<end>"
    When a message arrives at local time "<now>"
    Then the rule <result>

    Examples:
      | start      | end        | now                 | result         |
      | T13:00:45  | T18:00:45  | 2024-03-12T14:00:00 | matches        |
      | T13:00     | T18:00     | 2024-03-12T17:00:00 | matches        |
      | T13:00     | T18:00     | 2024-03-12T18:00:01 | matches        |
      | T13:00     | T18:00     | 2024-03-12T18:01:00 | does not match |
      | T13:00:    | T18:00:    | 2024-03-12T14:00:00 | matches        |
      | T13:00:    | T18:00:    | 2024-03-12T20:00:00 | does not match |
      | 2024-01-01 | 2024-01-10 | 2024-01-05T12:00:00 | matches        |
      | 2024-01-01 | 2024-01-10 | 2024-01-10T23:59:59 | matches        |
      | 2024-01-01 | 2024-01-10 | 2024-01-12T00:00:00 | does not match |
      | T13:00:    | 2024-01-01 | 2024-03-12T20:00:00 | does not match |
      | --01       | --31       | 2024-03-12T08:00:00 | matches        |
      | 2023-12-31 | 2024-01-02 | 2024-01-01T10:00:00 | matches        |
      | 2023-12-   | 2024-01-   | 2023-12-30T10:00:00 | matches        |
      | 2023-12-   | 2024-01-   | 2024-01-31T23:00:00 | matches        |
      | 2023-12-   | 2024-01-   | 2024-02-01T00:00:00 | does not match |
      | T:00:00    | T:15:59    | 2024-03-12T14:12:00 | matches        |
      | T:00:00    | T:15:59    | 2024-03-12T23:18:00 | does not match |
      | T:00:00    | T:15:59    | 2024-03-12T00:30:00 | does not match |
      | T12::00    | T16::30    | 2024-03-12T14:12:12 | matches        |
      | T12::00    | T16::30    | 2024-03-12T16:59:31 | does not match |

  Scenario Outline: Ranges without a year wrap around
    Given a datetime_switch rule between "<start>" and "<end>"
    When a message arrives at local time "<now>"
    Then the rule <result>

    Examples:
      | start  | end    | now                 | result         |
      | T18:00 | T12:00 | 2024-03-12T20:00:00 | matches        |
      | T22:00 | T06:00 | 2024-03-13T01:00:00 | matches        |
      | T22:00 | T06:00 | 2024-03-13T07:00:00 | does not match |
      | -12-20 | -01-06 | 2025-01-03T09:00:00 | matches        |
      | -12-20 | -01-06 | 2024-12-24T09:00:00 | matches        |
      | -12-20 | -01-06 | 2025-02-01T09:00:00 | does not match |
      | --25   | --05   | 2024-03-02T09:00:00 | matches        |
      | T:45   | T:15   | 2024-03-12T10:50:00 | matches        |
      | T:45   | T:15   | 2024-03-12T10:30:00 | does not match |

  Scenario: A day that does not exist in the month is clamped
    Given a datetime_switch rule between "--28" and "--31"
    When a message arrives at local time "2024-02-29T12:00:00"
    Then the rule matches

  Scenario Outline: Invalid values are reported and never match
    Given a datetime_switch rule between "<start>" and "T18:00"
    When the flow starts
    Then the node reports an error naming "<start>"
    And a message at any time does not match that rule

    Examples:
      | start      |
      | 8:00       |
      | T25:00     |
      | 2024-13-01 |
      | T::        |
      | tomorrow   |

  Scenario: Empty bounds are open
    Given a datetime_switch rule between "" and "2024-01-10"
    When a message arrives at local time "2020-06-01T00:00:00"
    Then the rule matches
```

```gherkin
Feature: datetime_switch routing
  @acceptance
  Scenario: The first matching rule gets the message
    Given a flow "host in 'in' -> datetime_switch [between T08:00 and T12:00; between T10:00 and T18:00; otherwise] -> host out 'a', 'b', 'c'"
    And the local time is 2024-03-12T11:00:00
    When the host sends a message on channel "in"
    Then channel "a" receives the message unchanged
    And channels "b" and "c" receive nothing

  @acceptance
  Scenario: Otherwise catches everything else
    Given the same flow and the local time 2024-03-12T20:00:00
    When the host sends a message on channel "in"
    Then only channel "c" receives the message

  @acceptance
  Scenario: No matching rule and no otherwise drops the message
    Given a flow "host in 'in' -> datetime_switch [between T08:00 and T12:00] -> host out 'a'"
    And the local time is 2024-03-12T20:00:00
    When the host sends a message on channel "in"
    Then channel "a" receives nothing
```

## Divergences
None from Node-RED (not a Node-RED node). The context `flush` it relies on is a Knotengruen extension (R-CTX-13).
