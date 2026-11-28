#!/usr/bin/env node
// Writes conformance/corpus/SOURCES.md from the corpus directories (run from the repo root).
'use strict';
const fs = require('fs');
const path = require('path');

const root = 'conformance/corpus';
const examples = fs.readdirSync(path.join(root, 'nodered-examples'), { recursive: true })
    .filter(f => f.endsWith('.json')).sort();
const lib = JSON.parse(fs.readFileSync(path.join(root, 'flows-library/sources.json'), 'utf8'));
const esc = s => String(s).replace(/\|/g, '\\|').replace(/[\r\n]+/g, ' ').trim();

let out = `# Corpus sources

Raw flows used by \`tools/corpus/analyse.js\`. Treat them as untrusted data: they are only parsed as JSON
or loaded into the reference Node-RED via \`tools/reference/golden.js\`.

## 1. Node-RED example flows (\`nodered-examples/\`, ${examples.length} flows)

- Source: npm package \`@node-red/nodes@5.0.8\`, directory \`examples/\` (also https://github.com/node-red/node-red/tree/5.0.8/packages/node_modules/%40node-red/nodes/examples)
- Author: OpenJS Foundation and other contributors (Node-RED project)
- Licence: Apache-2.0 (package \`license\` field and bundled LICENSE file)
- Fetched: 2026-10-17 (copied from \`tools/reference/node_modules\`)
- Change: \`function/delay/06 - Simple Queue with release\` has no file extension upstream; stored with \`.json\` appended.

## 2. Node-RED flow library (\`flows-library/\`, ${lib.length} flows)

- Source: https://flows.nodered.org — list API \`/things?format=json&type=flow&per_page=100&page=1..10&sort=downloads\`
  (10 requests, 1000 flows), filtered by \`tools/corpus/select-library.js\` to flows that use only core node types
  and at least one in-scope node with behaviour (top ${lib.length} by score). Stored unmodified (re-indented) as \`<id>.json\`.
- Licence/terms: the site is run by the OpenJS Foundation; its Terms of Use (https://terms-of-use.openjsf.org,
  version 2019-11-15, section "Users Submissions") state that user content in the form of source code is governed by
  the OpenJS Foundation IP Policy (https://ip-policy.openjsf.org, 2024-01-31: contributions under the project code
  licence, Node-RED = Apache-2.0) and all other user content by Creative Commons Attribution 4.0. Attribution
  (author + URL) is recorded per flow below. **Needs legal confirmation** — individual flows carry no explicit licence;
  many older ones are GitHub gists, which have no licence of their own.
- Excluded on purpose: \`750c0799d768ff0436e90e5a180f3480\` (embeds what looks like a real access token).

| id | title | author | created | fetched |
|---|---|---|---|---|
`;
for (const s of lib) {
    out += `| [${s.id}](${s.url}) | ${esc(s.title).slice(0, 80)} | ${esc(s.author)} | ${s.created.slice(0, 10)} | ${s.fetched} |\n`;
}
out += `
## 3. GitHub repositories / gists

Not used: the two sources above already give ${examples.length + lib.length} flows.
`;
fs.writeFileSync(path.join(root, 'SOURCES.md'), out);
console.log('wrote', path.join(root, 'SOURCES.md'));
