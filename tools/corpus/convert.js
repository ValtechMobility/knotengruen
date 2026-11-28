#!/usr/bin/env node
// Converts corpus flows that only use in-scope nodes into conformance cases
// (conformance/cases/corpus/<source>/<slug>.case.json). Run from the repo root:
//   node tools/corpus/convert.js
// Rules (applied to a copy of the flow; the raw corpus file is not changed):
//   - debug nodes become `helper` nodes with the same id (their outputs are captured);
//   - inject nodes are kept but lose repeat/crontab/once; the case triggers them with explicit
//     `receive` steps (in y/x order, `gapMs` apart). Time-dependent `date` props are pinned to
//     the number 1700000000000 so goldens are deterministic;
//   - per-flow adjustments (patch/remove/add nodes, custom steps, timeoutMs, skip) live in convert-overrides.json.
// Flows needing deferred features (see analyse.js) or with timers > maxTimerMs and no override are skipped.
'use strict';
const fs = require('fs');
const path = require('path');
const { IN_SCOPE } = require('./nodetypes');

const CORPUS = 'conformance/corpus';
const OUT = 'conformance/cases/corpus';
const overrides = JSON.parse(fs.readFileSync(path.join(__dirname, 'convert-overrides.json'), 'utf8'));
const analysis = JSON.parse(fs.readFileSync(path.join(CORPUS, 'analysis.json'), 'utf8'));
const PINNED_DATE = 1700000000000;

const UNIT_MS = { milliseconds: 1, ms: 1, seconds: 1000, s: 1000, minutes: 60000, min: 60000, hours: 3600000, hr: 3600000, days: 86400000 };
function maxTimerMs(flow) {
    let max = 0;
    for (const n of flow) {
        if (n.type === 'delay') {
            const pt = n.pauseType || 'delay';
            if (pt === 'delay') max = Math.max(max, Number(n.timeout) * (UNIT_MS[n.timeoutUnits || 'seconds'] || 1000));
            else if (pt === 'random') max = Math.max(max, Number(n.randomLast) * (UNIT_MS[n.randomUnits || 'seconds'] || 1000));
            else if (pt === 'delayv') max = Math.max(max, 1000); // depends on msg.delay
            else max = Math.max(max, (Number(n.nbRateUnits || 1) * (UNIT_MS[(n.rateUnits || 'second') + 's'] || 1000)) / Number(n.rate || 1));
        }
        if (n.type === 'trigger') max = Math.max(max, Math.abs(Number(n.duration)) * (UNIT_MS[n.units || 'ms'] || 1));
        if (n.type === 'batch' && n.mode === 'interval') max = Math.max(max, Number(n.interval) * 1000);
        if (n.type === 'join' && n.timeout) max = Math.max(max, Number(n.timeout) * 1000);
    }
    return max;
}

function slug(rel) {
    return rel.replace(/\.json$/, '').toLowerCase().replace(/[^a-z0-9/]+/g, '-').replace(/-+\//g, '/').replace(/\/-+/g, '/').replace(/^-|-$/g, '');
}

function convert(rel, flow, ov) {
    flow = JSON.parse(JSON.stringify(flow));
    for (const [id, patch] of Object.entries(ov.patch || {})) {
        const n = flow.find(x => x.id === id);
        if (!n) throw new Error(`${rel}: patch target ${id} missing`);
        Object.assign(n, patch);
    }
    if (ov.remove) flow = flow.filter(n => !ov.remove.includes(n.id));
    if (ov.add) flow.push(...JSON.parse(JSON.stringify(ov.add)));
    const out = [];
    for (const n of flow) {
        if (n.type === 'debug') {
            out.push({ id: n.id, type: 'helper', z: n.z, name: n.name || undefined, x: n.x, y: n.y, wires: [] });
            continue;
        }
        if (n.type === 'inject') {
            n.repeat = ''; n.crontab = ''; n.once = false;
            if (Array.isArray(n.props)) {
                for (const p of n.props) {
                    if (p.p === 'payload' && p.vt === undefined && n.payloadType === 'date') { n.payloadType = 'num'; n.payload = String(PINNED_DATE); }
                    if (p.vt === 'date') { p.vt = 'num'; p.v = String(PINNED_DATE); }
                }
            } else if (n.payloadType === 'date') { n.payloadType = 'num'; n.payload = String(PINNED_DATE); }
        }
        out.push(n);
    }
    let steps = ov.steps;
    if (!steps) {
        const injects = flow.filter(n => n.type === 'inject').sort((a, b) => String(a.z).localeCompare(String(b.z)) || (a.y - b.y) || (a.x - b.x));
        steps = [];
        injects.forEach((n, i) => {
            if (i > 0) steps.push({ waitMs: ov.gapMs || 50 });
            steps.push({ receive: n.id, msg: {} });
        });
    }
    if (!steps.length) throw new Error('no steps (no inject nodes) and no override');
    const waits = steps.reduce((s, x) => s + (x.waitMs || 0), 0);
    const c = {
        name: `corpus: ${ov.name || rel.replace(/\.json$/, '')}`,
        source: `conformance/corpus/${rel}`,
        flow: out,
        steps,
        timeoutMs: ov.timeoutMs || (waits + maxTimerMs(out) + 300),
    };
    if (ov.expectCount) c.expectCount = ov.expectCount;
    if (ov.note) c.note = ov.note;
    return c;
}

let written = 0; const skipped = [];
for (const f of analysis) {
    const ov = overrides[f.flow] || {};
    const flowTypes = Object.keys(f.types).filter(t => t !== 'tab' && t !== 'subflow' && !/^subflow:/.test(t));
    if (ov.skip) { skipped.push(`${f.flow}: ${ov.skip}`); continue; }
    if (f.deferred.length) continue;
    if (!flowTypes.some(t => IN_SCOPE.has(t))) continue;
    const flow = JSON.parse(fs.readFileSync(path.join(CORPUS, f.flow), 'utf8'));
    if (!ov.patch && !ov.allowLongTimers && maxTimerMs(flow) > 3000) { skipped.push(`${f.flow}: timers > 3s, no override`); continue; }
    try {
        const c = convert(f.flow, flow, ov);
        const file = path.join(OUT, slug(f.flow) + '.case.json');
        fs.mkdirSync(path.dirname(file), { recursive: true });
        fs.writeFileSync(file, JSON.stringify(c, null, 1) + '\n');
        written++;
    } catch (e) {
        skipped.push(`${f.flow}: ${e.message}`);
    }
}
console.log(`wrote ${written} case(s)`);
skipped.forEach(s => console.log('skipped', s));
