#!/usr/bin/env node
// Runs conformance cases (*.case.json) in the reference Node-RED 5.0.8 runtime and writes *.golden.json.
//
// Case format:
// {
//   "name": "...",
//   "flow": [ ...flow JSON; capture outputs by wiring to nodes of type "helper"... ],
//   "credentials": { "<nodeId>": { ... } },          (optional)
//   "steps": [ { "receive": "<nodeId>", "msg": {...} } | { "waitMs": 100 } | { "awaitCount": 2 } ],
//                                                    (awaitCount: wait until this many messages were captured in
//                                                     total, e.g. between independent http requests whose order a
//                                                     wall-clock gap cannot guarantee; bounded by timeoutMs)
//                    | { "deploy": [ ...flow... ], "deployType": "nodes", "credentials": {...} }
//                                                    (redeploy: deployType full (default), nodes or flows; helper
//                                                     and error capture continue on the new node instances)
//   "settings": { "nodeMessageBufferMaxLength": 2 }, (optional runtime settings for this case; "<tmp>" in a string
//                                                     is a fresh temporary directory, e.g. a localfilesystem context
//                                                     store dir; configured context stores are loaded)
//   "now": 1718454896789, "timeZone": "UTC",       (optional: Date is fixed at this time (a global Date shim, timers
//                                                     stay real; Knotengruen: a test clock starting there) and the
//                                                     local time zone for date formats; use UTC (portable));
//   "nowAdvances": true,                             (the fixed Date then moves on with real time, e.g. crontab)
//   "captureDebug": true,                            (optional: also capture the debug sidebar messages, see below)
//   "expectCount": 2,                                (stop when this many messages were captured)
//   "timeoutMs": 2000                                (otherwise stop after this time; default 1000)
// }
// Golden format: { "messages": [ { "node": "<helperId>", "msg": {...} } ], "errors": [...] } plus, with captureDebug,
// "debug": [ <data of every RED.comms.publish("debug", data) of a debug node> ] in publish order (log records the
// runtime forwards to the sidebar are left out); a non-string encoded "msg" is parsed and its top-level _msgid removed.
// _msgid and msg.error.stack are removed; Buffers serialise as {"type":"Buffer","data":[...]} (JSON.stringify semantics).
'use strict';
const fs = require('fs');
const path = require('path');
// Resolve CLI paths first: node-red-node-test-helper locates node-red via the nearest package.json of the cwd.
const TARGETS = process.argv.slice(2).map(t => path.resolve(t));
process.chdir(__dirname);
const helper = require('node-red-node-test-helper');

/** Replaces the global Date: `new Date()`/`Date.now()` read [now] (plus the real time elapsed if [advances]). */
function fixDate(now, advances) {
    const RealDate = Date;
    const start = RealDate.now();
    const current = () => advances ? now + (RealDate.now() - start) : now;
    class FixedDate extends RealDate {
        constructor(...args) { if (args.length === 0) super(current()); else super(...args); }
        static now() { return current(); }
    }
    global.Date = FixedDate;
    return () => { global.Date = RealDate; };
}
const contextModule = require(path.join(__dirname, 'node_modules/@node-red/runtime/lib/nodes/context'));

const core = path.join(__dirname, 'node_modules/@node-red/nodes/core');
const NODE_FILES = [
    'common/05-junction', 'common/20-inject', 'common/21-debug', 'common/24-complete', 'common/25-catch',
    'common/25-status', 'common/60-link', 'common/90-comment', 'common/91-global-config', 'common/98-unknown',
    'function/10-switch', 'function/15-change', 'function/16-range', 'function/80-template', 'function/89-delay',
    'function/89-trigger', 'function/rbe', 'network/21-httprequest',
    'sequence/17-split', 'sequence/18-sort', 'sequence/19-batch',
].map(f => require(path.join(core, f + '.js'))).concat([
    // contrib packages ported by nodes-contrib (D47), installed in tools/reference
    'node-red-contrib-throttle/throttle', 'node-red-contrib-counter/counter',
].map(f => require(path.join(__dirname, 'node_modules', f + '.js'))));

helper.init(require.resolve('node-red'));

function strip(msg) {
    const copy = JSON.parse(JSON.stringify(msg));
    delete copy._msgid;
    // error stacks hold local paths; the conformance runner ignores them
    if (copy.error && typeof copy.error === 'object') delete copy.error.stack;
    return copy;
}

/** A debug sidebar message without its random parts (see the golden format). */
function stripDebug(data) {
    const copy = JSON.parse(JSON.stringify(data));
    if (typeof copy.msg === 'string' && !/^string/.test(copy.format || '')) {
        try {
            copy.msg = JSON.parse(copy.msg);
            if (copy.msg && typeof copy.msg === 'object') delete copy.msg._msgid;
        } catch (ignored) { /* not JSON: compared as text */ }
    }
    return copy;
}

const runtimeEvents = require(path.join(__dirname, 'node_modules/@node-red/util')).events;

function runCase(c) {
    return new Promise((resolve, reject) => {
        const messages = [];
        const errors = [];
        const debug = [];
        // node debug messages only (log records forwarded to the sidebar carry a level and a timestamp)
        const onComms = e => { if (e.topic === 'debug' && !('level' in e.data)) debug.push(stripDebug(e.data)); };
        if (c.captureDebug) runtimeEvents.on('comms', onComms);
        const tmp = c.settings && JSON.stringify(c.settings).includes('<tmp>')
            ? fs.mkdtempSync(path.join(require('os').tmpdir(), 'kg-golden-')) : null;
        const settings = tmp ? JSON.parse(JSON.stringify(c.settings).split('<tmp>').join(tmp.replace(/\\/g, '/')))
            : (c.settings || {});
        helper.settings(settings); // merged with the defaults; {} restores them
        const savedTz = process.env.TZ;
        if (c.timeZone) process.env.TZ = c.timeZone;
        // nowAdvances: the fake Date moves on with real time (timers that wait for a wall-clock time, e.g. crontab)
        const fakeDate = c.now !== undefined ? fixDate(c.now, !!c.nowAdvances) : null;
        let finished = false;
        const finish = () => {
            if (finished) return;
            finished = true;
            clearTimeout(timer);
            runtimeEvents.off('comms', onComms);
            if (fakeDate) fakeDate();
            if (c.timeZone) { if (savedTz === undefined) delete process.env.TZ; else process.env.TZ = savedTz; }
            helper.unload()
                .then(() => c.settings && c.settings.contextStorage ? contextModule.close() : undefined)
                .then(() => { if (tmp) fs.rmSync(tmp, { recursive: true, force: true }); })
                .then(() => resolve(c.captureDebug ? { messages, errors, debug } : { messages, errors }))
                .catch(reject);
        };
        const timer = setTimeout(finish, c.timeoutMs || 1000);
        const captured = n => new Promise(r => {
            const check = () => (finished || messages.length >= n) ? r() : setTimeout(check, 5);
            check();
        });
        helper.load(NODE_FILES, c.flow, c.credentials || {}, async () => {
            try {
                // capture on every node instance once (a redeploy creates new instances of changed nodes)
                const watched = new WeakSet();
                const watch = flow => {
                    flow.filter(n => n.type !== 'tab').forEach(n => {
                        const node = helper.getNode(n.id);
                        if (!node || watched.has(node)) return;
                        watched.add(node);
                        if (n.type === 'helper') {
                            node.on('input', msg => {
                                messages.push({ node: n.id, msg: strip(msg) });
                                if (c.expectCount && messages.length >= c.expectCount) setImmediate(finish);
                            });
                        } else {
                            node.on('call:error', call => errors.push({ node: n.id, error: String(call.args[0]) }));
                        }
                    });
                };
                watch(c.flow);
                // the JS helper never loads configured context stores (Node-RED does at start): load them here
                if (c.settings && c.settings.contextStorage) await contextModule.load();
                for (const step of c.steps || []) {
                    if (step.waitMs) await new Promise(r => setTimeout(r, step.waitMs));
                    if (step.awaitCount) await captured(step.awaitCount);
                    if (finished) break;
                    if (step.deploy) {
                        await helper.setFlows(step.deploy, step.deployType || 'full', step.credentials || {});
                        watch(step.deploy);
                        if (finished) break;
                    }
                    if (step.receive) helper.getNode(step.receive).receive(step.msg || {});
                }
            } catch (e) {
                errors.push({ node: null, error: String(e) });
                finish();
            }
        });
    });
}

async function main() {
    const targets = TARGETS;
    if (targets.length === 0) {
        console.error('usage: golden.js <case.json|dir>...');
        process.exit(2);
    }
    const files = targets.flatMap(t => fs.statSync(t).isDirectory()
        ? fs.readdirSync(t, { recursive: true }).filter(f => f.endsWith('.case.json')).map(f => path.join(t, f))
        : [t]);
    await new Promise(r => helper.startServer(r));
    for (const file of files) {
        const c = JSON.parse(fs.readFileSync(file, 'utf8'));
        const result = await runCase(c);
        const out = file.replace(/\.case\.json$/, '.golden.json');
        fs.writeFileSync(out, JSON.stringify(result, null, 2) + '\n');
        console.log(`${file}: ${result.messages.length} message(s), ${result.errors.length} error(s)`);
    }
    await new Promise(r => helper.stopServer(r));
}

main().catch(e => { console.error(e); process.exit(1); });
