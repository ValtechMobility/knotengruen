// Usage: node gen.js <specDir> <mustacheModule> <outDir> <sha>
const fs = require('fs'), path = require('path');
const [specDir, mustachePath, outDir, sha] = process.argv.slice(2);
const M = require(mustachePath);
const files = ['comments', 'delimiters', 'interpolation', 'inverted', 'partials', 'sections'];
function lit(s) {
  let out = '"';
  for (const ch of s) {
    const c = ch.charCodeAt(0);
    if (ch === '\\') out += '\\\\';
    else if (ch === '"') out += '\\"';
    else if (ch === '$') out += '\\$';
    else if (ch === '\n') out += '\\n';
    else if (ch === '\r') out += '\\r';
    else if (ch === '\t') out += '\\t';
    else if (c < 0x20 || c > 0x7e) out += '\\u' + c.toString(16).padStart(4, '0');
    else out += ch;
  }
  return out + '"';
}
const summary = [];
for (const f of files) {
  const spec = JSON.parse(fs.readFileSync(path.join(specDir, f + '.json'), 'utf8'));
  const cls = f[0].toUpperCase() + f.slice(1);
  let body = '';
  let deviations = 0;
  for (const t of spec.tests) {
    let actual;
    try { M.clearCache(); actual = M.render(t.template, t.data, t.partials || {}); }
    catch (e) { actual = 'ERROR: ' + e.message; }
    const dev = actual !== t.expected;
    if (dev) deviations++;
    body += '        MustacheSpecCase(\n' +
      '            name = ' + lit(t.name) + ',\n' +
      '            data = ' + lit(JSON.stringify(t.data)) + ',\n' +
      '            template = ' + lit(t.template) + ',\n' +
      (t.partials ? '            partials = mapOf(' + Object.entries(t.partials).map(([k, v]) => lit(k) + ' to ' + lit(v)).join(', ') + '),\n' : '') +
      '            expected = ' + lit(actual) + ',\n' +
      (dev ? '            specExpected = ' + lit(t.expected) + ', // mustache.js 4.2.0 deviates from the spec\n' : '') +
      '        ),\n';
  }
  summary.push(`${f}: ${spec.tests.length} cases, ${deviations} mustache.js deviations`);
  const src = `// GENERATED from the official mustache spec — do not edit by hand.
// Source: https://github.com/mustache/spec/blob/${sha}/specs/${f}.json
// Licence: MIT, Copyright (c) 2010-2022 Mustache Contributors (see https://github.com/mustache/spec/blob/${sha}/LICENSE).
// Expected values are mustache.js 4.2.0 outputs (the version bundled with Node-RED 5.0.8);
// where they differ from the spec, \`specExpected\` records the spec's value.
package io.github.valtechmobility.knotengruen.mustache

internal object Spec${cls} {
    val cases = listOf(
${body}    )
}
`;
  fs.writeFileSync(path.join(outDir, 'Spec' + cls + '.kt'), src);
}
console.log(summary.join('\n'));
