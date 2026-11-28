#!/usr/bin/env node
// Records the flow run state (`runtimeState`, `GET/POST /flows/state`, Deploy menu "Stop/Start flows") from the
// reference Node-RED 5.0.8 (tools/reference).
//
//   node admin-embed/contract/record-flow-state.js            (requires `npm ci` in tools/reference)
//
// Two phases with a throwaway userDir each:
// - "disabled": default settings (no runtimeState): `/settings`, `GET /flows/state`, `POST /flows/state`;
// - "enabled": `runtimeState: {enabled: true, ui: true}`: stop/start over the API, deploy and reload while stopped,
//   invalid states, then a restart with the stored state `stop` and a final start.
// Every step records the HTTP exchange, the `/comms` notifications (runtime-state, runtime-deploy, node status), the
// runtime's [info]/[warn] log lines (without timestamps) and `.config.runtime.json`. Output:
// admin-embed/src/commonTest/fixtures/flow-state-contract.json, replayed by FlowStateContractTest.
'use strict';
const fs = require('fs');
const os = require('os');
const path = require('path');
const net = require('net');
const { spawn } = require('child_process');

const root = path.resolve(__dirname, '../..');
const refModules = path.join(root, 'tools/reference/node_modules');
const WebSocket = require(path.join(refModules, 'ws'));
const out = path.join(__dirname, '../src/commonTest/fixtures/flow-state-contract.json');

// Keep in sync with FlowStateContractTest.FLOWS.
const FLOWS = [
    { id: 't1', type: 'tab', label: 'Flow 1', disabled: false, info: '', env: [] },
    { id: 'i1', type: 'inject', z: 't1', name: '', props: [{ p: 'payload' }], repeat: '', crontab: '', once: true,
      onceDelay: 0.1, topic: '', payload: 'hi', payloadType: 'str', x: 100, y: 80, wires: [['d1']] },
    { id: 'd1', type: 'debug', z: 't1', name: '', active: true, tosidebar: true, console: false, tostatus: true,
      complete: 'payload', targetType: 'msg', statusVal: 'payload', statusType: 'auto', x: 300, y: 80, wires: [] },
];
const FLOWS_2 = FLOWS.map(n => n.id === 'i1' ? { ...n, payload: 'changed' } : n);

function freePort() {
    return new Promise((resolve, reject) => {
        const s = net.createServer();
        s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => resolve(p)); });
        s.on('error', reject);
    });
}

const sleep = ms => new Promise(r => setTimeout(r, ms));

class ReferenceProcess {
    constructor(userDir, port) {
        this.userDir = userDir;
        this.port = port;
        this.lines = [];
    }

    start() {
        return new Promise((resolve, reject) => {
            const bin = path.join(refModules, 'node-red/red.js');
            this.child = spawn(process.execPath, [bin, '-u', this.userDir, '-p', String(this.port)],
                { stdio: ['ignore', 'pipe', 'pipe'] });
            let all = '';
            let pending = '';
            const timer = setTimeout(() => { this.child.kill(); reject(new Error('Node-RED did not start:\n' + all)); }, 30000);
            this.child.stdout.on('data', d => {
                all += d;
                pending += d;
                const parts = pending.split('\n');
                pending = parts.pop();
                parts.forEach(l => {
                    const m = /^\d+ \w+ [\d:]+ - \[(info|warn|error)\] (.*)$/.exec(l);
                    if (m) this.lines.push(`[${m[1]}] ${m[2]}`);
                });
                if (/(Started|Stopped) flows/.test(all)) { clearTimeout(timer); resolve(); }
            });
            this.child.stderr.on('data', d => { all += d; });
        });
    }

    async stop() {
        const exited = new Promise(r => this.child.on('exit', r));
        this.child.kill();
        await exited;
    }

    takeLines() {
        // only the runtime's flow lifecycle lines: start-up banners, paths and versions differ between runtimes
        const kept = this.lines.filter(l => /flows|Flows/.test(l) && !/Flows file/.test(l));
        this.lines = [];
        return kept;
    }
}

async function phase(name, settings, script) {
    const userDir = fs.mkdtempSync(path.join(os.tmpdir(), 'nr-flow-state-'));
    fs.writeFileSync(path.join(userDir, 'settings.js'), 'module.exports = ' + JSON.stringify(settings) + ';');
    fs.writeFileSync(path.join(userDir, 'flows.json'), JSON.stringify(FLOWS));
    const port = await freePort();
    let nr = new ReferenceProcess(userDir, port);
    const steps = [];
    let ws = null;
    let frames = [];
    const base = `http://127.0.0.1:${port}`;

    async function connect() {
        ws = new WebSocket(`ws://127.0.0.1:${port}/comms`);
        await new Promise((resolve, reject) => { ws.on('open', resolve); ws.on('error', reject); });
        ws.on('message', data => JSON.parse(String(data)).forEach(m => frames.push(m)));
        ['notification/#', 'status/#'].forEach(topic => ws.send(JSON.stringify({ subscribe: topic })));
    }

    function runtimeConfig() {
        const file = path.join(userDir, '.config.runtime.json');
        return fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : null;
    }

    const api = {
        async start() {
            await nr.start();
            await sleep(500);
            await connect();
        },
        async restart() {
            ws.close();
            await nr.stop();
            nr = new ReferenceProcess(userDir, port);
            frames = [];
        },
        async step(stepName, method, urlPath, opts = {}) {
            frames = [];
            const headers = { Accept: 'application/json', ...(opts.headers || {}) };
            let body;
            if (opts.body !== undefined) {
                headers['Content-Type'] = 'application/json';
                body = JSON.stringify(opts.body);
            }
            const res = await fetch(base + urlPath, { method, headers, body });
            const text = await res.text();
            let resBody;
            try { resBody = text.length ? JSON.parse(text) : null; } catch (e) { resBody = { text: text.trim() }; }
            if (opts.transform) resBody = opts.transform(resBody);
            await sleep(600);
            const notifications = frames
                .filter(m => m.topic === 'notification/runtime-state' || m.topic === 'notification/runtime-deploy' ||
                    m.topic.startsWith('status/'))
                .map(m => ({ topic: m.topic, data: m.data }));
            steps.push({
                name: stepName, method, path: urlPath, headers: opts.headers || {},
                ...(opts.body !== undefined ? { body: opts.body } : {}),
                status: res.status, response: resBody, comms: notifications, log: nr.takeLines(),
                runtimeConfig: runtimeConfig(),
            });
            return resBody;
        },
        async startupStep(stepName) {
            frames = [];
            await nr.start();
            await sleep(500);
            const startupLog = nr.takeLines();
            await connect();
            await sleep(600);
            steps.push({
                name: stepName, startup: true,
                comms: frames.filter(m => m.topic === 'notification/runtime-state' || m.topic.startsWith('status/'))
                    .map(m => ({ topic: m.topic, data: m.data })),
                log: startupLog, runtimeConfig: runtimeConfig(),
            });
        },
    };
    try {
        await script(api);
        ws && ws.close();
    } finally {
        if (nr.child) await nr.stop().catch(() => {});
        fs.rmSync(userDir, { recursive: true, force: true });
    }
    return { name, settings, steps };
}

const settingsOnly = body => ({ runtimeState: body.runtimeState });
const flowsRev = body => (body && body.rev ? { rev: '<rev>' } : body);

(async () => {
    const base = { flowFile: 'flows.json', credentialSecret: false };
    const phases = [];
    phases.push(await phase('disabled', base, async api => {
        await api.start();
        await api.step('settings', 'GET', '/settings', { transform: settingsOnly });
        await api.step('get state', 'GET', '/flows/state');
        await api.step('post stop', 'POST', '/flows/state', { body: { state: 'stop' } });
        await api.step('get state after post', 'GET', '/flows/state');
    }));
    phases.push(await phase('api only', { ...base, runtimeState: { enabled: true } }, async api => {
        await api.start();
        await api.step('settings', 'GET', '/settings', { transform: settingsOnly });
    }));
    phases.push(await phase('ui without api', { ...base, runtimeState: { enabled: false, ui: true } }, async api => {
        await api.start();
        await api.step('settings', 'GET', '/settings', { transform: settingsOnly });
        await api.step('post stop', 'POST', '/flows/state', { body: { state: 'stop' } });
    }));
    phases.push(await phase('enabled', { ...base, runtimeState: { enabled: true, ui: true } }, async api => {
        await api.start();
        await api.step('settings', 'GET', '/settings', { transform: settingsOnly });
        await api.step('get state', 'GET', '/flows/state');
        await api.step('stop', 'POST', '/flows/state', { body: { state: 'stop' } });
        await api.step('get state stopped', 'GET', '/flows/state');
        await api.step('stop again', 'POST', '/flows/state', { body: { state: 'stop' } });
        await api.step('flows while stopped', 'GET', '/flows', { headers: { 'Node-RED-API-Version': 'v2' }, transform: flowsRev });
        await api.step('deploy while stopped', 'POST', '/flows', {
            headers: { 'Node-RED-API-Version': 'v2', 'Node-RED-Deployment-Type': 'nodes' },
            body: { flows: FLOWS_2 }, transform: flowsRev,
        });
        await api.step('get state after deploy', 'GET', '/flows/state');
        await api.step('reload while stopped', 'POST', '/flows', {
            headers: { 'Node-RED-API-Version': 'v2', 'Node-RED-Deployment-Type': 'reload' }, transform: flowsRev,
        });
        await api.step('get state after reload', 'GET', '/flows/state');
        await api.step('invalid state', 'POST', '/flows/state', { body: { state: 'bad-state' } });
        await api.step('missing state', 'POST', '/flows/state', { body: {} });
        await api.step('start', 'POST', '/flows/state', { body: { state: 'start' } });
        await api.step('get state started', 'GET', '/flows/state');
        await api.step('start again', 'POST', '/flows/state', { body: { state: 'start' } });
        await api.step('stop before restart', 'POST', '/flows/state', { body: { state: 'stop' } });
        await api.restart();
        await api.startupStep('restart with stored stop');
        await api.step('get state after restart', 'GET', '/flows/state');
        await api.step('start after restart', 'POST', '/flows/state', { body: { state: 'start' } });
    }));
    fs.writeFileSync(out, JSON.stringify(phases, null, 1) + '\n');
    console.log(`wrote ${phases.length} phases to ${path.relative(root, out)}`);
})().catch(e => { console.error(e); process.exit(1); });
