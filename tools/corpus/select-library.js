#!/usr/bin/env node
// Selects flows from downloaded flows.nodered.org list pages (JSON from
// https://flows.nodered.org/things?format=json&type=flow&per_page=100&page=N) that use only core node types
// and at least one "interesting" in-scope node. Writes each flow to <outDir>/<id>.json and provenance to
// <outDir>/sources.json. Downloaded data is treated as data only (JSON.parse, never evaluated).
// usage: select-library.js <downloadDir> <outDir> <fetchedDate> [max]
'use strict';
const fs = require('fs');
const path = require('path');
const { classify } = require('./nodetypes');

const INTERESTING = new Set(['switch', 'change', 'range', 'template', 'delay', 'trigger', 'rbe', 'http request',
    'split', 'join', 'sort', 'batch', 'inject', 'link call', 'catch', 'status', 'complete']);

// Flows excluded on purpose (e.g. they embed what looks like a real credential).
const EXCLUDE = new Set(['750c0799d768ff0436e90e5a180f3480']);

const [dlDir, outDir, fetched, maxArg] = process.argv.slice(2);
const max = Number(maxArg || 160);
fs.mkdirSync(outDir, { recursive: true });
const seen = new Set();
const candidates = [];
for (const f of fs.readdirSync(dlDir).filter(f => f.endsWith('.json')).sort()) {
    const page = JSON.parse(fs.readFileSync(path.join(dlDir, f), 'utf8'));
    for (const x of page.data) {
        if (seen.has(x._id) || EXCLUDE.has(x._id)) continue;
        seen.add(x._id);
        let flow;
        try { flow = JSON.parse(x.flow); } catch (e) { continue; }
        if (!Array.isArray(flow) || flow.some(n => !n || typeof n.type !== 'string')) continue;
        const classes = flow.map(n => classify(n.type));
        if (classes.includes('contrib')) continue;
        const interesting = new Set(flow.filter(n => INTERESTING.has(n.type)).map(n => n.type));
        if (interesting.size === 0) continue;
        candidates.push({ x, flow, score: interesting.size + (classes.includes('deferred') ? 0 : 5) });
    }
}
candidates.sort((a, b) => b.score - a.score || a.x._id.localeCompare(b.x._id));
const sources = [];
for (const { x, flow } of candidates.slice(0, max)) {
    fs.writeFileSync(path.join(outDir, x._id + '.json'), JSON.stringify(flow, null, 1) + '\n');
    sources.push({
        id: x._id,
        title: x.description || '',
        url: 'https://flows.nodered.org/flow/' + x._id,
        author: (x.owner && x.owner.login) || (x.gitOwners && x.gitOwners[0]) || '',
        created: x.created_at || '',
        updated: x.updated_at || '',
        fetched,
    });
}
fs.writeFileSync(path.join(outDir, 'sources.json'), JSON.stringify(sources, null, 1) + '\n');
console.log(`${candidates.length} candidates, wrote ${sources.length}`);
