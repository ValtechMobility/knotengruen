#!/usr/bin/env node
// Hand-made conformance cases for coverage-matrix gaps (variants the corpus does not exercise).
// Writes conformance/cases/corpus/gaps/<node>/<name>.case.json. Run from the repo root:
//   node tools/corpus/gap-cases.js
// Every node gets z (tab "t1") and x/y, so nodes are real flow nodes (the runtime treats nodes
// without x/y as config nodes; subflow instances then do not start).
// Time-dependent values (dates, random delays) are normalised inside the flow so goldens are stable.
'use strict';
const fs = require('fs');
const path = require('path');

const OUT = 'conformance/cases/corpus/gaps';
const HTTP = 'http://127.0.0.1:18321';
const cases = [];

function flowOf(nodes, opts = {}) {
    const tabs = opts.tabs || [{ id: 't1', type: 'tab', label: 'Flow 1', env: opts.tabEnv || [] }];
    const flow = [...tabs];
    nodes.forEach((n, i) => {
        const node = Object.assign({ z: 't1', x: 200 + 10 * i, y: 40 + 40 * i }, n);
        if (['global-config', 'tab', 'subflow'].includes(node.type)) { delete node.z; delete node.x; delete node.y; }
        if (!('wires' in node) && !['group', 'global-config', 'subflow'].includes(node.type)) node.wires = [];
        flow.push(node);
    });
    return flow;
}

function mk(dir, name, title, nodes, steps, opts = {}) {
    const flow = flowOf(nodes, opts);
    const c = { name: `gap: ${dir}: ${title}`, flow, steps };
    for (const k of ['expectCount', 'timeoutMs', 'requires', 'note', 'settings', 'captureDebug', 'now', 'nowAdvances', 'timeZone']) {
        if (opts[k] !== undefined) c[k] = opts[k];
    }
    if (!c.timeoutMs) c.timeoutMs = 500;
    cases.push({ file: path.join(OUT, dir, name + '.case.json'), c });
}
const H = (id, extra = {}) => Object.assign({ id, type: 'helper' }, extra);
const R = (id, msg) => ({ receive: id, msg });
const W = ms => ({ waitMs: ms });
// Wait until n messages were captured in total (orders independent async outputs such as http requests,
// which a wall-clock gap cannot do under load)
const A = n => ({ awaitCount: n });
// change node that replaces msg.payload by a constant (used to normalise time-dependent values)
const SET = (id, value, wires) => ({ id, type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: value, tot: 'str' }], wires: [wires] });

// ------------------------------------------------------------------ inject
mk('inject', 'repeat-interval', 'repeat every 0.2 s emits periodically', [
    { id: 'in', type: 'inject', props: [{ p: 'payload' }], payload: 'tick', payloadType: 'str', repeat: '0.2', crontab: '', once: false, wires: [['h1']] },
    H('h1')], [], { expectCount: 2, timeoutMs: 1000 });
mk('inject', 'once', 'once=true fires after onceDelay without input', [
    { id: 'in', type: 'inject', props: [{ p: 'payload' }, { p: 'topic', vt: 'str' }], payload: '42', payloadType: 'num', topic: 't', repeat: '', crontab: '', once: true, onceDelay: 0.1, wires: [['h1']] },
    H('h1')], [], { expectCount: 1, timeoutMs: 1000 });
mk('inject', 'crontab-time', 'crontab at a fixed time; triggered manually', [
    { id: 'in', type: 'inject', props: [{ p: 'payload' }], payload: 'cron', payloadType: 'str', repeat: '', crontab: '00 12 * * 1', once: false, wires: [['h1']] },
    H('h1')], [R('in', {})], { expectCount: 1 });
mk('inject', 'crontab-interval-time', 'crontab interval between times; triggered manually', [
    { id: 'in', type: 'inject', props: [{ p: 'payload' }], payload: 'cron', payloadType: 'str', repeat: '', crontab: '*/5 3-4 * * 1,2', once: false, wires: [['h1']] },
    H('h1')], [R('in', {})], { expectCount: 1 });
mk('inject', 'props-typed', 'props of type num/bool/json/bin/env/msg and a custom property', [
    { id: 'in', type: 'inject', props: [
        { p: 'payload', v: '[1,2,255]', vt: 'bin' }, { p: 'topic', v: 'tp', vt: 'str' }, { p: 'n', v: '1.5', vt: 'num' },
        { p: 'b', v: 'true', vt: 'bool' }, { p: 'j', v: '{"a":[1,{"b":null}]}', vt: 'json' }, { p: 'e', v: 'MY_ENV', vt: 'env' },
        { p: 'copy', v: 'incoming', vt: 'msg' }, { p: 'deep.path', v: 'x', vt: 'str' }],
    repeat: '', crontab: '', once: false, wires: [['h1']] },
    H('h1')], [R('in', { incoming: { k: 'v' } }), R('in', {})], { expectCount: 2, tabEnv: [{ name: 'MY_ENV', value: 'from-tab', type: 'str' }] });
mk('inject', 'props-context', 'props of type flow and global', [
    { id: 'set', type: 'change', rules: [{ t: 'set', p: 'f', pt: 'flow', to: 'fv', tot: 'str' }, { t: 'set', p: 'g', pt: 'global', to: '7', tot: 'num' }], wires: [['in']] },
    { id: 'in', type: 'inject', props: [{ p: 'payload', v: 'f', vt: 'flow' }, { p: 'g', v: 'g', vt: 'global' }, { p: 'missing', v: 'nope', vt: 'flow' }], repeat: '', crontab: '', once: false, wires: [['h1']] },
    H('h1')], [R('set', {})], { expectCount: 1 });
mk('inject', 'props-date', 'date timestamp/iso/object payloads (normalised by type checks)', [
    { id: 'ts', type: 'inject', props: [{ p: 'payload', v: '', vt: 'date' }, { p: 'topic', v: 'timestamp', vt: 'str' }], repeat: '', crontab: '', once: false, wires: [['sw']] },
    { id: 'iso', type: 'inject', props: [{ p: 'payload', v: 'iso', vt: 'date' }, { p: 'topic', v: 'iso', vt: 'str' }], repeat: '', crontab: '', once: false, wires: [['sw']] },
    { id: 'obj', type: 'inject', props: [{ p: 'payload', v: 'object', vt: 'date' }, { p: 'topic', v: 'object', vt: 'str' }], repeat: '', crontab: '', once: false, wires: [['sw']] },
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'false', outputs: 3,
        rules: [{ t: 'istype', v: 'number', vt: 'number' }, { t: 'regex', v: '^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d\\.\\d{3}Z$', vt: 'str', case: false }, { t: 'istype', v: 'object', vt: 'object' }],
        wires: [['n1'], ['n2'], ['n3']] },
    SET('n1', 'number', ['h1']), SET('n2', 'iso-string', ['h1']), SET('n3', 'object', ['h1']), H('h1')],
[R('ts', {}), R('iso', {}), R('obj', {})], { expectCount: 3 });
mk('inject', 'legacy-payload-type', 'pre-1.1 inject without props (payloadType/topic fields)', [
    { id: 'in', type: 'inject', topic: 'legacy', payload: '{"x":1}', payloadType: 'json', repeat: '', crontab: '', once: false, wires: [['h1']] },
    { id: 'in2', type: 'inject', topic: 'none', payload: '', payloadType: 'none', repeat: '', crontab: '', once: false, wires: [['h1']] },
    H('h1')], [R('in', {}), R('in2', {})], { expectCount: 2 });

// ------------------------------------------------------------------ switch
mk('switch', 'value-rules', 'neq/lte/gte/hask/null/nnull/empty/nempty with checkall', [
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', repair: false, outputs: 8,
        rules: [{ t: 'neq', v: '5', vt: 'num' }, { t: 'lte', v: '5', vt: 'num' }, { t: 'gte', v: '5', vt: 'num' }, { t: 'hask', v: 'k', vt: 'str' },
            { t: 'null' }, { t: 'nnull' }, { t: 'empty' }, { t: 'nempty' }],
        wires: [['h1'], ['h2'], ['h3'], ['h4'], ['h5'], ['h6'], ['h7'], ['h8']] },
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5'), H('h6'), H('h7'), H('h8')],
[R('sw', { payload: 5 }), R('sw', { payload: 7 }), R('sw', { payload: '5' }), R('sw', { payload: { k: 1 } }), R('sw', { payload: null }),
    R('sw', {}), R('sw', { payload: '' }), R('sw', { payload: [] }), R('sw', { payload: {} }), R('sw', { payload: [0] })]);
mk('switch', 'btwn', 'between with num/str/msg/flow/global/env/prev bounds', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'lo', pt: 'flow', to: '1', tot: 'num' }, { t: 'set', p: 'hi', pt: 'global', to: '9', tot: 'num' }], wires: [[]] },
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', outputs: 4,
        rules: [{ t: 'btwn', v: '1', vt: 'num', v2: '3', v2t: 'num' }, { t: 'btwn', v: 'a', vt: 'str', v2: 'c', v2t: 'str' },
            { t: 'btwn', v: 'lo', vt: 'flow', v2: 'hi', v2t: 'global' }, { t: 'btwn', v: 'min', vt: 'msg', v2: 'MAXV', v2t: 'env' }],
        wires: [['h1'], ['h2'], ['h3'], ['h4']] },
    { id: 'sw2', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', outputs: 1,
        rules: [{ t: 'btwn', v: '', vt: 'prev', v2: '100', v2t: 'num' }], wires: [['h5']] },
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5')],
[R('ctx', {}), W(20), R('sw', { payload: 2, min: 0 }), R('sw', { payload: 'b', min: 'a' }), R('sw', { payload: 3, min: 5 }), R('sw', { payload: 10, min: 10 }),
    R('sw2', { payload: 5 }), R('sw2', { payload: 7 }), R('sw2', { payload: 6 })], { tabEnv: [{ name: 'MAXV', value: '20', type: 'num' }] });
mk('switch', 'value-types', 'rule value types msg/flow/global/env/prev', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'want', pt: 'flow', to: 'a', tot: 'str' }, { t: 'set', p: 'want', pt: 'global', to: 'b', tot: 'str' }], wires: [[]] },
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', outputs: 5,
        rules: [{ t: 'eq', v: 'other', vt: 'msg' }, { t: 'eq', v: 'want', vt: 'flow' }, { t: 'eq', v: 'want', vt: 'global' }, { t: 'eq', v: 'WANT', vt: 'env' }, { t: 'eq', v: '', vt: 'prev' }],
        wires: [['h1'], ['h2'], ['h3'], ['h4'], ['h5']] },
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5')],
[R('ctx', {}), W(20), R('sw', { payload: 'x', other: 'x' }), R('sw', { payload: 'a' }), R('sw', { payload: 'b' }), R('sw', { payload: 'c' }), R('sw', { payload: 'c' })],
{ tabEnv: [{ name: 'WANT', value: 'c', type: 'str' }] });
mk('switch', 'property-types', 'switch on global and env properties', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'mode', pt: 'global', to: 'on', tot: 'str' }], wires: [[]] },
    { id: 'sg', type: 'switch', property: 'mode', propertyType: 'global', checkall: 'true', outputs: 2, rules: [{ t: 'eq', v: 'on', vt: 'str' }, { t: 'else' }], wires: [['h1'], ['h2']] },
    { id: 'se', type: 'switch', property: 'STAGE', propertyType: 'env', checkall: 'true', outputs: 2, rules: [{ t: 'eq', v: 'prod', vt: 'str' }, { t: 'else' }], wires: [['h3'], ['h4']] },
    H('h1'), H('h2'), H('h3'), H('h4')],
[R('sg', { payload: 1 }), R('ctx', {}), W(20), R('sg', { payload: 2 }), R('se', { payload: 3 })], { tabEnv: [{ name: 'STAGE', value: 'prod', type: 'str' }] });
mk('switch', 'regex-case', 'regex rule case-sensitive and case-insensitive', [
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', outputs: 2,
        rules: [{ t: 'regex', v: '^abc', vt: 'str', case: false }, { t: 'regex', v: '^abc', vt: 'str', case: true }], wires: [['h1'], ['h2']] },
    H('h1'), H('h2')], [R('sw', { payload: 'abcdef' }), R('sw', { payload: 'ABCdef' }), R('sw', { payload: 'xabc' })]);
mk('switch', 'istype', 'istype boolean/array/buffer/object/json/undefined/null/string/number', [
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'false', outputs: 9,
        rules: ['boolean', 'array', 'buffer', 'object', 'json', 'undefined', 'null', 'string', 'number'].map(t => ({ t: 'istype', v: t, vt: t })),
        wires: [['h1'], ['h2'], ['h3'], ['h4'], ['h5'], ['h6'], ['h7'], ['h8'], ['h9']] },
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5'), H('h6'), H('h7'), H('h8'), H('h9')],
[R('sw', { payload: true }), R('sw', { payload: [1] }), R('sw', { payload: { type: 'Buffer', data: [1, 2] } }), R('sw', { payload: { a: 1 } }),
    R('sw', { payload: '{"a":1}' }), R('sw', {}), R('sw', { payload: null }), R('sw', { payload: 'plain' }), R('sw', { payload: 3 })],
{ note: 'the buffer step sends {type:"Buffer",data:[..]}: with the test helper this stays a plain object (no Buffer revival)' });
mk('switch', 'sequence-rules', 'head/index/tail with num/flow/global/env values on a split sequence', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'n', pt: 'flow', to: '2', tot: 'num' }, { t: 'set', p: 'n', pt: 'global', to: '1', tot: 'num' }], wires: [[]] },
    { id: 'sp', type: 'split', splt: '\\n', spltType: 'str', arraySplt: 1, arraySpltType: 'len', stream: false, addname: '', property: 'payload', wires: [['sw']] },
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', repair: false, outputs: 5,
        rules: [{ t: 'head', v: '2', vt: 'num' }, { t: 'index', v: 'n', vt: 'flow', v2: '3', v2t: 'num' }, { t: 'tail', v: 'n', vt: 'global' },
            { t: 'head', v: 'HEADN', vt: 'env' }, { t: 'index', v: '0', vt: 'num', v2: '0', v2t: 'num' }],
        wires: [['h1'], ['h2'], ['h3'], ['h4'], ['h5']] },
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5')],
[R('ctx', {}), W(20), R('sp', { payload: ['a', 'b', 'c', 'd', 'e'] })], { tabEnv: [{ name: 'HEADN', value: '1', type: 'num' }], timeoutMs: 600 });

// ------------------------------------------------------------------ change
mk('change', 'set-types', 'set from flow/global/num/bin/date and deep-copy msg', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'fk', pt: 'flow', to: 'fval', tot: 'str' }, { t: 'set', p: 'gk', pt: 'global', to: '{"g":[1]}', tot: 'json' }], wires: [[]] },
    { id: 'ch', type: 'change', rules: [
        { t: 'set', p: 'f', pt: 'msg', to: 'fk', tot: 'flow' }, { t: 'set', p: 'g', pt: 'msg', to: 'gk', tot: 'global' },
        { t: 'set', p: 'n', pt: 'msg', to: '-2.5e3', tot: 'num' }, { t: 'set', p: 'buf', pt: 'msg', to: '[104,105]', tot: 'bin' },
        { t: 'set', p: 'clone', pt: 'msg', to: 'src', tot: 'msg', dc: true }, { t: 'set', p: 'ref', pt: 'msg', to: 'src', tot: 'msg' },
        { t: 'set', p: 'src.changed', pt: 'msg', to: 'true', tot: 'bool' }, { t: 'set', p: 'when', pt: 'msg', to: '', tot: 'date' }],
    wires: [['sw']] },
    { id: 'sw', type: 'switch', property: 'when', propertyType: 'msg', checkall: 'true', outputs: 1, rules: [{ t: 'istype', v: 'number', vt: 'number' }], wires: [['norm']] },
    { id: 'norm', type: 'change', rules: [{ t: 'set', p: 'when', pt: 'msg', to: 'was-a-number', tot: 'str' }], wires: [['h1']] },
    H('h1')], [R('ctx', {}), W(20), R('ch', { payload: 1, src: { deep: { v: 1 } } })], { expectCount: 1 });
mk('change', 'change-from-types', 'change with from types msg/flow/global/num/bool/env', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'from', pt: 'flow', to: 'cat', tot: 'str' }, { t: 'set', p: 'from', pt: 'global', to: 'dog', tot: 'str' }], wires: [[]] },
    { id: 'ch', type: 'change', rules: [
        { t: 'change', p: 'payload', pt: 'msg', from: 'needle', fromt: 'msg', to: 'X', tot: 'str' },
        { t: 'change', p: 'payload', pt: 'msg', from: 'from', fromt: 'flow', to: 'C', tot: 'str' },
        { t: 'change', p: 'payload', pt: 'msg', from: 'from', fromt: 'global', to: 'D', tot: 'str' },
        { t: 'change', p: 'payload', pt: 'msg', from: 'FROMV', fromt: 'env', to: 'E', tot: 'str' },
        { t: 'change', p: 'num', pt: 'msg', from: '5', fromt: 'num', to: '6', tot: 'num' },
        { t: 'change', p: 'flag', pt: 'msg', from: 'true', fromt: 'bool', to: 'false', tot: 'bool' }], wires: [['h1']] },
    H('h1')], [R('ctx', {}), W(20), R('ch', { payload: 'needle cat dog emu', needle: 'needle', num: 5, flag: true }), R('ch', { payload: 'nothing', needle: 'zzz', num: 55, flag: 'true' })],
{ tabEnv: [{ name: 'FROMV', value: 'emu', type: 'str' }] });
mk('change', 'change-to-types', 'change with to types msg/flow/global/num/bool/json/bin/env', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'to', pt: 'flow', to: 'F', tot: 'str' }, { t: 'set', p: 'to', pt: 'global', to: 'G', tot: 'str' }], wires: [[]] },
    { id: 'ch', type: 'change', rules: [
        { t: 'change', p: 'a', pt: 'msg', from: 'x', fromt: 'str', to: 'rep', tot: 'msg' },
        { t: 'change', p: 'b', pt: 'msg', from: 'x', fromt: 'str', to: 'to', tot: 'flow' },
        { t: 'change', p: 'c', pt: 'msg', from: 'x', fromt: 'str', to: 'to', tot: 'global' },
        { t: 'change', p: 'd', pt: 'msg', from: 'x', fromt: 'str', to: '42', tot: 'num' },
        { t: 'change', p: 'e', pt: 'msg', from: 'x', fromt: 'str', to: 'true', tot: 'bool' },
        { t: 'change', p: 'f', pt: 'msg', from: 'x', fromt: 'str', to: '{"j":1}', tot: 'json' },
        { t: 'change', p: 'g', pt: 'msg', from: 'x', fromt: 'str', to: '[1,2]', tot: 'bin' },
        { t: 'change', p: 'h', pt: 'msg', from: 'x', fromt: 'str', to: 'TOV', tot: 'env' },
        { t: 'change', p: 'i', pt: 'msg', from: 'x', fromt: 'str', to: '42', tot: 'num' }], wires: [['h1']] },
    H('h1')], [R('ctx', {}), W(20), R('ch', { a: 'axa', rep: '-', b: 'x', c: 'yxy', d: 'x', e: 'x', f: 'x', g: 'x', h: 'x-x', i: 'axb' })],
{ tabEnv: [{ name: 'TOV', value: 'E', type: 'str' }] });
mk('change', 'move-delete-context', 'move to flow/global and delete flow/global properties', [
    { id: 'ch', type: 'change', rules: [
        { t: 'move', p: 'payload', pt: 'msg', to: 'moved', tot: 'flow' }, { t: 'move', p: 'other', pt: 'msg', to: 'moved', tot: 'global' },
        { t: 'set', p: 'payload', pt: 'msg', to: 'moved', tot: 'flow' }, { t: 'set', p: 'g', pt: 'msg', to: 'moved', tot: 'global' },
        { t: 'move', p: 'moved', pt: 'flow', to: 'back', tot: 'msg' }, { t: 'delete', p: 'moved', pt: 'global' },
        { t: 'set', p: 'gAfter', pt: 'msg', to: 'moved', tot: 'global' }, { t: 'set', p: 'fAfter', pt: 'msg', to: 'moved', tot: 'flow' }], wires: [['h1']] },
    H('h1')], [R('ch', { payload: 'p', other: { o: 1 } })]);
mk('change', 'legacy-format', 'pre-0.14 change node without rules (action/property/from/to)', [
    { id: 'ch', type: 'change', action: 'replace', property: 'payload', from: '', to: 'legacy', reg: false, wires: [['h1']] },
    H('h1')], [R('ch', { payload: 'x' })]);
mk('change', 'set-errors', 'invalid json set value raises an error (caught)', [
    { id: 'ch', type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: '{bad json', tot: 'json' }], wires: [['h1']] },
    { id: 'c1', type: 'catch', scope: null, uncaught: false, wires: [['h2']] },
    H('h1'), H('h2')], [R('ch', { payload: 1 })]);

// ------------------------------------------------------------------ range
mk('range', 'drop', 'drop values outside the input range; round', [
    { id: 'rg', type: 'range', minin: '0', maxin: '10', minout: '0', maxout: '100', action: 'drop', round: true, property: 'payload', wires: [['h1']] },
    H('h1')], [R('rg', { payload: 5.55 }), R('rg', { payload: -1 }), R('rg', { payload: 11 }), R('rg', { payload: '3' }), R('rg', { payload: 10 })]);
mk('range', 'not-a-number', 'non-numeric payload is only logged (no error, no output)', [
    { id: 'rg', type: 'range', minin: '0', maxin: '1', minout: '0', maxout: '10', action: 'scale', round: false, property: 'payload', wires: [['h1']] },
    { id: 'c1', type: 'catch', scope: ['rg'], uncaught: false, wires: [['h2']] },
    H('h1'), H('h2')], [R('rg', { payload: 'abc' }), R('rg', { payload: 0.5 })]);

// ------------------------------------------------------------------ template
mk('template', 'field-context', 'template output into flow and global context', [
    { id: 'tf', type: 'template', field: 'tf', fieldType: 'flow', format: 'handlebars', syntax: 'mustache', template: 'F={{payload}}', output: 'str', wires: [['tg']] },
    { id: 'tg', type: 'template', field: 'tg', fieldType: 'global', format: 'handlebars', syntax: 'mustache', template: '{"g":{{payload}}}', output: 'json', wires: [['rd']] },
    { id: 'rd', type: 'change', rules: [{ t: 'set', p: 'f', pt: 'msg', to: 'tf', tot: 'flow' }, { t: 'set', p: 'g', pt: 'msg', to: 'tg', tot: 'global' }], wires: [['h1']] },
    H('h1')], [R('tf', { payload: 7 })]);
mk('template', 'formats', 'editor formats html/javascript/css/markdown/php/python/sql/text (mustache and plain)', [
    ...['html', 'javascript', 'css', 'markdown', 'php', 'python', 'sql'].map((f, i) => ({ id: 't' + i, type: 'template', field: 'payload', fieldType: 'msg', format: f, syntax: 'mustache',
        template: `${f}: {{payload}} {{{raw}}} {{raw}} {{flow.missing}}`, output: 'str', wires: [['h1']] })),
    { id: 't7', type: 'template', field: 'payload', fieldType: 'msg', format: 'text', syntax: 'plain', template: 'text: {{payload}}', output: 'str', wires: [['h1']] },
    H('h1')], [0, 1, 2, 3, 4, 5, 6, 7].map(i => R('t' + i, { payload: i, raw: '<b>&</b>' })));
mk('template', 'mustache-features', 'sections, inverted sections, context and env lookups', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'name', pt: 'flow', to: 'flowName', tot: 'str' }, { t: 'set', p: 'name', pt: 'global', to: 'globalName', tot: 'str' }], wires: [[]] },
    { id: 't1n', type: 'template', field: 'payload', fieldType: 'msg', format: 'handlebars', syntax: 'mustache',
        template: '{{#items}}[{{.}}]{{/items}}{{^none}}empty{{/none}} {{flow.name}} {{global.name}} {{env.TPL_ENV}} {{obj.a.b}}', output: 'str', wires: [['h1']] },
    H('h1')], [R('ctx', {}), W(20), R('t1n', { items: [1, 'two', 3], obj: { a: { b: 'deep' } } })], { tabEnv: [{ name: 'TPL_ENV', value: 'envValue', type: 'str' }] });
mk('template', 'output-errors', 'invalid JSON/YAML output raises an error (caught)', [
    { id: 'tj', type: 'template', field: 'payload', fieldType: 'msg', format: 'json', syntax: 'plain', template: '{not json', output: 'json', wires: [['h1']] },
    { id: 'ty', type: 'template', field: 'payload', fieldType: 'msg', format: 'yaml', syntax: 'mustache', template: 'a: [1, 2\nb: {{payload}}', output: 'yaml', wires: [['h1']] },
    { id: 'c1', type: 'catch', scope: null, uncaught: false, wires: [['h2']] },
    H('h1'), H('h2')], [R('tj', { payload: 1 }), R('ty', { payload: 2 })]);

// ------------------------------------------------------------------ delay
mk('delay', 'random', 'random delay between 10 and 50 ms', [
    { id: 'd', type: 'delay', pauseType: 'random', timeout: '5', timeoutUnits: 'seconds', rate: '1', nbRateUnits: '1', rateUnits: 'second', randomFirst: '10', randomLast: '50', randomUnits: 'milliseconds', drop: false, outputs: 1, wires: [['h1']] },
    H('h1')], [R('d', { payload: 'r' })], { expectCount: 1 });
mk('delay', 'timeout-units', 'fixed delay in milliseconds; hours/days delays released by flush', [
    { id: 'ms', type: 'delay', pauseType: 'delay', timeout: '50', timeoutUnits: 'milliseconds', drop: false, outputs: 1, wires: [['h1']] },
    { id: 'hr', type: 'delay', pauseType: 'delay', timeout: '1', timeoutUnits: 'hours', drop: false, outputs: 1, wires: [['h2']] },
    { id: 'dy', type: 'delay', pauseType: 'delay', timeout: '1', timeoutUnits: 'days', drop: false, outputs: 1, wires: [['h3']] },
    H('h1'), H('h2'), H('h3')],
[R('ms', { payload: 'ms' }), R('hr', { payload: 'hour' }), R('dy', { payload: 'day' }), W(150), R('hr', { flush: true }), R('dy', { flush: 1 })], { timeoutMs: 600 });
mk('delay', 'delayv-override', 'delay by msg.delay; missing msg.delay uses configured value', [
    { id: 'd', type: 'delay', pauseType: 'delayv', timeout: '100', timeoutUnits: 'milliseconds', drop: false, outputs: 1, wires: [['h1']] },
    H('h1')], [R('d', { payload: 'b', delay: 200 }), R('d', { payload: 'a', delay: 20 }), R('d', { payload: 'default' })], { timeoutMs: 600 });
mk('delay', 'control-messages', 'reset, flush (with count) and toFront on a rate limited queue', [
    { id: 'd', type: 'delay', pauseType: 'rate', timeout: '5', timeoutUnits: 'seconds', rate: '1', nbRateUnits: '1', rateUnits: 'minute', drop: false, allowrate: false, outputs: 1, wires: [['h1']] },
    H('h1')],
[R('d', { payload: 1 }), R('d', { payload: 2 }), R('d', { payload: 3 }), R('d', { payload: 4, toFront: true }), W(30), R('d', { flush: 2 }), W(30),
    R('d', { reset: true }), W(30), R('d', { payload: 5 }), R('d', { payload: 6 }), W(30), R('d', { flush: true, payload: 'flushmsg' })], { timeoutMs: 500 });
mk('delay', 'rate-drop-emit', 'rate limit with drop and with emit to second output', [
    { id: 'dr', type: 'delay', pauseType: 'rate', rate: '1', nbRateUnits: '1', rateUnits: 'hour', drop: true, outputs: 1, wires: [['h1']] },
    { id: 'em', type: 'delay', pauseType: 'rate', rate: '1', nbRateUnits: '1', rateUnits: 'day', drop: true, outputs: 2, wires: [['h2'], ['h3']] },
    H('h1'), H('h2'), H('h3')], [R('dr', { payload: 1 }), R('dr', { payload: 2 }), R('em', { payload: 3 }), R('em', { payload: 4 }), R('em', { payload: 5 })]);
mk('delay', 'rate-allowrate', 'rate limit with msg.rate override', [
    { id: 'd', type: 'delay', pauseType: 'rate', rate: '1', nbRateUnits: '1', rateUnits: 'minute', drop: false, allowrate: true, outputs: 1, wires: [['h1']] },
    H('h1')], [R('d', { payload: 1 }), R('d', { payload: 2, rate: 50 }), R('d', { payload: 3 })], { timeoutMs: 400 });
mk('delay', 'burst', 'rate limit with burst (send immediately until limit, then drop)', [
    { id: 'd', type: 'delay', pauseType: 'burst', rate: '2', nbRateUnits: '1', rateUnits: 'hour', drop: true, outputs: 1, wires: [['h1']] },
    H('h1')], [R('d', { payload: 1 }), R('d', { payload: 2 }), R('d', { payload: 3 })]);
mk('delay', 'queue-by-topic', 'per-topic fair queue releasing one message per interval', [
    { id: 'd', type: 'delay', pauseType: 'queue', rate: '1', nbRateUnits: '0.1', rateUnits: 'second', drop: false, outputs: 1, wires: [['h1']] },
    H('h1')], [R('d', { topic: 'a', payload: 1 }), R('d', { topic: 'b', payload: 2 }), R('d', { topic: 'a', payload: 3 }), R('d', { topic: 'c', payload: 4 })], { timeoutMs: 600 });

// ------------------------------------------------------------------ trigger
mk('trigger', 'op-types', 'op1/op2 types bool/json/bin/flow/global/env/pay/payl', [
    { id: 'ctx', type: 'change', rules: [{ t: 'set', p: 'v', pt: 'flow', to: 'flowV', tot: 'str' }, { t: 'set', p: 'v', pt: 'global', to: 'globalV', tot: 'str' }], wires: [[]] },
    { id: 't1a', type: 'trigger', op1: 'true', op1type: 'bool', op2: '{"done":1}', op2type: 'json', duration: '50', extend: false, overrideDelay: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h1']] },
    { id: 't1b', type: 'trigger', op1: '[1,2]', op1type: 'bin', op2: 'v', op2type: 'flow', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h2']] },
    { id: 't1c', type: 'trigger', op1: 'v', op1type: 'global', op2: 'TRIG', op2type: 'env', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h3']] },
    { id: 't1d', type: 'trigger', op1: 'TRIG', op1type: 'env', op2: 'v', op2type: 'global', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h4']] },
    { id: 't1e', type: 'trigger', op1: 'v', op1type: 'flow', op2: '[3]', op2type: 'bin', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h5']] },
    { id: 't1f', type: 'trigger', op1: '{"start":1}', op1type: 'json', op2: '', op2type: 'payl', duration: '80', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h6']] },
    { id: 't1g', type: 'trigger', op1: '', op1type: 'pay', op2: '', op2type: 'pay', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h7']] },
    { id: 't1h', type: 'trigger', op1: '9', op1type: 'num', op2: '10', op2type: 'num', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h8']] },
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5'), H('h6'), H('h7'), H('h8')],
[R('ctx', {}), W(20), ...['t1a', 't1b', 't1c', 't1d', 't1e', 't1g', 't1h'].map(id => R(id, { payload: 'in-' + id })), R('t1f', { payload: 'first' }), W(20), R('t1f', { payload: 'latest' })],
{ tabEnv: [{ name: 'TRIG', value: 'envV', type: 'str' }], timeoutMs: 400 });
mk('trigger', 'legacy-val-types', 'legacy op1type/op2type "val" and missing types', [
    { id: 't', type: 'trigger', op1: '1', op2: '0', op1type: 'val', op2type: 'val', duration: '50', extend: false, units: 'ms', reset: '', wires: [['h1']] },
    { id: 't2', type: 'trigger', op1: 'true', op2: 'false', duration: '50', extend: 'false', units: 'ms', wires: [['h2']] },
    H('h1'), H('h2')], [R('t', { payload: 'x' }), R('t2', { payload: 'y' })], { timeoutMs: 300 });
mk('trigger', 'date-types', 'op1/op2 of type date (timestamps normalised by a type check)', [
    { id: 't', type: 'trigger', op1: '', op1type: 'date', op2: '', op2type: 'date', duration: '50', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['sw']] },
    { id: 'sw', type: 'switch', property: 'payload', propertyType: 'msg', checkall: 'true', outputs: 2, rules: [{ t: 'istype', v: 'number', vt: 'number' }, { t: 'else' }], wires: [['n1'], ['h1']] },
    SET('n1', 'number', ['h1']), H('h1')], [R('t', { payload: 'x' })], { expectCount: 2 });
mk('trigger', 'wait-for-reset', 'duration 0: send op1 once, block until reset (msg.reset and reset payload)', [
    { id: 't', type: 'trigger', op1: 'on', op1type: 'str', op2: '0', op2type: 'str', duration: '0', extend: false, units: 'ms', reset: 'off', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h1']] },
    H('h1')], [R('t', { payload: 1 }), R('t', { payload: 2 }), R('t', { reset: true }), R('t', { payload: 3 }), R('t', { payload: 'off' }), R('t', { payload: 4 })]);
mk('trigger', 'long-units-reset', 'durations in minutes/hours are cancelled by msg.reset', [
    { id: 'tm', type: 'trigger', op1: 'start', op1type: 'str', op2: 'end', op2type: 'str', duration: '1', extend: false, units: 'min', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h1']] },
    { id: 'th', type: 'trigger', op1: '', op1type: 'nul', op2: 'end', op2type: 'str', duration: '1', extend: true, units: 'hr', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h2']] },
    H('h1'), H('h2')], [R('tm', { payload: 1 }), R('th', { payload: 2 }), W(20), R('tm', { reset: 1 }), R('th', { reset: 1 }), R('tm', { payload: 3 })]);
mk('trigger', 'override-delay', 'msg.delay overrides the duration', [
    { id: 't', type: 'trigger', op1: '1', op1type: 'num', op2: '0', op2type: 'num', duration: '1', extend: false, overrideDelay: true, units: 'hr', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h1']] },
    H('h1')], [R('t', { payload: 'go', delay: 60 })], { expectCount: 2, timeoutMs: 600 });
mk('trigger', 'by-topic-two-outputs', 'bytopic with custom topic property and two outputs', [
    { id: 't', type: 'trigger', op1: '', op1type: 'pay', op2: 'timeout', op2type: 'str', duration: '60', extend: false, units: 'ms', reset: '', bytopic: 'topic', topic: 'key', outputs: 2, wires: [['h1'], ['h2']] },
    H('h1'), H('h2')], [R('t', { key: 'a', payload: 1 }), R('t', { key: 'b', payload: 2 }), R('t', { key: 'a', payload: 3 }), W(20), R('t', { key: 'b', reset: true })], { timeoutMs: 400 });
mk('trigger', 'repeat-negative-duration', 'negative duration repeats op1 until reset', [
    { id: 't', type: 'trigger', op1: 'tick', op1type: 'str', op2: '', op2type: 'nul', duration: '-40', extend: false, units: 'ms', reset: '', bytopic: 'all', topic: 'topic', outputs: 1, wires: [['h1']] },
    H('h1')], [R('t', { payload: 1 })], { expectCount: 3, timeoutMs: 600 });

// ------------------------------------------------------------------ rbe (filter)
const rbeSteps = vals => vals.map(v => R('f', typeof v === 'object' && v !== null && !Array.isArray(v) ? v : { payload: v }));
mk('rbe', 'rbe-modes', 'rbe and rbei (ignore initial value), septopics on/off', [
    { id: 'f', type: 'rbe', func: 'rbe', gap: '', start: '', inout: 'out', septopics: true, property: 'payload', topi: 'topic', wires: [['h1', 'f2', 'f3']] },
    { id: 'f2', type: 'rbe', func: 'rbei', gap: '', start: '', inout: 'out', septopics: true, property: 'payload', topi: 'topic', wires: [['h2']] },
    { id: 'f3', type: 'rbe', func: 'rbe', gap: '', start: '', inout: 'out', septopics: false, property: 'payload', topi: 'topic', wires: [['h3']] },
    H('h1'), H('h2'), H('h3')],
rbeSteps([{ topic: 'a', payload: 1 }, { topic: 'a', payload: 1 }, { topic: 'b', payload: 1 }, { topic: 'a', payload: 2 }, { topic: 'a', payload: { o: [1] } }, { topic: 'a', payload: { o: [1] } }, { topic: 'a', reset: true }, { topic: 'a', payload: 2 }]));
mk('rbe', 'deadband', 'deadband/deadbandEq absolute and percent, inout in/out', [
    { id: 'f', type: 'rbe', func: 'deadband', gap: '2', start: '', inout: 'out', septopics: true, property: 'payload', topi: 'topic', wires: [['h1', 'fb', 'fc', 'fd']] },
    { id: 'fb', type: 'rbe', func: 'deadbandEq', gap: '2', start: '', inout: 'out', septopics: true, property: 'payload', topi: 'topic', wires: [['h2']] },
    { id: 'fc', type: 'rbe', func: 'deadband', gap: '10%', start: '', inout: 'in', septopics: true, property: 'payload', topi: 'topic', wires: [['h3']] },
    { id: 'fd', type: 'rbe', func: 'deadband', gap: '2', start: '', inout: 'in', septopics: true, property: 'payload', topi: 'topic', wires: [['h4']] },
    H('h1'), H('h2'), H('h3'), H('h4')], rbeSteps([10, 11, 12, 13.5, 9, 'abc', 20, 22]));
mk('rbe', 'narrowband', 'narrowband/narrowbandEq with and without start value', [
    { id: 'f', type: 'rbe', func: 'narrowband', gap: '2', start: '', inout: 'out', septopics: true, property: 'payload', topi: 'topic', wires: [['h1', 'fb', 'fc']] },
    { id: 'fb', type: 'rbe', func: 'narrowbandEq', gap: '2', start: '10', inout: 'out', septopics: true, property: 'payload', topi: 'topic', wires: [['h2']] },
    { id: 'fc', type: 'rbe', func: 'narrowband', gap: '50%', start: '10', inout: 'in', septopics: true, property: 'payload', topi: 'topic', wires: [['h3']] },
    H('h1'), H('h2'), H('h3')], rbeSteps([10, 11, 12, 15, 9, 8, 14.9, 16]));

// ------------------------------------------------------------------ split / join / sort / batch
const SPLIT = (id, extra, wires) => Object.assign({ id, type: 'split', splt: '\\n', spltType: 'str', arraySplt: 1, arraySpltType: 'len', stream: false, addname: '', property: 'payload', wires: [wires] }, extra);
mk('split', 'variants', 'split buffer by delimiter, arrays in chunks, objects with addname, custom property', [
    SPLIT('sb', { splt: '[0]', spltType: 'bin' }, ['h1']),
    SPLIT('sa', { arraySplt: 2 }, ['h2']),
    SPLIT('so', { addname: 'key' }, ['h3']),
    SPLIT('sp', { property: 'data' }, ['h4']),
    SPLIT('sl', { splt: '3', spltType: 'len' }, ['h5']),
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5')],
[R('sb', { payload: 'a\u0000bc\u0000' }), R('sa', { payload: [1, 2, 3, 4, 5] }), R('so', { payload: { x: 1, y: 'two' } }), R('sp', { data: 'l1\nl2' }), R('sl', { payload: 'abcdefgh' })],
{ note: 'parts.id values are random; compare them up to consistent renaming' });
mk('split', 'stream', 'streaming string split keeps the remainder between messages', [
    SPLIT('s', { stream: true }, ['h1']), H('h1')], [R('s', { payload: 'a\nb' }), R('s', { payload: 'c\nd\n' }), R('s', { payload: 'e' })]);
const JOIN = (id, extra, wires) => Object.assign({ id, type: 'join', mode: 'custom', build: 'array', property: 'payload', propertyType: 'msg', key: 'topic', joiner: '\\n', joinerType: 'str', useparts: false, accumulate: false, timeout: '', count: '', reduceRight: false, wires: [wires] }, extra);
mk('join', 'custom-builds', 'custom join to string/buffer/array/object/merged by count', [
    JOIN('js', { build: 'string', joiner: ',', count: '3' }, ['h1']),
    JOIN('jb', { build: 'buffer', joiner: '[45]', joinerType: 'bin', count: '2' }, ['h2']),
    JOIN('ja', { build: 'array', count: '2' }, ['h3']),
    JOIN('jo', { build: 'object', count: '2', accumulate: false }, ['h4']),
    JOIN('jm', { build: 'merged', count: '2' }, ['h5']),
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5')],
[R('js', { payload: 'a' }), R('js', { payload: 1 }), R('js', { payload: true }), R('jb', { payload: 'ab' }), R('jb', { payload: 'cd' }),
    R('ja', { payload: 1 }), R('ja', { payload: [2] }), R('jo', { topic: 'x', payload: 1 }), R('jo', { topic: 'y', payload: 2 }),
    R('jm', { payload: { a: 1, b: 1 } }), R('jm', { payload: { b: 2 } })]);
mk('join', 'complete-and-full', 'msg.complete ends a group; whole-message join; accumulate object', [
    JOIN('jf', { build: 'array', propertyType: 'full', property: '' }, ['strip']),
    { id: 'strip', type: 'change', rules: [{ t: 'delete', p: 'payload[0]._msgid', pt: 'msg' }, { t: 'delete', p: 'payload[1]._msgid', pt: 'msg' }], wires: [['h1']] },
    JOIN('jacc', { build: 'object', accumulate: true }, ['h2']),
    H('h1'), H('h2')],
[R('jf', { payload: 1, topic: 't' }), R('jf', { payload: 2, complete: true }), R('jacc', { topic: 'a', payload: 1 }), R('jacc', { topic: 'b', payload: 2, complete: true }),
    R('jacc', { topic: 'c', payload: 3, complete: true })]);
mk('join', 'timeout', 'custom join released by timeout', [
    JOIN('jt', { build: 'string', joiner: '+', timeout: '0.1' }, ['h1']), H('h1')], [R('jt', { payload: 'a' }), R('jt', { payload: 'b' })], { timeoutMs: 500 });
mk('join', 'useparts', 'custom join with useparts honours msg.parts from split', [
    SPLIT('sp', {}, ['jp']),
    JOIN('jp', { build: 'array', useparts: true }, ['h1']), H('h1')], [R('sp', { payload: 'x\ny\nz' })]);
mk('join', 'auto', 'automatic join of split string/array/object', [
    SPLIT('s1', {}, ['ja']), SPLIT('s2', {}, ['ja']), SPLIT('s3', {}, ['ja']),
    { id: 'ja', type: 'join', mode: 'auto', build: 'object', property: 'payload', propertyType: 'msg', key: 'topic', joiner: '\\n', joinerType: 'str', accumulate: 'false', timeout: '', count: '', wires: [['h1']] },
    H('h1')], [R('s1', { payload: 'a\nb' }), R('s2', { payload: [1, 2, 3] }), R('s3', { payload: { k: 'v', n: 1 } })]);
const SORT = (id, extra, wires) => Object.assign({ id, type: 'sort', order: 'ascending', as_num: false, target: 'payload', targetType: 'msg', msgKey: 'payload', msgKeyType: 'elem', seqKey: 'payload', seqKeyType: 'msg', wires: [wires] }, extra);
mk('sort', 'array-and-sequence', 'sort arrays (asc/desc, as number) and message sequences by key', [
    SORT('sa', {}, ['h1']), SORT('sd', { order: 'descending', as_num: true }, ['h2']), SORT('st', { target: 'data' }, ['h3']),
    SPLIT('sp', {}, ['ss']), SORT('ss', { targetType: 'seq', seqKey: 'payload', seqKeyType: 'msg', order: 'descending' }, ['h4']),
    H('h1'), H('h2'), H('h3'), H('h4')],
[R('sa', { payload: ['10', '9', 'b', 'a', '1'] }), R('sd', { payload: ['10', '9', '1', '100'] }), R('st', { data: [3, 1, 2] }), R('sp', { payload: 'b\nc\na' })]);
const BATCH = (id, extra, wires) => Object.assign({ id, type: 'batch', mode: 'count', count: 2, overlap: 0, interval: 1, allowEmptySequence: false, topics: [{ topic: '' }], honourParts: false, wires: [wires] }, extra);
mk('batch', 'count', 'count mode with and without overlap', [
    BATCH('b0', { count: 2 }, ['h1']), BATCH('b1', { count: 3, overlap: 1 }, ['h2']), H('h1'), H('h2')],
[1, 2, 3].map(v => R('b0', { payload: v })).concat([1, 2, 3, 4, 5].map(v => R('b1', { payload: v }))));
mk('batch', 'interval', 'interval mode with and without empty sequences', [
    BATCH('bi', { mode: 'interval', interval: 0.15, allowEmptySequence: false }, ['h1']),
    BATCH('be', { mode: 'interval', interval: 0.15, allowEmptySequence: true }, ['h2']), H('h1'), H('h2')],
[R('bi', { payload: 'x' }), R('bi', { payload: 'y' })], { expectCount: 3, timeoutMs: 600, note: 'empty sequence messages have payload undefined' });
mk('batch', 'concat-honour-parts', 'concat mode honouring msg.parts of incoming sequences', [
    SPLIT('s1', { topic: 'A' }, ['ta']), SPLIT('s2', {}, ['tb']),
    { id: 'ta', type: 'change', rules: [{ t: 'set', p: 'topic', pt: 'msg', to: 'A', tot: 'str' }], wires: [['bc']] },
    { id: 'tb', type: 'change', rules: [{ t: 'set', p: 'topic', pt: 'msg', to: 'B', tot: 'str' }], wires: [['bc']] },
    BATCH('bc', { mode: 'concat', honourParts: true, topics: [{ topic: 'A' }, { topic: 'B' }] }, ['h1']), H('h1')],
[R('s2', { payload: [3, 4] }), R('s1', { payload: [1, 2] })]);

// ------------------------------------------------------------------ catch / status / complete / debug / groups
// node-red-node-test-helper (load) initialises the catch/status/complete modules once per node instance
// and throws "already registered" for a second instance, so each case has at most one node of these types.
// a template whose JSON output cannot be parsed raises node.error(err, msg), which catch nodes receive
const FAIL = (id, extra) => Object.assign({ id, type: 'template', field: 'payload', fieldType: 'msg', format: 'json', syntax: 'mustache', template: '{{payload}', output: 'json', wires: [[]] }, extra);
const errorSteps = [R('rg', { payload: 'bad-group' }), W(20), R('r2', { payload: 'bad-other' })];
for (const [name, catchNode] of [
    ['all', { scope: null, uncaught: false }], ['target', { scope: ['r2'], uncaught: false }],
    ['group', { g: 'g1', scope: 'group', uncaught: false }], ['uncaught', { scope: null, uncaught: true }]]) {
    mk('catch', 'scope-' + name, `catch scope ${name}`, [
        { id: 'g1', type: 'group', name: 'G', nodes: ['rg', 'c1'], style: {} },
        FAIL('rg', { g: 'g1' }), FAIL('r2'),
        Object.assign({ id: 'c1', type: 'catch', wires: [['h1']] }, catchNode), H('h1')], errorSteps);
}
const DEBUG = (id, extra) => Object.assign({ id, type: 'debug', active: true, tosidebar: false, console: false, tostatus: true, complete: 'payload', targetType: 'msg', statusVal: 'payload', statusType: 'auto', wires: [] }, extra);
const debugNodes = [
    DEBUG('d1', {}),
    DEBUG('d2', { g: 'g1', tosidebar: true, complete: 'true', targetType: 'full', statusVal: 'topic', statusType: 'msg' }),
    DEBUG('d3', { complete: 'extra', statusVal: '', statusType: 'counter' }),
    DEBUG('d4', { complete: 'extra', statusVal: '', statusType: 'auto' }),
    DEBUG('d5', { complete: 'true', targetType: 'full', statusVal: '', statusType: 'auto' })];
const debugSteps = [R('d1', { payload: 'p1' }), W(20), R('d2', { payload: 'p2', topic: 'tp' }), W(20), R('d3', { payload: 1, extra: 'e' }), W(20), R('d3', { payload: 2, extra: 'e' }),
    W(20), R('d4', { payload: 3, extra: { long: 'x'.repeat(40) } }), W(20), R('d5', { payload: [1, 2] })];
for (const [name, statusNode] of [['all', { scope: null }], ['target', { scope: ['d3'] }], ['group', { g: 'g1', scope: 'group' }]]) {
    mk('status', 'scope-' + name, `status scope ${name}, fed by debug tostatus (auto/msg/counter)`, [
        { id: 'g1', type: 'group', name: 'G', nodes: ['d2', 's1'], style: {} }, ...debugNodes,
        Object.assign({ id: 's1', type: 'status', wires: [['h1']] }, statusNode), H('h1')],
    debugSteps, { timeoutMs: 700, note: 'debug sidebar/console output is not captured; only the node status is observable' });
}
mk('debug', 'inactive-and-console', 'inactive debug and console output produce no status/messages', [
    { id: 'd1', type: 'debug', active: false, tosidebar: true, console: false, tostatus: true, complete: 'payload', targetType: 'msg', statusVal: 'payload', statusType: 'auto', wires: [] },
    { id: 'd2', type: 'debug', active: true, tosidebar: false, console: true, tostatus: false, complete: 'payload', targetType: 'msg', statusVal: '', statusType: 'auto', wires: [] },
    { id: 'sa', type: 'status', scope: null, wires: [['h1']] },
    { id: 'ch', type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'sentinel', tot: 'str' }], wires: [['h2']] },
    H('h1'), H('h2')], [R('d1', { payload: 'x' }), R('d2', { payload: 'y' }), W(20), R('ch', {})], { note: 'only the sentinel message is expected' });
// complete only supports a list of target nodes (scope must be a non-empty array)
for (const [name, completeNode] of [['target', { scope: ['chg', 'ch2'], uncaught: false }], ['target-uncaught', { scope: ['ch2'], uncaught: true }]]) {
    mk('complete', 'scope-' + name, `complete scope ${name}`, [
        { id: 'g1', type: 'group', name: 'G', nodes: ['chg', 'c1'], style: {} },
        { id: 'chg', type: 'change', g: 'g1', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'g', tot: 'str' }], wires: [[]] },
        { id: 'ch2', type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'x', tot: 'str' }], wires: [[]] },
        Object.assign({ id: 'c1', type: 'complete', wires: [['h1']] }, completeNode), H('h1')],
    [R('chg', { payload: 1 }), W(20), R('ch2', { payload: 2 })]);
}
mk('group', 'env', 'group env variables shadow tab env', [
    { id: 'g1', type: 'group', name: 'G', nodes: ['ch'], style: {}, env: [{ name: 'V', value: 'group', type: 'str' }, { name: 'N', value: '3', type: 'num' }] },
    { id: 'ch', type: 'change', g: 'g1', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'V', tot: 'env' }, { t: 'set', p: 'n', pt: 'msg', to: 'N', tot: 'env' }, { t: 'set', p: 't', pt: 'msg', to: 'ONLYTAB', tot: 'env' }], wires: [['h1']] },
    { id: 'ch2', type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'V', tot: 'env' }], wires: [['h1']] },
    H('h1')], [R('ch', {}), R('ch2', {})], { tabEnv: [{ name: 'V', value: 'tab', type: 'str' }, { name: 'ONLYTAB', value: 'tabonly', type: 'str' }] });
mk('global-config', 'env', 'global-config env is visible to all flows; tab env shadows it', [
    { id: 'gc', type: 'global-config', name: 'global-config', env: [{ name: 'GV', value: 'global', type: 'str' }, { name: 'SH', value: 'global', type: 'str' }] },
    { id: 'ch', type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'GV', tot: 'env' }, { t: 'set', p: 'sh', pt: 'msg', to: 'SH', tot: 'env' }], wires: [['h1']] },
    H('h1')], [R('ch', {})], { tabEnv: [{ name: 'SH', value: 'tab', type: 'str' }] });
mk('junction', 'fan-out', 'junction passes messages to all wires; unknown node is inert', [
    { id: 'j', type: 'junction', wires: [['h1', 'h2']] },
    { id: 'u', type: 'unknown', wires: [['h3']] },
    { id: 'cm', type: 'comment', name: 'note', info: 'comment nodes do nothing', wires: [] },
    { id: 'gc', type: 'global-config', name: 'global-config', env: [] },
    H('h1'), H('h2'), H('h3')], [R('j', { payload: 'fan' }), R('u', { payload: 'void' })]);
mk('link', 'call-return', 'link call static and dynamic with return; custom timeout', [
    { id: 'lc', type: 'link call', links: ['li'], linkType: 'static', timeout: '30', wires: [['h1']] },
    { id: 'lcd', type: 'link call', links: [], linkType: 'dynamic', timeout: '5', wires: [['h2']] },
    { id: 'li', type: 'link in', name: 'target', links: [], wires: [['ch']] },
    { id: 'ch', type: 'change', rules: [{ t: 'set', p: 'payload', pt: 'msg', to: 'returned', tot: 'str' }], wires: [['lo']] },
    { id: 'lo', type: 'link out', mode: 'return', links: [], wires: [] },
    H('h1'), H('h2')], [R('lc', { payload: 'static' }), R('lcd', { payload: 'by-name', target: 'target' }), R('lcd', { payload: 'by-id', target: 'li' })]);
mk('link', 'call-timeout', 'link call times out when nothing returns (error caught)', [
    { id: 'lc', type: 'link call', links: ['li'], linkType: 'static', timeout: '0.1', wires: [['h1']] },
    { id: 'li', type: 'link in', links: [], wires: [[]] },
    { id: 'c1', type: 'catch', scope: null, uncaught: false, wires: [['h2']] },
    H('h1'), H('h2')], [R('lc', { payload: 'lost' })], { timeoutMs: 600 });

// ------------------------------------------------------------------ http request (needs tools/corpus/http-test-server.js)
const HR = (id, extra, wires) => Object.assign({ id, type: 'http request', method: 'GET', ret: 'txt', paytoqs: 'ignore', url: '', tls: '', persist: false, proxy: '', insecureHTTPParser: false, authType: '', senderr: false, headers: [], wires: [wires] }, extra);
const httpOpts = (n, extra = {}) => Object.assign({ requires: 'http-test-server', expectCount: n, timeoutMs: 3000 }, extra);
mk('http-request', 'methods', 'GET/POST/PUT/DELETE/HEAD and method from msg', [
    HR('get', { url: `${HTTP}/echo`, ret: 'obj' }, ['h1']), HR('post', { method: 'POST', url: `${HTTP}/echo`, ret: 'obj' }, ['h1']),
    HR('put', { method: 'PUT', url: `${HTTP}/echo`, ret: 'obj' }, ['h1']), HR('del', { method: 'DELETE', url: `${HTTP}/echo`, ret: 'obj' }, ['h1']),
    HR('head', { method: 'HEAD', url: `${HTTP}/text` }, ['h1']), HR('use', { method: 'use', url: `${HTTP}/echo`, ret: 'obj' }, ['h1']), H('h1')],
[R('get', {}), A(1), R('post', { payload: { a: 1 } }), A(2), R('put', { payload: 'text body' }), A(3), R('del', {}), A(4), R('head', {}), A(5), R('use', { method: 'patch', payload: 'p' })],
httpOpts(6));
mk('http-request', 'returns', 'return types txt/bin/obj, status codes, redirects, cookies', [
    HR('t', { url: `${HTTP}/text`, ret: 'txt' }, ['h1']), HR('b', { url: `${HTTP}/bin`, ret: 'bin' }, ['h1']), HR('o', { url: `${HTTP}/json`, ret: 'obj' }, ['h1']),
    HR('s', { url: `${HTTP}/status/404` }, ['h1']), HR('r', { url: `${HTTP}/redirect` }, ['h1']), HR('c', { url: `${HTTP}/cookie` }, ['h1']),
    HR('oerr', { url: `${HTTP}/text`, ret: 'obj' }, ['h1']), H('h1')],
[R('t', {}), A(1), R('b', {}), A(2), R('o', {}), A(3), R('s', {}), A(4), R('r', {}), A(5), R('c', {}), A(6), R('oerr', {})], httpOpts(7));
mk('http-request', 'url-and-payload', 'url from msg, mustache url, paytoqs query, headers from config and msg', [
    HR('m', {}, ['h1']), HR('mu', { url: `${HTTP}/{{{path}}}?x={{x}}`, ret: 'obj' }, ['h1']),
    HR('q', { url: `${HTTP}/echo?fixed=1`, paytoqs: 'query', ret: 'obj' }, ['h1']),
    HR('hd', { url: `${HTTP}/echo`, ret: 'obj', headers: [{ keyType: 'other', keyValue: 'X-Custom', valueType: 'other', valueValue: 'cfg' }, { keyType: 'Accept', keyValue: '', valueType: 'msg', valueValue: 'acc' }] }, ['h1']),
    HR('legacy', { url: `${HTTP}/echo`, ret: 'obj', paytoqs: true }, ['h1']), H('h1')],
[R('m', { url: `${HTTP}/text` }), A(1), R('mu', { path: 'echo', x: 'a b' }), A(2), R('q', { payload: { a: 1, b: 'two' } }), A(3),
    R('hd', { acc: 'text/plain', headers: { 'x-msg-header': 'm' } }), A(4), R('legacy', { payload: { l: 1 } })], httpOpts(5));
// GET with a body (got allowGetBody): OkHttp (JVM/Android) cannot send it (D27) — an expected failure there.
mk('http-request', 'get-body', 'paytoqs body: GET request with the payload as body', [
    HR('bd', { method: 'GET', url: `${HTTP}/echo`, paytoqs: 'body', ret: 'obj' }, ['h1']), H('h1')],
[R('bd', { payload: { z: 1 } })], httpOpts(1));
mk('http-request', 'auth', 'basic, bearer and digest authentication via credentials', [
    HR('ba', { url: `${HTTP}/basic`, authType: 'basic' }, ['h1']), HR('be', { url: `${HTTP}/bearer`, authType: 'bearer' }, ['h1']),
    HR('di', { url: `${HTTP}/digest`, authType: 'digest' }, ['h1']), HR('no', { url: `${HTTP}/basic` }, ['h1']), H('h1')],
[R('ba', {}), A(1), R('be', {}), A(2), R('di', {}), A(3), R('no', {})],
Object.assign(httpOpts(4), { credentialsNote: 'test-only credentials for the local test server' }));
cases[cases.length - 1].c.credentials = { ba: { user: 'u', password: 'p' }, be: { password: 'tok123' }, di: { user: 'u', password: 'p' } };
mk('http-request', 'options', 'persist, senderr, insecureHTTPParser and connection errors', [
    HR('p', { url: `${HTTP}/text`, persist: true }, ['h1']), HR('se', { url: `${HTTP}/status/500`, senderr: true }, ['h1']),
    HR('ip', { url: `${HTTP}/text`, insecureHTTPParser: true }, ['h1']), HR('bad', { url: 'http://127.0.0.1:1/nothing' }, ['h1']),
    HR('nourl', {}, ['h1']),
    { id: 'c1', type: 'catch', scope: null, uncaught: false, wires: [['strip']] },
    { id: 'strip', type: 'change', rules: [{ t: 'delete', p: 'error.stack', pt: 'msg' }], wires: [['h2']] }, H('h1'), H('h2')],
[R('p', {}), A(1), R('se', {}), A(2), R('bad', {}), A(4), R('nourl', {})], httpOpts(0, { timeoutMs: 2000, note: 'error.stack (machine specific) is deleted before capture' }));
// insecureHTTPParser has its own case (unsupported on Node.js); node positions as in the combined flow
{
    const options = cases[cases.length - 1].c;
    const node = id => options.flow.find(n => n.id === id);
    const ip = node('ip');
    options.name = 'gap: http-request: persist, senderr and connection errors';
    options.flow = options.flow.filter(n => n !== ip);
    cases.push({ file: path.join(OUT, 'http-request', 'insecure-parser.case.json'), c: {
        name: 'gap: http-request: insecureHTTPParser (unsupported on Node.js; accepted on Android/JVM)',
        timeoutMs: 2000, requires: 'http-test-server', flow: [node('t1'), ip, node('h1')], steps: [R('ip', {})] } });
}

// ------------------------------------------------------------------ integration gaps (runtime and nodes)
const S = (p, to, tot, pt = 'msg') => ({ t: 'set', p, pt, to, tot });
const CHG = (id, rules, wires, extra = {}) => Object.assign({ id, type: 'change', rules, wires: [wires] }, extra);
const DL = (id, ms, wires, extra = {}) => Object.assign({ id, type: 'delay', pauseType: 'delay', timeout: String(ms), timeoutUnits: 'milliseconds', drop: false, outputs: 1, wires: [wires] }, extra);
// redeploy step: the same flow notation as mk()
const DEP = (nodes, deployType, opts = {}) => ({ deploy: flowOf(nodes, opts), deployType });
const TABS2 = (env2 = [], disabled2 = false) => [{ id: 't1', type: 'tab', label: 'Flow 1', env: [] },
    Object.assign({ id: 't2', type: 'tab', label: 'Flow 2', env: env2 }, disabled2 ? { disabled: true } : {})];

// deploy types: what a redeploy restarts (Node-RED Flows.setFlows / diffConfigs)
const pendingFlow = v => [DL('dl', 300, ['h1']), CHG('c', [S('payload', v, 'str')], ['h2']), H('h1'), H('h2')];
for (const [type, what] of [['nodes', 'keeps the unchanged delay and its pending message'], ['flows', 'restarts the changed tab: the pending message is dropped'], ['full', 'restarts every node: the pending message is dropped']]) {
    mk('deploy', `${type}-pending-message`, `a ${type} deploy ${what}`, pendingFlow('v1'),
        [R('dl', { payload: 'pending' }), DEP(pendingFlow('v2'), type), R('c', {})], { timeoutMs: 800 });
}
mk('deploy', 'nodes-rewire', 'a nodes deploy that only rewires a node keeps it running; its pending message takes the new wire', [
    DL('dl', 300, ['h1']), H('h1'), H('h2')],
[R('dl', { payload: 'rewired' }), DEP([DL('dl', 300, ['h2']), H('h1'), H('h2')], 'nodes')], { timeoutMs: 800 });
mk('deploy', 'nodes-remove', 'a nodes deploy that removes a node drops its pending message', pendingFlow('v1'),
    [R('dl', { payload: 'pending' }), DEP([CHG('c', [S('payload', 'v1', 'str')], ['h2']), H('h1'), H('h2')], 'nodes'), R('c', {})], { timeoutMs: 800 });
const twoTabs = (v, opts = {}) => [DL('d1', 300, ['h1']), H('h1'),
    Object.assign(DL('d2', 300, ['h2']), { z: 't2' }), Object.assign(CHG('c2', [S('payload', v, 'str')], ['h2']), { z: 't2' }), Object.assign(H('h2'), { z: 't2' })];
mk('deploy', 'flows-other-tab', 'a flows deploy restarts only the changed tab', twoTabs('v1'),
    [R('d1', { payload: 'tab1 kept' }), R('d2', { payload: 'tab2 dropped' }), DEP(twoTabs('v2'), 'flows', { tabs: TABS2() }), R('c2', {})],
    { tabs: TABS2(), timeoutMs: 800 });
mk('deploy', 'disable-enable-tab', 'disabling a tab stops its nodes; enabling it again starts them', twoTabs('v1'),
    [R('d1', { payload: 'tab1 kept' }), R('d2', { payload: 'tab2 dropped' }), DEP(twoTabs('v1'), 'flows', { tabs: TABS2([], true) }),
        DEP(twoTabs('v1'), 'flows', { tabs: TABS2() }), R('c2', {})],
    { tabs: TABS2(), timeoutMs: 800 });
const envFlow = [CHG('c', [S('payload', 'X', 'env')], ['h1']), H('h1')];
mk('deploy', 'tab-env-change', 'changing the env of a tab restarts its nodes with the new value (nodes deploy)', envFlow,
    [R('c', {}), A(1), DEP(envFlow, 'nodes', { tabEnv: [{ name: 'X', value: 'b', type: 'str' }] }), R('c', {})],
    { tabEnv: [{ name: 'X', value: 'a', type: 'str' }], expectCount: 2 });
const ctxFlow = name => [CHG('w', [S('k', 'payload', 'msg', 'flow'), S('g', 'payload', 'msg', 'global')], []),
    CHG('r', [S('payload', 'k', 'flow'), S('global', 'g', 'global')], ['h1'], { name }), H('h1')];
mk('deploy', 'context-kept', 'flow and global context survive a full deploy', ctxFlow('r1'),
    [R('w', { payload: 'kept' }), DEP(ctxFlow('r2'), 'full'), R('r', {})], { expectCount: 1 });
const ctxTab2 = [Object.assign(CHG('w', [S('k', 'payload', 'msg', 'flow')], []), { z: 't2' }),
    Object.assign(CHG('r', [S('payload', 'k', 'flow')], ['h1']), { z: 't2' }), Object.assign(H('h1'), { z: 't2' })];
mk('deploy', 'context-of-removed-tab', 'the flow context of a removed tab is gone when the tab is added again', ctxTab2,
    [R('w', { payload: 'old' }), DEP([], 'flows', { tabs: TABS2().slice(0, 1) }), DEP(ctxTab2, 'flows', { tabs: TABS2() }), R('r', { payload: 'unset?' })],
    { tabs: TABS2(), expectCount: 1 });
const SUB = (id, extra = {}) => Object.assign({ id, type: 'subflow', name: 'SF', info: '', in: [{ x: 50, y: 30, wires: [{ id: id + '-n' }] }], out: [{ x: 300, y: 30, wires: [{ id: id + '-n', port: 0 }] }], env: [] }, extra);
const subFlow = (v, wires = ['h1']) => [SUB('sf'), CHG('sf-n', [S('payload', v, 'str')], [], { z: 'sf' }),
    { id: 'i1', type: 'subflow:sf', wires: [wires] }, H('h1'), H('h2')];
mk('deploy', 'subflow-changed', 'changing a subflow template restarts its instances (nodes deploy)', subFlow('sf-v1'),
    [R('i1', {}), A(1), DEP(subFlow('sf-v2'), 'nodes'), R('i1', {})], { expectCount: 2 });
const subDelay = wires => [SUB('sf', { in: [{ x: 50, y: 30, wires: [{ id: 'sf-d' }] }], out: [{ x: 300, y: 30, wires: [{ id: 'sf-d', port: 0 }] }] }),
    Object.assign(DL('sf-d', 300, []), { z: 'sf' }), { id: 'i1', type: 'subflow:sf', wires: [wires] }, H('h1'), H('h2')];
mk('deploy', 'subflow-rewire', 'rewiring a subflow instance keeps it running; its pending message takes the new wire', subDelay(['h1']),
    [R('i1', { payload: 'rewired' }), DEP(subDelay(['h2']), 'nodes')], { timeoutMs: 800 });
const gcFlow = v => [{ id: 'gc', type: 'global-config', name: 'global-config', env: [{ name: 'GV', value: v, type: 'str' }] },
    DL('dl', 300, ['h1']), CHG('c', [S('payload', 'GV', 'env')], ['h2']), H('h1'), H('h2')];
mk('deploy', 'global-config-change', 'changing the global-config env restarts the flows (nodes deploy)', gcFlow('a'),
    [R('dl', { payload: 'pending' }), DEP(gcFlow('b'), 'nodes'), R('c', {})], { timeoutMs: 800 });

// env: typed tab, group and subflow env variables
mk('env', 'typed-tab-env', 'tab env of type str/num/bool/json/bin/env and ${} substitution', [
    CHG('c', [S('payload', 'S', 'env'), S('n', 'N', 'env'), S('b', 'B', 'env'), S('j', 'J', 'env'), S('bin', 'BIN', 'env'),
        S('ref', 'REF', 'env'), S('sub', 'SUB', 'env'), S('missing', 'NOPE', 'env')], ['h1']), H('h1')],
[R('c', {})], { expectCount: 1, tabEnv: [
    { name: 'S', value: 'text', type: 'str' }, { name: 'N', value: '1.5', type: 'num' }, { name: 'B', value: 'true', type: 'bool' },
    { name: 'J', value: '{"a":[1,null]}', type: 'json' }, { name: 'BIN', value: '[1,2]', type: 'bin' },
    { name: 'REF', value: 'S', type: 'env' }, { name: 'SUB', value: '${S}-${N}-${NOPE}', type: 'env' }] });
mk('env', 'invalid-json', 'an invalid json env value is reported and leaves the variable unset', [
    CHG('c', [S('payload', 'BAD', 'env'), S('ok', 'OK', 'env')], ['h1']), H('h1')],
[R('c', {})], { expectCount: 1, tabEnv: [{ name: 'BAD', value: '{nope', type: 'json' }, { name: 'OK', value: 'fine', type: 'str' }] });
mk('env', 'subflow-instance-env', 'subflow instance env overrides template env; template env and $parent fall back', [
    SUB('sf', { env: [{ name: 'A', value: 'template', type: 'str' }, { name: 'B', value: '2', type: 'num' }, { name: 'C', value: 'T', type: 'env' }] }),
    CHG('sf-n', [S('payload', 'A', 'env'), S('b', 'B', 'env'), S('c', 'C', 'env'), S('t', 'T', 'env'), S('p', '$parent.T', 'env')], [], { z: 'sf' }),
    { id: 'i1', type: 'subflow:sf', env: [{ name: 'A', value: 'instance', type: 'str' }], wires: [['h1']] },
    { id: 'i2', type: 'subflow:sf', wires: [['h1']] }, H('h1')],
[R('i1', {}), R('i2', {})], { expectCount: 2, tabEnv: [{ name: 'T', value: 'tab', type: 'str' }] });

// context: store syntax, nested paths, delete, $parent in subflows
mk('context', 'store-syntax-and-paths', 'context keys with #:(store):: prefix, nested paths and delete', [
    CHG('w', [S('#:(memory)::a.b', 'payload', 'msg', 'flow'), S('arr[1]', '7', 'num', 'global'), { t: 'delete', p: 'gone', pt: 'flow' }], ['r']),
    CHG('r', [S('payload', 'a', 'flow'), S('ab', '#:(memory)::a.b', 'flow'), S('arr', 'arr', 'global'), S('gone', 'gone', 'flow')], ['h1']),
    H('h1')],
[R('w', { payload: { x: 1 } })], { expectCount: 1 });
mk('context', 'subflow-parent', 'subflow nodes reach the parent flow context with $parent', [
    CHG('w', [S('k', 'payload', 'msg', 'flow')], ['i1']),
    SUB('sf'), CHG('sf-n', [S('payload', '$parent.k', 'flow'), S('own', 'k', 'flow'), S('$parent.fromsf', 'yes', 'str', 'flow')], [], { z: 'sf' }),
    { id: 'i1', type: 'subflow:sf', wires: [['r']] },
    CHG('r', [S('back', 'fromsf', 'flow')], ['h1']), H('h1')],
[R('w', { payload: 'tab value' })], { expectCount: 1 });

// debug sidebar output (captureDebug): encodeObject formats, property selection, truncation, status types
const DBG = (id, extra = {}) => Object.assign({ id, type: 'debug', name: '', active: true, tosidebar: true, console: false, tostatus: false, complete: 'payload', targetType: 'msg', statusVal: '', statusType: 'auto', wires: [] }, extra);
mk('debug', 'sidebar-types', 'debug sidebar messages for strings, numbers, booleans, null, objects, arrays, buffers and missing properties', [
    DBG('d1'), CHG('mkbuf', [S('payload', '[1,2,255]', 'bin')], ['d1']), CHG('done', [S('payload', 'end', 'str')], ['h1']), H('h1')],
['text', 1.5, true, null, { a: { b: [1, 'x'] } }, [1, 'two', { three: 3 }]].map(v => R('d1', { payload: v }))
    .concat([R('d1', { topic: 'no payload' }), R('mkbuf', {}), W(20), R('done', {})]),
{ captureDebug: true, expectCount: 1 });
mk('debug', 'sidebar-properties', 'complete message, nested property and named debug in a subflow', [
    DBG('dm', { complete: 'true', name: 'whole' }), DBG('dp', { complete: 'payload.deep.x' }), DBG('dt', { complete: 'topic', targetType: 'msg' }),
    SUB('sf'), Object.assign(DBG('sf-n', { name: 'in subflow' }), { z: 'sf' }), { id: 'i1', type: 'subflow:sf', wires: [[]] },
    CHG('done', [S('payload', 'end', 'str')], ['h1']), H('h1')],
[R('dm', { payload: 1, topic: 't' }), R('dp', { payload: { deep: { x: [1, 2] } } }), R('dt', { topic: 'the topic' }), R('i1', { payload: 'sub' }), W(20), R('done', {})],
{ captureDebug: true, expectCount: 1 });
mk('debug', 'sidebar-truncation', 'debugMaxLength truncates long strings, arrays, buffers and nested values', [
    DBG('d1'), CHG('mkbuf', [S('payload', '[1,2,3,4,5,6,7,8,9,10,11,12]', 'bin')], ['d1']), CHG('done', [S('payload', 'end', 'str')], ['h1']), H('h1')],
[R('d1', { payload: 'abcdefghijklmnopqrstuvwxyz' }), R('d1', { payload: [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12] }),
    R('d1', { payload: { long: 'abcdefghijklmnopqrstuvwxyz', list: [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12] } }), R('mkbuf', {}), W(20), R('done', {})],
{ captureDebug: true, expectCount: 1, settings: { debugMaxLength: 10 } });
mk('debug', 'status-types', 'debug status: counter, msg property, status object and error message', [
    // named: Node-RED's debug node keeps an empty name in msg.status.source (COMPATIBILITY)
    DBG('dc', { name: 'count', tosidebar: false, tostatus: true, statusType: 'counter' }),
    DBG('dm', { name: 'topic', tosidebar: false, tostatus: true, statusType: 'msg', statusVal: 'topic' }),
    DBG('do', { name: 'auto', tosidebar: false, tostatus: true, statusType: 'auto', complete: 'payload' }),
    { id: 'st', type: 'status', scope: null, wires: [['h1']] }, H('h1')],
[R('dc', { payload: 1 }), R('dc', { payload: 2 }), R('dm', { topic: 'a topic that is longer than thirty-two characters' }),
    R('do', { payload: { fill: 'green', shape: 'dot', text: 'from object' } }), R('do', { payload: 'x', error: { message: 'boom' } }),
    R('do', { payload: 'x', status: { fill: 'yellow', text: 'from msg.status' } })],
{ expectCount: 5, note: 'the counter status shows the last count only' });

// inject: errors
mk('inject', 'errors', 'an invalid json property is reported; a too long repeat interval is reported', [
    { id: 'in', type: 'inject', props: [{ p: 'payload', v: '{bad', vt: 'json' }, { p: 'topic', v: 't', vt: 'str' }], repeat: '', crontab: '', once: false, wires: [['h1']] },
    { id: 'long', type: 'inject', props: [{ p: 'payload', v: 'x', vt: 'str' }], repeat: '2147484', crontab: '', once: false, wires: [['h1']] },
    { id: 'c1', type: 'catch', scope: ['in'], uncaught: false, wires: [['h2']] }, H('h1'), H('h2')],
[R('in', {})], { expectCount: 1 });

// split / join / sort / batch: buffers, resets, overflow
mk('split', 'buffers', 'split buffers by bin and str delimiter and by length, also streaming', [
    CHG('b1', [S('payload', '[97,0,98,99,0,100]', 'bin')], ['sb']), SPLIT('sb', { splt: '[0]', spltType: 'bin' }, ['h1']),
    CHG('b2', [S('payload', '[97,44,98,44,99]', 'bin')], ['ss']), SPLIT('ss', { splt: ',', spltType: 'str' }, ['h2']),
    CHG('b3', [S('payload', '[1,2,3,4,5]', 'bin')], ['sl']), SPLIT('sl', { splt: '2', spltType: 'len' }, ['h3']),
    CHG('b4', [S('payload', '[1,2,3]', 'bin')], ['st']), SPLIT('st', { splt: '2', spltType: 'len', stream: true }, ['h4']),
    CHG('b5', [S('payload', '[97,10,98]', 'bin')], ['sd']), SPLIT('sd', { splt: '\\n', spltType: 'str', stream: true }, ['h5']),
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5')],
[R('b1', {}), R('b2', {}), R('b3', {}), R('b4', {}), R('b4', {}), R('b5', {}), R('b5', {})],
{ note: 'parts.id values are random; compare them up to consistent renaming' });
mk('join', 'edge-cases', 'reset, restartTimeout, missing property/key, auto mode without parts, buffer and full-message joins', [
    JOIN('jr', { count: '3' }, ['h1']), JOIN('jt', { count: '', timeout: '0.2' }, ['h2']),
    JOIN('jk', { build: 'object', key: 'topic', count: '2' }, ['h3']), JOIN('ja', { mode: 'auto' }, ['h4']),
    CHG('mkb', [S('payload', '[1,2]', 'bin')], ['jb']), JOIN('jb', { build: 'buffer', count: '2', joiner: '[0]', joinerType: 'bin' }, ['h5']),
    JOIN('jf', { propertyType: 'full', build: 'array', count: '2' }, ['h6']), JOIN('jp', { property: 'nope.deeper', count: '1' }, ['h7']),
    H('h1'), H('h2'), H('h3'), H('h4'), H('h5'), H('h6'), H('h7')],
[R('jr', { payload: 1 }), R('jr', { reset: true }), R('jr', { payload: 2 }), R('jr', { payload: 3 }), R('jr', { payload: 4 }),
    R('jt', { payload: 'a' }), W(100), R('jt', { payload: 'b', restartTimeout: true }),
    R('jk', { payload: 1 }), R('jk', { payload: 2, topic: 'k' }), R('jk', { payload: 3, topic: 'l' }),
    R('ja', { payload: 'no parts' }), R('mkb', {}), R('mkb', {}), R('jf', { payload: 1, topic: 'a' }), R('jf', { payload: 2, topic: 'b' }),
    R('jp', { payload: 'x' }), W(300)],
{ timeoutMs: 700 });
mk('sort', 'edge-cases', 'sort arrays with undefined/mixed values and long arrays, sequence overflow', [
    SORT('sa', {}, ['h1']), SORT('sn', { as_num: true }, ['h2']),
    SPLIT('sp', {}, ['ss']), SORT('ss', { targetType: 'seq', seqKey: 'payload', seqKeyType: 'msg' }, ['h3']),
    H('h1'), H('h2'), H('h3')],
[R('sa', { payload: [3, null, 'b', 1, 'a', 2] }), R('sn', { payload: ['12', '3', '-1', '100', '7', '8', '9', '10', '11', '0', '5', '4.5'] }),
    R('sp', { payload: 'c\nb\na' })],
{ settings: { nodeMessageBufferMaxLength: 2 }, note: 'the 3-message sequence exceeds nodeMessageBufferMaxLength (error)' });
mk('batch', 'reset-and-overflow', 'msg.reset clears count/interval/concat batches; overflow errors', [
    BATCH('bc', { count: 3 }, ['h1']), BATCH('bo', { count: 5 }, ['h2']),
    BATCH('bk', { mode: 'concat', topics: [{ topic: 'a' }, { topic: 'b' }] }, ['h3']), H('h1'), H('h2'), H('h3')],
[R('bc', { payload: 1 }), R('bc', { reset: true }), R('bc', { payload: 2 }), R('bc', { payload: 3 }), R('bc', { payload: 4 }),
    R('bo', { payload: 1 }), R('bo', { payload: 2 }), R('bo', { payload: 3 }),
    R('bk', { payload: 'no parts', topic: 'a' }), R('bk', { reset: true })],
{ settings: { nodeMessageBufferMaxLength: 2 } });

// typed input `date` with moment formats at a fixed time (case fields now + timeZone)
const DATE_FORMATS = ['YYYY-MM-DD HH:mm:ss.SSS', 'Y YY YYYYY YYYYYY y yyyy yo', 'M Mo MMM MMMM Q Qo', 'D Do DD DDD DDDo DDDD',
    'd do dd ddd dddd e E', 'w wo ww W Wo WW gg gggg ggggg GG GGGG GGGGG', 'H HH h hh k kk a A', 'm mm s ss S SS SSS SSSS SSSSSSSSS',
    'Z ZZ X x', 'LT LTS L LL LLL LLLL l ll lll llll', '[Today is] dddd [[x]] \\Y', 'NNNNN NNNN N', 'zz z', 'hmm hmmss Hmm Hmmss'];
for (const [name, now] of [['summer-saturday', Date.UTC(2024, 5, 15, 12, 34, 56, 789)], ['new-year-week-53', Date.UTC(2021, 0, 3, 0, 5, 9, 7)], ['last-minute-of-month', Date.UTC(2023, 10, 30, 23, 59, 59, 0)]]) {
    mk('date', `formats-${name}`, `typed input date: timestamp, iso, object and moment formats at ${new Date(now).toISOString()} (UTC)`, [
        CHG('c', [S('payload', '', 'date'), S('iso', 'iso', 'date'), S('obj', 'object', 'date')]
            .concat(DATE_FORMATS.map((f, i) => S(`f${i}`, f, 'date'))), ['h1']),
        { id: 'in', type: 'inject', props: [{ p: 'payload', v: 'dddd, MMMM Do YYYY', vt: 'date' }, { p: 'ts', v: '', vt: 'date' }], repeat: '', crontab: '', once: false, wires: [['h1']] },
        H('h1')],
    [R('c', {}), R('in', {})], { expectCount: 2, now, timeZone: 'UTC' });
}

// http request: multipart, timeouts, overrides, chaining, URL credentials/encoding, cookie jar
mk('http-request', 'multipart', 'multipart/form-data payload: strings, buffers, files with options, numbers and objects', [
    CHG('mk', [S('payload', '{"field":"text value","num":5,"obj":{"a":1},"skip":null,"file":{"value":"","options":{"filename":"a.txt","contentType":"text/plain"}},"plain":{"value":"no options"}}', 'json'),
        S('payload.file.value', '[104,105]', 'bin'), S('payload.raw', '[0,255]', 'bin'), S('headers', '{"content-type":"multipart/form-data"}', 'json')], ['mp']),
    HR('mp', { method: 'POST', url: `${HTTP}/multipart`, ret: 'obj' }, ['strip']),
    CHG('strip', [{ t: 'delete', p: 'headers', pt: 'msg' }, { t: 'delete', p: 'responseUrl', pt: 'msg' }], ['h1']), H('h1')],
[R('mk', {})], httpOpts(1));
mk('http-request', 'timeouts-and-overrides', 'msg.requestTimeout (timeout, NaN, negative), msg.method/msg.url overrides, invalid transport', [
    HR('to', { url: `${HTTP}/slow` }, ['h1']), HR('ok', { url: `${HTTP}/text` }, ['h1']),
    HR('ov', { method: 'GET', url: `${HTTP}/echo`, ret: 'obj' }, ['h1']), HR('ftp', { url: 'ftp://127.0.0.1/file' }, ['h1']),
    { id: 'st', type: 'status', scope: ['ftp'], wires: [['h2']] }, H('h1'), H('h2')],
[R('to', { requestTimeout: 100 }), A(1), R('ok', { requestTimeout: 'abc' }), A(2), R('ok', { requestTimeout: -1 }), A(3),
    R('ov', { method: 'POST', url: `${HTTP}/text`, payload: 'p' }), A(4), R('ftp', {})],
httpOpts(6, { note: 'warnings (nooverride, timeout-isnan/-isnegative, invalid-transport) are not captured; the status is' }));
mk('http-request', 'chained-and-cookies', 'a response message reused for the next request drops its headers; msg.cookies and a cookie header', [
    HR('first', { url: `${HTTP}/json`, ret: 'obj' }, ['second']), HR('second', { url: `${HTTP}/echo`, ret: 'obj' }, ['h1']),
    HR('ck', { url: `${HTTP}/echo`, ret: 'obj' }, ['h1']), H('h1')],
[R('first', {}), A(1), R('ck', { cookies: { plain: 'v 1', obj: { value: 'a=b' }, raw: { value: 'a%20b', encode: false }, gone: null }, headers: { cookie: 'fromheader=1' } }), A(2),
    R('ck', { cookies: { bad: { value: 'a b', encode: false } } })],
httpOpts(0, { timeoutMs: 1500, note: 'the last cookie value is invalid without encoding: node error, no message' }));
mk('http-request', 'url-credentials-and-encoding', 'user:password in the URL, non-ASCII/space/invalid escapes in the URL, POST redirect becomes GET', [
    HR('cred', { url: 'http://u:p@127.0.0.1:18321/basic' }, ['h1']), HR('enc', { ret: 'obj' }, ['h1']),
    HR('pr', { method: 'POST', url: `${HTTP}/redirect` }, ['h1']), HR('qs', { url: `${HTTP}/echo?fixed=1`, paytoqs: 'query', ret: 'obj' }, ['h1']), H('h1')],
[R('cred', {}), A(1), R('enc', { url: `${HTTP}/echo?q=a b&u=ü&bad=%zz&ok=%41#frag` }), A(2), R('pr', { payload: 'body' }), A(3),
    R('qs', { payload: { arr: [1, 'two'], nested: { k: 'v' }, empty: '', sp: 'a b&c' } })],
httpOpts(4));
mk('http-request', 'cookie-jar', 'cookies set on a redirect are sent on: expired, Max-Age=0 and past RFC 850 dates are dropped', [
    HR('cj', { url: `${HTTP}/cookies`, ret: 'obj' }, ['h1']), H('h1')],
[R('cj', {})], httpOpts(1));

// context stores from settings.contextStorage: memory alias, localfilesystem with and without cache
const STORES = { contextStorage: { default: 'mem', mem: { module: 'memory' }, file: { module: 'localfilesystem', config: { dir: '<tmp>', cache: false } },
    cached: { module: 'localfilesystem', config: { dir: '<tmp>/cached', cache: true, flushInterval: 1 } } } };
const storeFlow = name => [
    CHG('w', [S('#:(file)::a.b', 'payload', 'msg', 'flow'), S('#:(file)::g', '5', 'num', 'global'), S('#:(cached)::k', 'payload', 'msg', 'flow'),
        S('#:(file)::gone', 'x', 'str', 'flow'), { t: 'delete', p: '#:(file)::gone', pt: 'flow' }, S('d', 'default store', 'str', 'flow'),
        S('#:(nope)::u', 'unknown store', 'str', 'flow')], []),
    CHG('r', [S('a', '#:(file)::a', 'flow'), S('ab', '#:(file)::a.b.x', 'flow'), S('g', '#:(file)::g', 'global'), S('k', '#:(cached)::k', 'flow'),
        S('gone', '#:(file)::gone', 'flow'), S('d', '#:(mem)::d', 'flow'), S('u', 'u', 'flow'), S('missing', '#:(file)::missing', 'flow')], ['h1'], { name }),
    H('h1')];
mk('context', 'configured-stores', 'memory default alias and localfilesystem stores (with and without cache) across a full deploy', storeFlow('r1'),
    [R('w', { payload: { x: 1 } }), W(100), DEP(storeFlow('r2'), 'full'), R('r', {})], { expectCount: 1, settings: STORES, timeoutMs: 2000 });

mk('debug', 'sidebar-special-values', 'debug sidebar: NaN/Infinity, a Date and buffers inside objects (truncated)', [
    // a top-level Date is shown as Date#toString() in the process time zone, which the timeZone field cannot set for
    // the JVM test process (the runtime's zone is a test seam; in production both are the system zone): ISO inside
    DBG('d1'),
    CHG('nan', [S('payload', 'NaN', 'num')], ['d1']),
    CHG('obj', [S('payload', '{}', 'json'), S('payload.nan', 'NaN', 'num'), S('payload.inf', 'Infinity', 'num'), S('payload.ninf', '-Infinity', 'num'),
        S('payload.buf', '[1,2,3,4,5,6,7,8,9,10,11,12]', 'bin'), S('payload.small', '[255]', 'bin'), S('payload.when', 'object', 'date'),
        S('payload.list', '[1,2,3,4,5,6,7,8,9,10,11,12]', 'json')], ['d1']),
    CHG('done', [S('payload', 'end', 'str')], ['h1']), H('h1')],
[R('nan', {}), R('obj', {}), W(20), R('done', {})],
{ captureDebug: true, expectCount: 1, settings: { debugMaxLength: 10 }, now: Date.UTC(2024, 5, 15, 12, 34, 56, 789), timeZone: 'UTC' });

mk('link', 'call-errors', 'link call: unknown dynamic target, unknown static target, links as a string', [
    { id: 'lcd', type: 'link call', links: [], linkType: 'dynamic', timeout: '1', wires: [['h1']] },
    { id: 'lcs', type: 'link call', links: ['nope'], linkType: 'static', timeout: '1', wires: [['h1']] },
    { id: 'lcstr', type: 'link call', links: 'li', linkType: 'static', timeout: '', wires: [['h1']] },
    { id: 'li', type: 'link in', name: 'target', links: [], wires: [['lo']] },
    { id: 'lo', type: 'link out', mode: 'return', links: [], wires: [] },
    { id: 'c1', type: 'catch', scope: ['lcd', 'lcs'], uncaught: false, wires: [['strip']] },
    { id: 'strip', type: 'change', rules: [{ t: 'delete', p: 'error.stack', pt: 'msg' }], wires: [['h2']] }, H('h1'), H('h2')],
[R('lcd', { payload: 'x', target: 'missing' }), R('lcs', { payload: 'y' }), R('lcstr', { payload: 'z' })], { expectCount: 3 });
mk('inject', 'once-then-repeat', 'once with onceDelay followed by the repeat interval', [
    { id: 'in', type: 'inject', props: [{ p: 'payload', v: 'tick', vt: 'str' }], repeat: '0.15', crontab: '', once: true, onceDelay: 0.05, wires: [['h1']] },
    H('h1')], [], { expectCount: 3, timeoutMs: 1000 });

// crontab firing at a fixed time 100 ms before the scheduled minute (the clock advances like the Kotlin test clock)
for (const [name, crontab, minute] of [['every-minute', '* * * * *', 0], ['interval-range', '*/5 * * * *', 4], ['list-of-times', '01,16,31,46 * * * *', 0]]) {
    // no hour/day fields and minute lists that also match at :30/:45 zone offsets: the Kotlin cron uses the system
    // zone (like Node-RED's process zone), which timeZone cannot set for the JVM
    mk('inject', `crontab-fires-${name}`, `crontab "${crontab}" fires at the next matching minute`, [
        { id: 'in', type: 'inject', props: [{ p: 'payload', v: 'cron', vt: 'str' }], repeat: '', crontab, once: false, wires: [['h1']] },
        H('h1')], [], { expectCount: 1, timeoutMs: 1500, now: Date.UTC(2024, 5, 15, 12, minute, 59, 900), nowAdvances: true, timeZone: 'UTC' });
}

// ------------------------------------------------------------------ write
for (const { file, c } of cases) {
    if (c.expectCount === 0) delete c.expectCount;
    delete c.credentialsNote;
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify(c, null, 1) + '\n');
}
console.log(`wrote ${cases.length} gap case(s)`);
