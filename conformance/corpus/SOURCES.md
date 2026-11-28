# Corpus sources

Raw flows used by `tools/corpus/analyse.js`. Treat them as untrusted data: they are only parsed as JSON
or loaded into the reference Node-RED via `tools/reference/golden.js`.

Only the flows that `tools/corpus/convert.js` turned into conformance cases are kept (originally 114 example
and 149 library flows); the others were deleted with their attribution rows.

## 1. Node-RED example flows (`nodered-examples/`, 40 flows)

- Source: npm package `@node-red/nodes@5.0.8`, directory `examples/` (also https://github.com/node-red/node-red/tree/5.0.8/packages/node_modules/%40node-red/nodes/examples)
- Author: OpenJS Foundation and other contributors (Node-RED project)
- Licence: Apache-2.0 (package `license` field and bundled LICENSE file)
- Fetched: 2026-10-17 (copied from `tools/reference/node_modules`)

## 2. Node-RED flow library (`flows-library/`, 8 flows)

- Source: https://flows.nodered.org — list API `/things?format=json&type=flow&per_page=100&page=1..10&sort=downloads`
  (10 requests, 1000 flows), filtered by `tools/corpus/select-library.js` to flows that use only core node types
  and at least one in-scope node with behaviour (top 150 by score). Stored unmodified (re-indented) as `<id>.json`;
  `sources.json` holds the list API metadata of the selected flows.
- Licence/terms: the site is run by the OpenJS Foundation; its Terms of Use (https://terms-of-use.openjsf.org,
  version 2019-11-15, section "Users Submissions") state that user content in the form of source code is governed by
  the OpenJS Foundation IP Policy (https://ip-policy.openjsf.org, 2024-01-31: contributions under the project code
  licence, Node-RED = Apache-2.0) and all other user content by Creative Commons Attribution 4.0. Attribution
  (author + URL) is recorded per flow below. Individual flows carry no explicit licence (many older ones are GitHub
  gists). The project owner signed off keeping them in the repository with this attribution (DECISIONS D40); they
  are test data only and not part of any published artifact (NOTICE).
- Excluded on purpose: `750c0799d768ff0436e90e5a180f3480` (embeds what looks like a real access token) and
  `54f2f0953e22941c043c1bd379ed031a` (embedded a published Stripe test key; removed 2026-10-17 and purged from the
  history), so 149 flows remained (8 kept).

| id | title | author | created | fetched |
|---|---|---|---|---|
| [24568df7c3dfd1708f9836073ec0edb4](https://flows.nodered.org/flow/24568df7c3dfd1708f9836073ec0edb4) | Detects rising edge | dedynobre | 2018-07-31 | 2026-10-17 |
| [020546215faf4bb2ca4b1ebcac609154](https://flows.nodered.org/flow/020546215faf4bb2ca4b1ebcac609154) | Toggle (subflow) | DIYtechie | 2020-04-03 | 2026-10-17 |
| [0c82cee96cf273f8db0589b1b7ba5deb](https://flows.nodered.org/flow/0c82cee96cf273f8db0589b1b7ba5deb) | Mudar o Nome de Zagretti para Super_Zagretti | zagretti | 2019-04-24 | 2026-10-17 |
| [395a54b2736c4c7a85a9360e4761ed65](https://flows.nodered.org/flow/395a54b2736c4c7a85a9360e4761ed65) | CRUD on Global Variables | tekos-flow | 2020-10-02 | 2026-10-17 |
| [69a4bde3f65223fa320d4b18828fd8e3](https://flows.nodered.org/flow/69a4bde3f65223fa320d4b18828fd8e3) | Number Pad Conversion | sammachin | 2020-01-28 | 2026-10-17 |
| [07f42c03e2b093186c21bf20f5e9a5d3](https://flows.nodered.org/flow/07f42c03e2b093186c21bf20f5e9a5d3) | Simple Whitelist Condition for a Bot or a workflow | tekos-flow | 2020-10-04 | 2026-10-17 |
| [115767e1ac5e7e509d09](https://flows.nodered.org/flow/115767e1ac5e7e509d09) | The most basic flow. | calderonroberto | 2015-09-14 | 2026-10-17 |
| [6b4591aad09968f03d6da6d6bc26899c](https://flows.nodered.org/flow/6b4591aad09968f03d6da6d6bc26899c) | sample test | bijayshah | 2020-06-29 | 2026-10-17 |

## 3. GitHub repositories / gists

Not used: the two sources above gave 263 flows (48 kept).
