#!/usr/bin/env node
// Analyses the flow corpus and the conformance cases and writes
//   conformance/corpus/analysis.json  (per flow: node types, variants, deferred features)
//   conformance/coverage-matrix.md    (per in-scope node: every editor variant with corpus/case counts and, if a
//                                      KMP conformance summary exists, the KMP result of those cases)
// Run from the repo root: node tools/corpus/analyse.js [conformance-summary.json]
// The summary defaults to conformance-tests/build/conformance-summary.json, written by
//   ./gradlew :conformance-tests:allTests   (or jvmTest / testDebugUnitTest / jsNodeTest)
// Flows are only parsed as JSON, never executed.
'use strict';
const fs = require('fs');
const path = require('path');
const { IN_SCOPE, DEFERRED, classify } = require('./nodetypes');

const CORPUS = 'conformance/corpus';
const CASES = 'conformance/cases';
const SUMMARY = process.argv[2] || 'conformance-tests/build/conformance-summary.json';
const ALLOWLIST = 'conformance/expected-failures.json';
// Worst first: a case's KMP result over all targets is its worst outcome.
const OUTCOMES = ['FAIL', 'UNEXPECTED_PASS', 'EXPECTED_FAILURE', 'SKIP', 'PASS'];
const OUTCOME_LABEL = { FAIL: 'fail', UNEXPECTED_PASS: 'xpass', EXPECTED_FAILURE: 'xfail', SKIP: 'skip', PASS: 'pass' };

// ---------------------------------------------------------------------------------------------
// Variant specification: for every in-scope node, the variants offered by the node's .html
// (defaults + editor options) in Node-RED 5.0.8. Keys are "dimension=value".
const TI_ALL = ['msg', 'flow', 'global', 'str', 'num', 'bool', 'json', 'bin', 'date', 'jsonata', 'env'];
const spec = {
    'inject': {
        repeat: ['none', 'interval', 'interval-time', 'time'],
        once: ['false', 'true'],
        'prop.p': ['payload', 'topic', 'other'],
        'prop.vt': ['flow', 'global', 'str', 'num', 'bool', 'json', 'bin', 'date', 'jsonata', 'env', 'msg'],
        'date.format': ['timestamp', 'iso', 'object'],
    },
    'debug': {
        output: ['payload', 'msg-property', 'complete', 'jsonata'],
        tosidebar: ['true', 'false'], console: ['false', 'true'], tostatus: ['false', 'true'],
        statusType: ['auto', 'msg', 'jsonata', 'counter'],
        active: ['true', 'false'],
    },
    'complete': { scope: ['target'], uncaught: ['false', 'true'] },
    'catch': { scope: ['all', 'target', 'group'], uncaught: ['false', 'true'] },
    'status': { scope: ['all', 'target', 'group'] },
    'link out': { mode: ['link', 'return'] },
    'link in': { present: ['yes'] },
    'link call': { linkType: ['static', 'dynamic'], timeout: ['default', 'custom'] },
    'comment': { present: ['yes'] },
    'junction': { present: ['yes'] },
    'group': { env: ['none', 'set'] },
    'global-config': { env: ['none', 'set'] },
    'switch': {
        propertyType: ['msg', 'flow', 'global', 'jsonata', 'env'],
        't': ['eq', 'neq', 'lt', 'lte', 'gt', 'gte', 'hask', 'btwn', 'cont', 'regex', 'true', 'false', 'null', 'nnull',
            'istype', 'empty', 'nempty', 'head', 'index', 'tail', 'jsonata_exp', 'else'],
        'vt(value)': ['msg', 'flow', 'global', 'str', 'num', 'jsonata', 'env', 'prev'],
        'vt(btwn)': ['msg', 'flow', 'global', 'str', 'num', 'jsonata', 'env', 'prev'],
        'vt(seq)': ['flow', 'global', 'num', 'jsonata', 'env'],
        'vt(istype)': ['string', 'number', 'boolean', 'array', 'buffer', 'object', 'json', 'undefined', 'null'],
        'regex.case': ['sensitive', 'insensitive'],
        checkall: ['true', 'false'],
        repair: ['false', 'true'],
    },
    'change': {
        't': ['set', 'change', 'delete', 'move'],
        pt: ['msg', 'flow', 'global'],
        'set.tot': TI_ALL,
        'set.dc': ['false', 'true'],
        'change.fromt': ['msg', 'flow', 'global', 'str', 're', 'num', 'bool', 'env'],
        'change.tot': ['msg', 'flow', 'global', 'str', 'num', 'bool', 'json', 'bin', 'env'],
        'move.tot': ['msg', 'flow', 'global'],
    },
    'range': { action: ['scale', 'clamp', 'roll', 'drop'], round: ['false', 'true'] },
    'template': {
        syntax: ['mustache', 'plain'], output: ['str', 'json', 'yaml'], fieldType: ['msg', 'flow', 'global'],
        format: ['handlebars', 'html', 'json', 'javascript', 'css', 'markdown', 'php', 'python', 'sql', 'yaml', 'text'],
    },
    'delay': {
        pauseType: ['delay', 'delayv', 'random', 'rate', 'burst', 'queue', 'timed'],
        timeoutUnits: ['milliseconds', 'seconds', 'minutes', 'hours', 'days'],
        'rate.drop': ['queue', 'drop', 'emit'],
        rateUnits: ['second', 'minute', 'hour', 'day'],
        allowrate: ['false', 'true'],
        'control': ['reset', 'flush', 'toFront'],
    },
    'trigger': {
        op1type: ['flow', 'global', 'str', 'num', 'bool', 'json', 'bin', 'date', 'env', 'pay', 'nul', 'val'],
        op2type: ['flow', 'global', 'str', 'num', 'bool', 'json', 'bin', 'date', 'env', 'pay', 'payl', 'nul', 'val'],
        mode: ['send-then-wait', 'wait-for-reset'],
        units: ['ms', 's', 'min', 'hr'],
        extend: ['false', 'true'], overrideDelay: ['false', 'true'],
        bytopic: ['all', 'topic'], outputs: ['1', '2'], reset: ['none', 'set'],
    },
    'rbe': {
        func: ['rbe', 'rbei', 'deadbandEq', 'deadband', 'narrowbandEq', 'narrowband'],
        inout: ['out', 'in'], septopics: ['true', 'false'], gap: ['absolute', 'percent'], start: ['none', 'set'],
    },
    'http request': {
        method: ['GET', 'POST', 'PUT', 'DELETE', 'HEAD', 'use'],
        ret: ['txt', 'bin', 'obj'],
        paytoqs: ['ignore', 'query', 'body'],
        authType: ['none', 'basic', 'digest', 'bearer'],
        url: ['static', 'mustache', 'from-msg'],
        persist: ['false', 'true'], senderr: ['false', 'true'], insecureHTTPParser: ['false', 'true'],
        headers: ['none', 'set'], tls: ['none', 'set'], proxy: ['none', 'set'],
    },
    'split': {
        spltType: ['str', 'bin', 'len'], arraySplt: ['1', '>1'], stream: ['false', 'true'],
        addname: ['none', 'set'], property: ['payload', 'other'],
    },
    'join': {
        mode: ['auto', 'custom', 'reduce'],
        build: ['string', 'buffer', 'array', 'object', 'merged'],
        propertyType: ['msg', 'full'],
        joinerType: ['str', 'bin'],
        trigger: ['count', 'timeout', 'complete-msg', 'useparts'],
        accumulate: ['false', 'true'],
        reduceInitType: TI_ALL.filter(t => t !== 'msg'),
    },
    'sort': {
        targetType: ['msg', 'seq'], msgKeyType: ['elem', 'jsonata'], seqKeyType: ['msg', 'jsonata'],
        order: ['ascending', 'descending'], as_num: ['false', 'true'],
    },
    'batch': {
        mode: ['count', 'interval', 'concat'], overlap: ['0', '>0'],
        allowEmptySequence: ['false', 'true'], honourParts: ['false', 'true'],
    },
    'unknown': { present: ['yes'] },
};

// ---------------------------------------------------------------------------------------------
// Variant extraction per node.
const b = v => String(v === true || v === 'true');
const has = v => (v === undefined || v === null || v === '' ? 'none' : 'set');

function injectProps(n) {
    if (Array.isArray(n.props)) {
        return n.props.map(p => ({
            p: p.p,
            vt: p.p === 'payload' ? (p.vt || n.payloadType || 'str') : (p.vt || 'str'),
            v: p.p === 'payload' ? (p.v !== undefined ? p.v : n.payload) : (p.p === 'topic' ? (p.v !== undefined ? p.v : n.topic) : p.v),
        }));
    }
    const out = [{ p: 'payload', vt: n.payloadType || 'date', v: n.payload }];
    if (n.topic) out.push({ p: 'topic', vt: 'str', v: n.topic });
    return out;
}

function variants(n) {
    const v = [];
    const add = (dim, val) => v.push(dim + '=' + val);
    switch (n.type) {
    case 'inject': {
        if (n.repeat && n.repeat !== '') add('repeat', 'interval');
        else if (n.crontab) {
            const parts = String(n.crontab).split(' '); // same rule as the editor (20-inject.html)
            add('repeat', !isNaN(parts[0]) && !isNaN(parts[1]) ? 'time' : 'interval-time');
        }
        else add('repeat', 'none');
        add('once', b(n.once));
        for (const p of injectProps(n)) {
            add('prop.p', p.p === 'payload' || p.p === 'topic' ? p.p : 'other');
            add('prop.vt', p.vt);
            if (p.vt === 'date') add('date.format', p.v === 'iso' || p.v === 'object' ? p.v : 'timestamp');
        }
        break;
    }
    case 'debug': {
        const c = n.complete;
        if (n.targetType === 'jsonata') add('output', 'jsonata');
        else if (c === 'true' || c === true || n.targetType === 'full') add('output', 'complete');
        else if (!c || c === 'false' || c === 'payload') add('output', 'payload');
        else add('output', 'msg-property');
        add('tosidebar', b(n.tosidebar !== false)); add('console', b(n.console)); add('tostatus', b(n.tostatus));
        if (n.tostatus) add('statusType', n.statusType || 'auto');
        add('active', b(n.active !== false));
        break;
    }
    case 'complete': case 'catch': case 'status':
        add('scope', n.scope === 'group' ? 'group' : (Array.isArray(n.scope) ? 'target' : 'all'));
        if (n.type !== 'status') add('uncaught', b(n.uncaught));
        break;
    case 'link out': add('mode', n.mode || 'link'); break;
    case 'link call':
        add('linkType', n.linkType || 'static');
        add('timeout', n.timeout && String(n.timeout) !== '30' ? 'custom' : 'default');
        break;
    case 'group': case 'global-config': add('env', Array.isArray(n.env) && n.env.length ? 'set' : 'none'); break;
    case 'link in': case 'comment': case 'junction': case 'unknown': add('present', 'yes'); break;
    case 'switch':
        add('propertyType', n.propertyType || 'msg');
        for (const r of n.rules || []) {
            add('t', r.t);
            if (['head', 'index', 'tail'].includes(r.t)) add('vt(seq)', r.vt || 'num');
            else if (r.t === 'istype') add('vt(istype)', r.v);
            else if (r.t === 'btwn') { add('vt(btwn)', r.vt || 'num'); add('vt(btwn)', r.v2t || 'num'); }
            else if (!['true', 'false', 'null', 'nnull', 'empty', 'nempty', 'else', 'jsonata_exp'].includes(r.t)) add('vt(value)', r.vt || 'str');
            if (r.t === 'regex') add('regex.case', r.case ? 'insensitive' : 'sensitive');
        }
        add('checkall', String(n.checkall === undefined ? 'true' : n.checkall));
        add('repair', b(n.repair));
        break;
    case 'change': {
        let rules = n.rules;
        if (!rules) { // pre-0.14 format
            rules = [{ t: n.action === 'replace' ? 'set' : n.action, p: n.property, pt: 'msg', to: n.to, tot: 'str', fromt: n.reg ? 're' : 'str' }];
        }
        for (const r of rules) {
            add('t', r.t); add('pt', r.pt || 'msg');
            if (r.t === 'set') { add('set.tot', r.tot || 'str'); if (r.tot === 'msg' || !r.tot) add('set.dc', b(r.dc)); }
            if (r.t === 'change') { add('change.fromt', r.fromt || 'str'); add('change.tot', r.tot || 'str'); }
            if (r.t === 'move') add('move.tot', r.tot || 'msg');
        }
        break;
    }
    case 'range': add('action', n.action || 'scale'); add('round', b(n.round)); break;
    case 'template':
        add('syntax', n.syntax || 'mustache'); add('output', n.output || 'str');
        add('fieldType', n.fieldType || 'msg'); add('format', n.format || 'handlebars');
        break;
    case 'delay': {
        const pt = n.pauseType || 'delay';
        add('pauseType', pt);
        if (['delay', 'delayv'].includes(pt)) add('timeoutUnits', n.timeoutUnits || 'seconds');
        if (pt === 'random') add('timeoutUnits', n.randomUnits || 'seconds');
        if (['rate', 'burst', 'queue', 'timed'].includes(pt)) {
            add('rateUnits', n.rateUnits || 'second');
            if (pt === 'rate') add('rate.drop', n.outputs == 2 ? 'emit' : (n.drop ? 'drop' : 'queue'));
            add('allowrate', b(n.allowrate));
        }
        break;
    }
    case 'trigger': {
        add('op1type', n.op1type || 'val'); add('op2type', n.op2type || 'val');
        add('mode', n.duration === '0' || n.duration === 0 ? 'wait-for-reset' : 'send-then-wait');
        add('units', n.units || 'ms'); add('extend', b(n.extend)); add('overrideDelay', b(n.overrideDelay));
        add('bytopic', n.bytopic || 'all'); add('outputs', String(n.outputs || 1)); add('reset', has(n.reset));
        break;
    }
    case 'rbe':
        add('func', n.func || 'rbe'); add('inout', n.inout || 'out'); add('septopics', b(n.septopics !== false));
        if (/^(deadband|narrowband)/.test(n.func || '')) add('gap', /%$/.test(String(n.gap || '')) ? 'percent' : 'absolute');
        if (/^narrowband/.test(n.func || '')) add('start', has(n.start));
        break;
    case 'http request':
        add('method', n.method || 'GET'); add('ret', n.ret || 'txt');
        add('paytoqs', n.paytoqs === true || n.paytoqs === 'query' ? 'query' : (n.paytoqs === 'body' ? 'body' : 'ignore'));
        add('authType', n.authType || 'none');
        add('url', !n.url ? 'from-msg' : (/\{\{/.test(n.url) ? 'mustache' : 'static'));
        add('persist', b(n.persist)); add('senderr', b(n.senderr)); add('insecureHTTPParser', b(n.insecureHTTPParser));
        add('headers', Array.isArray(n.headers) && n.headers.length ? 'set' : 'none');
        add('tls', has(n.tls)); add('proxy', has(n.proxy));
        break;
    case 'split':
        add('spltType', n.spltType || 'str'); add('arraySplt', Number(n.arraySplt || 1) > 1 ? '>1' : '1');
        add('stream', b(n.stream)); add('addname', has(n.addname));
        add('property', !n.property || n.property === 'payload' ? 'payload' : 'other');
        break;
    case 'join': {
        const mode = n.mode || 'auto';
        add('mode', mode);
        if (mode === 'custom') {
            add('build', n.build || 'object'); add('propertyType', n.propertyType || 'msg');
            if (n.build === 'string' || n.build === 'buffer') add('joinerType', n.joinerType || 'str');
            if (n.count) add('trigger', 'count');
            if (n.timeout) add('trigger', 'timeout');
            if (n.useparts) add('trigger', 'useparts');
            add('trigger', 'complete-msg');
            if (n.build === 'object' || n.build === 'merged') add('accumulate', b(n.accumulate));
        }
        if (mode === 'reduce') add('reduceInitType', n.reduceInitType || 'num');
        break;
    }
    case 'sort':
        add('targetType', n.targetType || 'msg');
        if ((n.targetType || 'msg') === 'msg') add('msgKeyType', n.msgKeyType || 'elem');
        else add('seqKeyType', n.seqKeyType || 'msg');
        add('order', n.order || 'ascending'); add('as_num', b(n.as_num));
        break;
    case 'batch':
        add('mode', n.mode || 'count');
        if ((n.mode || 'count') === 'count') add('overlap', Number(n.overlap || 0) > 0 ? '>0' : '0');
        if (n.mode === 'interval') add('allowEmptySequence', b(n.allowEmptySequence));
        if (n.mode === 'concat') add('honourParts', b(n.honourParts));
        break;
    }
    return v;
}

// Messages sent in case steps can exercise runtime-only variants (e.g. delay control messages).
function stepVariants(c) {
    const out = [];
    const byId = new Map((c.flow || []).map(n => [n.id, n]));
    for (const s of c.steps || []) {
        const n = s.receive && byId.get(s.receive);
        if (!n || !s.msg) continue;
        if (n.type === 'delay') {
            for (const k of ['reset', 'flush', 'toFront']) if (k in s.msg) out.push({ type: 'delay', v: 'control=' + k });
        }
    }
    return out;
}

// Generic typed-input usage: (node type, field) -> type. Field names ending in "Type"/"type" or vt/v2t/pt/tot/fromt.
function typedInputs(n) {
    const out = [];
    const visit = (obj, prefix) => {
        if (!obj || typeof obj !== 'object') return;
        for (const [k, val] of Object.entries(obj)) {
            if (Array.isArray(val)) val.forEach(x => visit(x, prefix + k + '[].'));
            else if (val && typeof val === 'object') continue;
            else if (typeof val === 'string' && val && (/(Type|type)$/.test(k) || ['vt', 'v2t', 'pt', 'tot', 'fromt'].includes(k))
                && k !== 'type' && !['contentType', 'msgKeyType', 'arraySpltType'].includes(k)) {
                out.push(prefix + k + '=' + val);
            }
        }
    };
    visit(n, '');
    return out;
}

// Deferred features needed by a flow.
function deferredFeatures(flow) {
    const f = new Set();
    for (const n of flow) {
        if (DEFERRED[n.type]) f.add(DEFERRED[n.type]);
        if (classify(n.type) === 'contrib') f.add('contrib');
        const s = JSON.stringify(n);
        if (/"(?:[A-Za-z0-9]*[Tt]ype|vt|v2t|tot|fromt|pt|t|statusType|targetType)":"(?:jsonata|jsonata_exp)"/.test(s)) f.add('jsonata');
        if (n.type === 'join' && n.mode === 'reduce') f.add('jsonata');
    }
    return [...f].sort();
}

// ---------------------------------------------------------------------------------------------
function listJson(dir, suffix) {
    if (!fs.existsSync(dir)) return [];
    return fs.readdirSync(dir, { recursive: true }).filter(f => f.endsWith(suffix) && !f.endsWith('sources.json'))
        .sort().map(f => path.join(dir, f));
}

function nodesOf(flow) { return Array.isArray(flow) ? flow.filter(n => n && typeof n.type === 'string') : []; }

function analyse() {
    const corpusFiles = listJson(CORPUS, '.json').filter(f => !f.endsWith('analysis.json'));
    const caseFiles = listJson(CASES, '.case.json');
    const perFlow = [];
    const corpusNodes = {}; const corpusFlows = {}; const caseCount = {}; const caseNodes = {};
    const tiCorpus = {}; const tiCases = {}; const casesByVariant = {};
    const inc = (o, k, by = 1) => { o[k] = (o[k] || 0) + by; };
    const deferredByFeature = {};
    for (const file of corpusFiles) {
        const flow = nodesOf(JSON.parse(fs.readFileSync(file, 'utf8')));
        const rel = path.relative(CORPUS, file);
        const types = {}; const vars = new Set();
        for (const n of flow) {
            inc(types, n.type);
            if (IN_SCOPE.has(n.type)) {
                for (const x of variants(n)) { inc(corpusNodes, n.type + '|' + x); vars.add(n.type + '|' + x); }
                for (const t of typedInputs(n)) inc(tiCorpus, n.type + '|' + t);
            }
        }
        vars.forEach(k => inc(corpusFlows, k));
        const deferred = deferredFeatures(flow);
        deferred.forEach(d => (deferredByFeature[d] = deferredByFeature[d] || []).push(rel));
        perFlow.push({ flow: rel, types, variants: [...vars].sort(), deferred,
            subflows: flow.filter(n => n.type === 'subflow').length,
            envOnTabsOrSubflows: flow.some(n => (n.type === 'tab' || n.type === 'subflow') && Array.isArray(n.env) && n.env.length > 0) });
    }
    for (const file of caseFiles) {
        const c = JSON.parse(fs.readFileSync(file, 'utf8'));
        const vars = new Set();
        for (const n of nodesOf(c.flow)) {
            if (!IN_SCOPE.has(n.type)) continue;
            for (const x of variants(n)) { vars.add(n.type + '|' + x); inc(caseNodes, n.type + '|' + x); }
            for (const t of typedInputs(n)) inc(tiCases, n.type + '|' + t);
        }
        for (const s of stepVariants(c)) vars.add(s.type + '|' + s.v);
        const key = path.relative(CASES, file).split(path.sep).join('/').replace(/\.case\.json$/, '');
        vars.forEach(k => { inc(caseCount, k); (casesByVariant[k] = casesByVariant[k] || []).push(key); });
    }
    return { corpusFiles, caseFiles, perFlow, corpusNodes, corpusFlows, caseCount, casesByVariant, tiCorpus, tiCases,
        deferredByFeature, kmp: kmpResults() };
}

// KMP results per case (worst outcome over all targets) from the aggregate conformance run, or null.
function kmpResults() {
    if (!fs.existsSync(SUMMARY)) return null;
    const summary = JSON.parse(fs.readFileSync(SUMMARY, 'utf8'));
    const byCase = {}; const details = {};
    for (const [target, run] of Object.entries(summary)) {
        for (const c of run.cases) {
            const prev = byCase[c.case];
            if (!prev || OUTCOMES.indexOf(c.outcome) < OUTCOMES.indexOf(prev)) byCase[c.case] = c.outcome;
            if (c.outcome !== 'PASS') (details[c.case] = details[c.case] || []).push({ target, outcome: c.outcome, detail: c.detail });
        }
    }
    return { targets: Object.keys(summary), totals: Object.fromEntries(Object.entries(summary).map(([t, r]) => [t, r.totals])), byCase, details };
}

// "3/4 pass, 1 xfail" for the cases of one variant.
function kmpCell(kmp, cases) {
    if (!kmp) return 'n/a';
    if (!cases || !cases.length) return '—';
    const counts = {};
    cases.forEach(c => { const o = kmp.byCase[c] || 'NOT RUN'; counts[o] = (counts[o] || 0) + 1; });
    const parts = [`${counts.PASS || 0}/${cases.length} pass`];
    for (const o of OUTCOMES.filter(o => o !== 'PASS')) if (counts[o]) parts.push(`${counts[o]} ${OUTCOME_LABEL[o]}`);
    if (counts['NOT RUN']) parts.push(`${counts['NOT RUN']} not run`);
    return parts.join(', ');
}

function render(a) {
    const lines = [];
    const p = s => lines.push(s);
    const deferredFlows = a.perFlow.filter(f => f.deferred.length);
    p('# Coverage matrix (generated)');
    p('');
    p('Generated by `node tools/corpus/analyse.js` — do not edit by hand.');
    p('');
    p(`- Corpus: ${a.corpusFiles.length} flows (\`conformance/corpus\`, see \`SOURCES.md\`); ` +
        `${a.perFlow.length - deferredFlows.length} use only in-scope nodes/features, ${deferredFlows.length} need deferred features.`);
    p(`- Cases: ${a.caseFiles.length} \`*.case.json\` under \`conformance/cases\`.`);
    p('- Columns: *flows* = corpus flows containing the variant, *nodes* = corpus node instances, *cases* = case files exercising it, ' +
        '*KMP result* = outcome of those cases in the aggregate KMP run (`:conformance-tests`, worst outcome over all targets; ' +
        '`xfail` = allowlisted in `conformance/expected-failures.json`).');
    p(a.kmp ? `- KMP result from \`${SUMMARY}\` (targets: ${a.kmp.targets.join(', ')}).` : `- KMP result: n/a (no \`${SUMMARY}\`; run \`./gradlew :conformance-tests:allTests\` first).`);
    p('- Status: `ok` = has a case; `GAP` = no case; `GAP (deferred)` = needs JSONata or another deferred feature, so no case is expected yet.');
    p('');
    let total = 0; let covered = 0; let deferredGaps = 0; const gaps = [];
    p('## Summary');
    p('');
    const summaryAt = lines.length;
    for (const [type, dims] of Object.entries(spec)) {
        p(`## ${type}`);
        p('');
        p('| dimension | variant | flows | nodes | cases | status | KMP result |');
        p('|---|---|---:|---:|---:|---|---|');
        const seen = new Set();
        for (const [dim, vals] of Object.entries(dims)) {
            const extra = Object.keys(a.corpusNodes).concat(Object.keys(a.caseCount))
                .filter(k => k.startsWith(type + '|' + dim + '=')).map(k => k.slice((type + '|' + dim + '=').length))
                .filter(x => !vals.includes(x));
            for (const val of [...vals, ...new Set(extra)]) {
                const k = type + '|' + dim + '=' + val;
                if (seen.has(k)) continue;
                seen.add(k);
                const cases = a.caseCount[k] || 0;
                const isDeferred = val === 'jsonata' || val === 'jsonata_exp' || (type === 'join' && (dim === 'reduceInitType' || val === 'reduce'));
                const isExtra = !vals.includes(val);
                let status = cases ? 'ok' : (isDeferred ? 'GAP (deferred)' : 'GAP');
                if (isExtra) status += ' (not an editor option)';
                total++;
                if (cases) covered++; else if (isDeferred) deferredGaps++; else gaps.push(`${type}: ${dim}=${val}`);
                p(`| ${dim} | \`${val}\` | ${a.corpusFlows[k] || 0} | ${a.corpusNodes[k] || 0} | ${cases} | ${status} | ${kmpCell(a.kmp, a.casesByVariant[k])} |`);
            }
        }
        p('');
    }
    // Typed-input usage table.
    p('## Typed-input types used (all in-scope nodes)');
    p('');
    p('Counts of `<field>=<type>` per node type (fields named `*Type`, `vt`, `v2t`, `pt`, `tot`, `fromt`).');
    p('');
    p('| node | field=type | corpus nodes | case nodes |');
    p('|---|---|---:|---:|');
    const tiKeys = [...new Set([...Object.keys(a.tiCorpus), ...Object.keys(a.tiCases)])].sort();
    for (const k of tiKeys) {
        const [type, ti] = k.split('|');
        p(`| ${type} | \`${ti}\` | ${a.tiCorpus[k] || 0} | ${a.tiCases[k] || 0} |`);
    }
    p('');
    p('## Flows needing deferred features');
    p('');
    p('Not converted into cases. A flow can need several features.');
    p('');
    p('| feature | flows |');
    p('|---|---:|');
    for (const [feat, flows] of Object.entries(a.deferredByFeature).sort()) p(`| ${feat} | ${flows.length} |`);
    p('');
    for (const [feat, flows] of Object.entries(a.deferredByFeature).sort()) {
        p(`<details><summary>${feat} (${flows.length})</summary>`);
        p('');
        flows.forEach(f => p(`- \`${f}\``));
        p('');
        p('</details>');
        p('');
    }
    p('## Flows using only in-scope features');
    p('');
    a.perFlow.filter(f => !f.deferred.length).forEach(f => p(`- \`${f.flow}\` (${Object.keys(f.types).filter(t => t !== 'tab').join(', ')})`));
    p('');
    const notes = [
        '',
        'Notes:',
        '',
        '- `http request` cases need the local server `tools/corpus/http-test-server.js` (127.0.0.1:18321) running while goldens are generated (case field `requires`); `:conformance-tests` starts it itself on free ports (http + https with the test-only CA) and SKIPs these cases if it cannot.',
        '- `http request` tls/proxy: not feasible yet — `tools/reference/golden.js` does not load the `tls-config` / `http proxy` config nodes (network/05-tls.js, 06-httpproxy.js) and there is no local TLS/proxy server.',
        '- `debug` sidebar/console output is not captured by the harness; debug variants are only observable through `tostatus` + a `status` node.',
        '- Sequence messages carry random `parts.id` values; comparisons must treat them up to consistent renaming.',
        '- Error texts from JSON.parse / mustache / js-yaml / got are engine-specific (e.g. "Expected property name or \'}\' in JSON at position 1").',
        '- node-red-node-test-helper cannot load two `catch`, `status` or `complete` nodes in one case ("already registered"), so those cases contain one each.',
    ];
    const kmp = [];
    if (a.kmp) {
        const allow = fs.existsSync(ALLOWLIST) ? JSON.parse(fs.readFileSync(ALLOWLIST, 'utf8')) : {};
        kmp.push('KMP aggregate conformance run (`:conformance-tests`):', '');
        kmp.push('| target | ' + OUTCOMES.slice().reverse().map(o => OUTCOME_LABEL[o]).join(' | ') + ' |');
        kmp.push('|---|' + OUTCOMES.map(() => '---:').join('|') + '|');
        for (const [t, tot] of Object.entries(a.kmp.totals)) kmp.push(`| ${t} | ` + OUTCOMES.slice().reverse().map(o => tot[o] || 0).join(' | ') + ' |');
        kmp.push('');
        const notPassing = Object.entries(a.kmp.details).sort();
        if (notPassing.length) {
            kmp.push('Cases not passing on every target:', '');
            for (const [c, ds] of notPassing) {
                const outcomes = ds.map(d => `${d.target}: ${OUTCOME_LABEL[d.outcome]}`).join(', ');
                const why = allow[c] ? allow[c].reason : (ds[0].detail || '').split('\n')[0].slice(0, 200);
                kmp.push(`- \`${c}\` (${outcomes}) — ${why}`);
            }
            kmp.push('');
        }
    }
    const summary = [
        `- Variants listed: ${total}; with at least one case: ${covered}; gaps needing deferred features: ${deferredGaps}; other gaps: ${gaps.length}.`,
        '',
        ...kmp,
        gaps.length ? 'Open gaps (no case yet):' : 'No open gaps outside deferred features.',
        '',
        ...gaps.map(g => `- ${g}`),
        ...notes,
        '',
    ];
    lines.splice(summaryAt, 0, ...summary);
    return lines.join('\n');
}

const a = analyse();
fs.writeFileSync(path.join(CORPUS, 'analysis.json'), JSON.stringify(a.perFlow, null, 1) + '\n');
fs.writeFileSync('conformance/coverage-matrix.md', render(a));
console.log(`${a.corpusFiles.length} flows, ${a.caseFiles.length} cases -> conformance/coverage-matrix.md`);
