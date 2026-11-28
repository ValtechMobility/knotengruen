#!/usr/bin/env node
// Records Admin API conformance goldens (conformance/admin/**/*.case.json -> *.golden.json) from the reference
// Node-RED 5.0.8 (tools/reference). Requires `npm ci` in tools/reference; runs locally only.
//
//   node tools/reference/admin-golden.js conformance/admin            # all cases
//   node tools/reference/admin-golden.js conformance/admin/flows      # subtree or single *.case.json
//   node tools/reference/admin-golden.js --dump <dir> conformance/admin/editor/load.case.json
//                                     (also writes every normalised text body to <dir> for diffing hashed bodies)
//
// Each case starts Node-RED (red.js) with a fresh userDir: settings.js = Node-RED's default settings.js + Knotengruen's
// fixed switches (no palette manager, no diagnostics) +
// {credentialSecret: false} + the case's "settings"; flows.json / flows_cred.json = the case's "flow" /
// "credentials". Then the steps run in order. Case format:
// {
//   "name": "...",
//   "settings": { ... },                         (optional, settings.js entries; also given to Knotengruen)
//   "flow": [ ... ],                             (initial flows.json)
//   "credentials": { "<nodeId>": { ... } },      (optional initial flows_cred.json: fake test values only)
//   "steps": [
//     { "request": "GET /flows", "headers": {...}, "body": <json>, "rawBody": "...", "contentType": "...",
//       "settleMs": 500 },                       (an HTTP request; "{{rev}}" in path/body = the last "rev" any response
//                                                 returned, "{{lastId}}" = the last "id" a POST /flow returned;
//                                                 settleMs: how long comms are collected after the response)
//     { "subscribe": ["notification/#", ...] }   (opens /comms on first use and subscribes; retained messages are
//                                                 recorded as this step's comms)
//     { "waitMs": 300 }                          (a pause, e.g. for an inject "once")
//     { "file": "flows.json" }                   (records a userDir file: JSON parsed, else text)
//   ]
// }
// A request step may carry "divergence": {"reason": "<COMPATIBILITY row>", "compare": ["status", ...]} (only these
// fields are compared) and/or "knotengruen": {<expected entry>} (Knotengruen's documented answer, compared instead of
// the reference's); the recorder ignores both: the golden always holds the reference's answer.
// Golden: { "rulesApplied": [<rule ids that changed the reference's answers>], "steps": [ <one entry per step> ] }; a request entry is {"status", "contentType", one of "json" | "text" |
// "bodyLength"+"bodyFnv1a64" (bodies above 4000 characters, hashed as UTF-8 after normalisation) | "empty": true,
// "comms": [ {topic, data} ... ] (only once /comms is open)}; a file entry {"json"} / {"text"} / {"missing": true}.
//
// Everything is compared except what conformance/admin/normalisation.json says (each rule with its reason); the
// recorder applies the same rules to the reference, the Kotlin runner (AdminConformanceTest) to Knotengruen.
'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');
const net = require('net');
const { spawn } = require('child_process');

const refModules = path.join(__dirname, 'node_modules');
const WebSocket = require(path.join(refModules, 'ws'));
const DEFAULT_SETTINGS = require(path.join(refModules, 'node-red/settings.js'));

const MAX_INLINE = 4000;
const DEFAULT_SETTLE_MS = 500;

let dumpDir = null;
const args = process.argv.slice(2);
if (args[0] === '--dump') { dumpDir = path.resolve(args[1]); args.splice(0, 2); }
const TARGETS = args.map(t => path.resolve(t));
if (TARGETS.length === 0) { console.error('usage: admin-golden.js [--dump <dir>] <dir|case.json>...'); process.exit(2); }

/** FNV-1a 64 over bytes (the Kotlin runner uses the same). */
function fnv1a64(bytes) {
    let h = 0xcbf29ce484222325n;
    for (const b of bytes) h = ((h ^ BigInt(b)) * 0x100000001b3n) & 0xffffffffffffffffn;
    return h.toString(16).padStart(16, '0');
}

// --- normalisation (keep in sync with AdminNormalisation.kt) ---------------------------------------------------------

function findRulesFile(start) {
    let dir = fs.statSync(start).isDirectory() ? start : path.dirname(start);
    while (dir !== path.dirname(dir)) {
        const f = path.join(dir, 'normalisation.json');
        if (fs.existsSync(f)) return f;
        dir = path.dirname(dir);
    }
    throw new Error('no normalisation.json above ' + start);
}

const ACTIONS = ['removeKeys', 'filterArray', 'replaceText', 'filterHtmlModules', 'lowerCase', 'generatedId',
    'stripDebugMsgid', 'sortByTopic', 'dropTopics', 'dropLogRecords'];
const TARGETS_OF_RULES = ['body', 'contentType', 'comms'];

function loadRules(file) {
    const doc = JSON.parse(fs.readFileSync(file, 'utf8'));
    const ids = new Set();
    for (const r of doc.rules) {
        if (!r.id || !r.reason || !r.action) throw new Error('rule without id/reason/action: ' + JSON.stringify(r));
        if (!ACTIONS.includes(r.action)) throw new Error(`rule ${r.id}: unknown action ${r.action}`);
        if (!TARGETS_OF_RULES.includes(r.target)) throw new Error(`rule ${r.id}: unknown target ${r.target}`);
        if (ids.has(r.id)) throw new Error('duplicate rule id ' + r.id);
        ids.add(r.id);
    }
    // a list is an array, "$name" (doc.lists) or a single string
    const resolveList = v => {
        if (typeof v !== 'string') return v;
        if (!v.startsWith('$')) return [v];
        if (!doc.lists[v.substring(1)]) throw new Error('unknown list ' + v);
        return doc.lists[v.substring(1)];
    };
    return doc.rules.map(r => ({ ...r, keep: resolveList(r.keep), drop: resolveList(r.drop), match: new RegExp(r.match),
        cases: r.cases ? new RegExp(r.cases) : null }));
}

function getPath(obj, p) {
    if (!p) return obj;
    // objects only, like the Kotlin side (no array indices)
    return p.split('.').reduce((o, k) => (o && typeof o === 'object' && !Array.isArray(o)) ? o[k] : undefined, obj);
}

function applyJson(rule, json) {
    switch (rule.action) {
        case 'removeKeys': {
            for (const p of rule.paths) {
                const parts = p.split('.');
                const parent = getPath(json, parts.slice(0, -1).join('.'));
                if (parent && typeof parent === 'object' && !Array.isArray(parent)) delete parent[parts[parts.length - 1]];
            }
            return json;
        }
        case 'filterArray': {
            const keepItem = item => {
                const v = rule.key ? (item && typeof item === 'object' ? item[rule.key] : undefined) : item;
                if (rule.keep) return rule.keep.includes(v);
                return !rule.drop.includes(v);
            };
            if (!rule.path) return Array.isArray(json) ? json.filter(keepItem) : json;
            const arr = getPath(json, rule.path);
            if (Array.isArray(arr)) {
                const parts = rule.path.split('.');
                const parent = getPath(json, parts.slice(0, -1).join('.'));
                parent[parts[parts.length - 1]] = arr.filter(keepItem);
            }
            return json;
        }
        default:
            return json;
    }
}

function applyText(rule, text) {
    switch (rule.action) {
        case 'replaceText':
            return text.replace(new RegExp(rule.pattern, 'g'), () => rule.replacement); // literal, as in Kotlin
        case 'filterHtmlModules': {
            const marker = '\n<!-- --- [red-module:';
            const parts = text.split(marker);
            let result = parts[0];
            for (const part of parts.slice(1)) {
                const id = part.substring(0, part.indexOf('] --- -->'));
                if (rule.keep ? rule.keep.includes(id) : !rule.drop.includes(id)) result += marker + part;
            }
            return result;
        }
        default:
            return text;
    }
}

/** Debug sidebar messages: the encoded msg parsed (unless a string format) and its random _msgid removed. */
function stripDebugMsgid(entry) {
    if (entry.topic !== 'debug' || !entry.data || typeof entry.data.msg !== 'string') return entry;
    if (/^string/.test(entry.data.format || '')) return entry;
    try {
        const msg = JSON.parse(entry.data.msg);
        if (msg && typeof msg === 'object') delete msg._msgid;
        return { ...entry, data: { ...entry.data, msg } };
    } catch (ignored) {
        return entry;
    }
}

/** A runtime log record in the debug sidebar whose text (msg, or an encoded error's message) matches r.drop. */
function droppedLogRecord(r, e) {
    if (e.topic !== 'debug' || !e.data || !('level' in e.data)) return false;
    const msg = e.data.msg;
    const text = typeof msg === 'string' ? msg : (msg && msg.data && typeof msg.data.message === 'string' ? msg.data.message : '');
    return r.drop.some(p => new RegExp(p).test(text));
}

class Normaliser {
    /** [caseKey]: the case path below the rules' directory without .case.json (rules with "cases" apply to matches). */
    constructor(rules, caseKey) {
        this.rules = rules.filter(r => !r.cases || r.cases.test(caseKey));
        this.generated = new Map();
        this.used = new Set();
    }

    matching(key, target) {
        return this.rules.filter(r => r.target === target && r.match.test(key));
    }

    /** Placeholders for generated ids seen so far, everywhere in [value]. */
    replaceGenerated(value) {
        if (this.generated.size === 0) return value;
        let text = JSON.stringify(value);
        for (const [id, placeholder] of this.generated) text = text.split(id).join(placeholder);
        return JSON.parse(text);
    }

    json(key, json) {
        for (const r of this.matching(key, 'body')) {
            if (r.action === 'generatedId') {
                const id = getPath(json, r.path);
                if (typeof id === 'string' && !this.generated.has(id)) {
                    this.generated.set(id, `<generated:${this.generated.size + 1}>`);
                    this.used.add(r.id);
                }
                continue;
            }
            const before = JSON.stringify(json);
            json = applyJson(r, json);
            if (JSON.stringify(json) !== before) this.used.add(r.id);
        }
        return this.replaceGenerated(json);
    }

    text(key, text) {
        for (const r of this.matching(key, 'body')) {
            const before = text;
            text = applyText(r, text);
            if (text !== before) this.used.add(r.id);
        }
        return text;
    }

    contentType(key, value) {
        let v = value;
        for (const r of this.matching(key, 'contentType')) {
            if (r.action === 'lowerCase') { const before = v; v = v.toLowerCase(); if (v !== before) this.used.add(r.id); }
        }
        return v;
    }

    comms(key, entries) {
        let list = entries;
        for (const r of this.matching(key, 'comms')) {
            const before = JSON.stringify(list);
            if (r.action === 'stripDebugMsgid') list = list.map(stripDebugMsgid);
            else if (r.action === 'sortByTopic') list = list.map((e, i) => [e, i]).sort((a, b) =>
                a[0].topic < b[0].topic ? -1 : a[0].topic > b[0].topic ? 1 : a[1] - b[1]).map(p => p[0]);
            else if (r.action === 'dropTopics') list = list.filter(e => !r.drop.some(t => new RegExp(t).test(e.topic)));
            else if (r.action === 'dropLogRecords') list = list.filter(e => !droppedLogRecord(r, e));
            else list = list.map(e => ({ ...e, data: applyJson(r, e.data) }));
            if (JSON.stringify(list) !== before) this.used.add(r.id);
        }
        return this.replaceGenerated(list);
    }
}

// --- reference process -----------------------------------------------------------------------------------------------

function freePort() {
    return new Promise((resolve, reject) => {
        const s = net.createServer();
        s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
        s.on('error', reject);
    });
}

function startReference(userDir, port) {
    return new Promise((resolve, reject) => {
        const bin = path.join(refModules, 'node-red/red.js');
        const child = spawn(process.execPath, [bin, '-u', userDir, '-p', String(port)], { stdio: ['ignore', 'pipe', 'pipe'] });
        let log = '';
        const timer = setTimeout(() => { child.kill(); reject(new Error('Node-RED did not start:\n' + log)); }, 30000);
        const onData = d => {
            log += d;
            if (/Started flows|Stopped flows|Waiting for missing types/.test(log)) { clearTimeout(timer); resolve(child); }
        };
        child.stdout.on('data', onData);
        child.stderr.on('data', d => { log += d; });
        child.on('exit', code => { clearTimeout(timer); reject(new Error(`Node-RED exited (${code}):\n` + log)); });
    });
}

const sleep = ms => new Promise(r => setTimeout(r, ms));

function substitute(text, vars) {
    return text.split('{{rev}}').join(vars.rev || '').split('{{lastId}}').join(vars.lastId || '');
}

async function runCase(file, rules, rulesDir) {
    const c = JSON.parse(fs.readFileSync(file, 'utf8'));
    const userDir = fs.mkdtempSync(path.join(os.tmpdir(), 'kg-admin-golden-'));
    // Knotengruen's fixed switches, set the same way in the reference: credentials unencrypted (D19), no palette
    // manager, no diagnostics endpoint (COMPATIBILITY "Admin API")
    const settings = { ...DEFAULT_SETTINGS, credentialSecret: false, uiHost: '127.0.0.1',
        externalModules: { palette: { allowInstall: false, allowUpload: false } },
        diagnostics: { enabled: false, ui: false }, ...(c.settings || {}) };
    delete settings.uiPort;
    fs.writeFileSync(path.join(userDir, 'settings.js'), 'module.exports = ' + JSON.stringify(settings, null, 4) + ';\n');
    fs.writeFileSync(path.join(userDir, 'flows.json'), JSON.stringify(c.flow || [], null, 4));
    if (c.credentials) fs.writeFileSync(path.join(userDir, 'flows_cred.json'), JSON.stringify(c.credentials, null, 4));
    const port = await freePort();
    const base = `http://127.0.0.1:${port}`;
    const child = await startReference(userDir, port);
    const norm = new Normaliser(rules, path.relative(rulesDir, file).split(path.sep).join('/').replace(/\.case\.json$/, ''));
    const vars = {};
    const results = [];
    let ws = null;
    const frames = [];
    try {
        await sleep(300); // inject "once" timers etc. are part of the case (waitMs); this only lets the start settle
        for (const [index, step] of (c.steps || []).entries()) {
            if (step.waitMs !== undefined) { await sleep(step.waitMs); results.push({}); continue; }
            if (step.file !== undefined) {
                const f = path.join(userDir, step.file);
                const key = 'FILE ' + step.file;
                if (!fs.existsSync(f)) { results.push({ missing: true }); continue; }
                const text = fs.readFileSync(f, 'utf8');
                let json;
                try { json = JSON.parse(text); } catch (ignored) { /* text */ }
                results.push(json !== undefined ? { json: norm.json(key, json) } : { text: norm.text(key, text) });
                continue;
            }
            if (step.subscribe !== undefined) {
                if (!ws) {
                    ws = new WebSocket(`ws://127.0.0.1:${port}/comms`);
                    await new Promise((resolve, reject) => { ws.on('open', resolve); ws.on('error', reject); });
                    ws.on('message', data => JSON.parse(String(data)).forEach(m => frames.push(m)));
                }
                frames.length = 0;
                for (const topic of step.subscribe) ws.send(JSON.stringify({ subscribe: topic }));
                await sleep(step.settleMs !== undefined ? step.settleMs : DEFAULT_SETTLE_MS);
                results.push({ comms: norm.comms('SUBSCRIBE', frames.splice(0)) });
                continue;
            }
            const space = step.request.indexOf(' ');
            const method = step.request.substring(0, space);
            const rawPath = step.request.substring(space + 1);
            const key = `${method} ${rawPath}`;
            const urlPath = substitute(rawPath, vars);
            const init = { method, headers: { ...(step.headers || {}) } };
            if (step.body !== undefined) {
                init.body = substitute(JSON.stringify(step.body), vars);
                init.headers['Content-Type'] = step.contentType || 'application/json';
            } else if (step.rawBody !== undefined) {
                init.body = step.rawBody;
                if (step.contentType) init.headers['Content-Type'] = step.contentType;
            }
            frames.length = 0;
            const res = await fetch(base + urlPath, init);
            const bytes = Buffer.from(await res.arrayBuffer());
            const contentType = res.headers.get('content-type') || '';
            const entry = { status: res.status, contentType: norm.contentType(key, contentType) };
            const media = contentType.split(';')[0].trim();
            if (bytes.length === 0) {
                entry.empty = true;
            } else if (media === 'application/json') {
                const json = JSON.parse(bytes.toString('utf8'));
                if (json && typeof json === 'object' && typeof json.rev === 'string') vars.rev = json.rev;
                if (method === 'POST' && rawPath === '/flow' && json && typeof json.id === 'string') vars.lastId = json.id;
                const normalised = norm.json(key, json);
                const compact = JSON.stringify(normalised);
                if (compact.length > MAX_INLINE) {
                    entry.bodyLength = Buffer.byteLength(compact);
                    entry.bodyFnv1a64 = fnv1a64(Buffer.from(compact, 'utf8'));
                    dump(file, index, compact);
                } else {
                    entry.json = normalised;
                }
            } else if (/^text\/|javascript|xml|svg/.test(media)) {
                const text = norm.text(key, bytes.toString('utf8'));
                if (text.length > MAX_INLINE) {
                    entry.bodyLength = Buffer.byteLength(text);
                    entry.bodyFnv1a64 = fnv1a64(Buffer.from(text, 'utf8'));
                    dump(file, index, text);
                } else {
                    entry.text = text;
                }
            } else {
                entry.bodyLength = bytes.length;
                entry.bodyFnv1a64 = fnv1a64(bytes);
            }
            if (ws) {
                await sleep(step.settleMs !== undefined ? step.settleMs : DEFAULT_SETTLE_MS);
                entry.comms = norm.comms(key, frames.splice(0));
            }
            results.push(entry);
        }
    } finally {
        if (ws) ws.close();
        if (child.exitCode === null && child.signalCode === null) {
            const exited = new Promise(r => child.once('exit', r));
            child.kill();
            await exited;
        }
        fs.rmSync(userDir, { recursive: true, force: true });
    }
    return { golden: { rulesApplied: [...norm.used].sort(), steps: results }, used: norm.used };
}

function dump(caseFile, index, text) {
    if (!dumpDir) return;
    fs.mkdirSync(dumpDir, { recursive: true });
    fs.writeFileSync(path.join(dumpDir, `${path.basename(caseFile, '.case.json')}.${index}.reference.txt`), text);
}

function collect(target) {
    if (fs.statSync(target).isFile()) return [target];
    return fs.readdirSync(target, { withFileTypes: true }).flatMap(e => {
        const p = path.join(target, e.name);
        if (e.isDirectory()) return collect(p);
        return e.name.endsWith('.case.json') ? [p] : [];
    }).sort();
}

(async () => {
    for (const target of TARGETS) {
        const rulesFile = findRulesFile(target);
        const rules = loadRules(rulesFile);
        for (const file of collect(target)) {
            const { golden, used } = await runCase(file, rules, path.dirname(rulesFile));
            const out = file.replace(/\.case\.json$/, '.golden.json');
            fs.writeFileSync(out, JSON.stringify(golden, null, 1) + '\n');
            console.log(`${path.relative(process.cwd(), out)}: ${golden.steps.length} steps; rules applied: ${[...used].join(', ') || '-'}`);
        }
    }
})().catch(e => { console.error(e); process.exit(1); });
