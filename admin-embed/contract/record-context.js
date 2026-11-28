#!/usr/bin/env node
// Records the Admin API context endpoints (editor Context Data sidebar, typed input key completion) from the
// reference Node-RED 5.0.8 (tools/reference).
//
//   node admin-embed/contract/record-context.js            (requires `npm ci` in tools/reference)
//
// Starts Node-RED with a throwaway userDir, two context stores and functionGlobalContext; a function node fills
// node/flow/global context (incl. a subflow instance). Then it replays REQUESTS and writes
// admin-embed/src/commonTest/fixtures/context-contract.json. ContextContractTest sets the same values on a Knotengruen
// (CONTEXT_VALUES there must match the function code below) and replays the file against KnotengruenAdmin.
'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');
const net = require('net');
const { spawn } = require('child_process');

const root = path.resolve(__dirname, '../..');
const refModules = path.join(root, 'tools/reference/node_modules');
const out = path.join(__dirname, '../src/commonTest/fixtures/context-contract.json');

const SETTINGS = {
    flowFile: 'flows.json',
    credentialSecret: false,
    contextStorage: { memory: { module: 'memory' }, file: { module: 'memory' } },
    functionGlobalContext: { seed: 1, os: 'x' },
};

const FUNC = `
context.set('count', 5);
context.set('s', 'file-val', 'file');
context.set('obj', {a: 1, b: [1, 2, 3], c: {d: 'x'}});
context.set('long', 'a'.repeat(1500));
context.set('arr', new Array(1200).fill(1));
context.set('buf', Buffer.from('hi'));
context.set('nul', null);
context.set('k#1', true);
context.set('mix', {n: null, d: new Date(0), s: 'x', u: undefined, a: []});
flow.set('f', {a: 1, b: [1, 2]});
flow.set('ff', 'file-flow', 'file');
global.set('g', 'x');
global.set('seed', 2, 'file');
return msg;`;
const SUB_FUNC = `flow.set('inSub', 7); context.set('subNode', 8); return msg;`;

// Keep the ids in sync with ContextContractTest.FLOWS (node types differ: only ids matter).
const FLOWS = [
    { id: 'f1', type: 'tab', label: 'Flow 1' },
    { id: 'i1', type: 'inject', z: 'f1', x: 100, y: 100, once: true, onceDelay: 0.1, repeat: '', payload: '',
      payloadType: 'date', wires: [['n1', 'sfi']] },
    { id: 'n1', type: 'function', z: 'f1', x: 300, y: 100, func: FUNC, outputs: 1, wires: [[]] },
    { id: 'sfi', type: 'subflow:sf1', z: 'f1', x: 300, y: 200, wires: [] },
    { id: 'sf1', type: 'subflow', name: 'sub', in: [{ x: 50, y: 50, wires: [{ id: 'sn1' }] }], out: [] },
    { id: 'sn1', type: 'function', z: 'sf1', x: 200, y: 50, func: SUB_FUNC, outputs: 1, wires: [[]] },
];

// Express answers unrouted paths with an HTML 404 ("Cannot GET ..."); those are covered by ContextRoutesTest.
const REQUESTS = [
    'GET /settings',
    'GET /context/global',
    'GET /context/global?store=file',
    'GET /context/global/g',
    'GET /context/global/seed?store=file',
    'GET /context/global/os?store=file',
    'GET /context/global/missing',
    'GET /context/global?store=nope',
    'GET /context/global/g?store=nope',
    'GET /context/global/%23:(file)::seed',
    'GET /context/node/n1',
    'GET /context/node/n1?store=file',
    'GET /context/node/n1/count',
    'GET /context/node/n1/count?store=memory',
    'GET /context/node/n1/count?store=file',
    'GET /context/node/n1/obj.c.d',
    'GET /context/node/n1/k%231',
    'GET /context/node/n1/a..b',
    'GET /context/node/n1/$parent.f',
    'GET /context/node/n1/mix',
    'GET /context/node/n1/nul',
    'GET /context/node/unknown',
    'GET /context/node/unknown/x',
    'GET /context/node/i1',
    'GET /context/flow/f1',
    'GET /context/flow/f1/',
    'GET /context/flow/nope',
    'GET /context/flow/nope/x',
    'GET /context/node/sfi',
    'GET /context/flow/sfi',
    'GET /context/node/sfi-sn1',
    'GET /context/node/sn1',
    'GET /context/flow/sfi/$parent.f',
    'GET /context/node/sfi/$parent.f',
    'GET /context/global/?store=memory&keysOnly',
    'GET /context/global/?keysOnly',
    'GET /context/node/n1?keysOnly',
    'GET /context/node/n1/obj?store=memory&keysOnly',
    'GET /context/node/n1/count?keysOnly',
    'GET /context/node/n1/arr?keysOnly',
    'GET /context/node/n1/buf?keysOnly',
    'GET /context/node/n1/mix?keysOnly',
    'GET /context/node/n1/nul?keysOnly',
    'GET /context/node/n1/missing?keysOnly',
    'GET /context/node/n1/a..b?keysOnly',
    'GET /context/node/nope?keysOnly',
    'GET /context/node/nope/x?keysOnly',
    'GET /context/flow/f1/f.b?keysOnly',
    'GET /context/node/n1/count?store=nope&keysOnly',
    'DELETE /context/node/n1/count',
    'GET /context/node/n1/count',
    'DELETE /context/node/n1/',
    'DELETE /context/node/n1/s?store=file',
    'GET /context/node/n1?store=file',
    'DELETE /context/node/n1/x?store=nope',
    'DELETE /context/node/unknown/x',
    'DELETE /context/node/n1/a..b',
    'DELETE /context/global/g',
    'DELETE /context/global/seed',
    'GET /context/global',
    'DELETE /context/flow/nope/x',
    'DELETE /context/flow/f1/f.a',
    'GET /context/flow/f1/f',
    'DELETE /context/global/',
    'DELETE /context/node/sfi/inSub',
    'GET /context/flow/sfi',
];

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
        child.stdout.on('data', d => {
            log += d;
            if (log.includes('Started flows')) { clearTimeout(timer); resolve(child); }
        });
        child.stderr.on('data', d => { log += d; });
    });
}

const sleep = ms => new Promise(r => setTimeout(r, ms));

(async () => {
    const userDir = fs.mkdtempSync(path.join(os.tmpdir(), 'nr-context-contract-'));
    fs.writeFileSync(path.join(userDir, 'settings.js'), 'module.exports = ' + JSON.stringify(SETTINGS) + ';');
    fs.writeFileSync(path.join(userDir, 'flows.json'), JSON.stringify(FLOWS));
    const port = await freePort();
    const child = await startReference(userDir, port);
    const base = `http://127.0.0.1:${port}`;
    const exchanges = [];
    try {
        await sleep(1500); // the inject fires once after 0.1 s
        for (const request of REQUESTS) {
            const [method, urlPath] = request.split(' ');
            const res = await fetch(base + urlPath, { method, headers: { Accept: 'application/json' } });
            const text = await res.text();
            let body = text.length ? JSON.parse(text) : null;
            if (urlPath === '/settings') body = { context: body.context };
            exchanges.push({ method, path: urlPath, status: res.status, body });
        }
    } finally {
        child.kill();
        fs.rmSync(userDir, { recursive: true, force: true });
    }
    fs.writeFileSync(out, JSON.stringify(exchanges, null, 1) + '\n');
    console.log(`wrote ${exchanges.length} exchanges to ${path.relative(root, out)}`);
})().catch(e => { console.error(e); process.exit(1); });
