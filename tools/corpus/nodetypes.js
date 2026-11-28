'use strict';
// Classification of Node-RED 5.0.8 core node types for the corpus tools.
const IN_SCOPE = new Set([
    'inject', 'debug', 'complete', 'catch', 'status', 'link in', 'link out', 'link call', 'comment', 'junction',
    'group', 'unknown', 'global-config',
    'switch', 'change', 'range', 'template', 'delay', 'trigger', 'rbe',
    'http request',
    'split', 'join', 'sort', 'batch',
]);
// Structural types that are not nodes of their own.
const STRUCTURAL = new Set(['tab', 'subflow']);
// Deferred core node types -> feature label used in the matrix.
const DEFERRED = {
    'function': 'function', 'exec': 'exec',
    'mqtt in': 'network', 'mqtt out': 'network', 'mqtt-broker': 'network',
    'http in': 'network', 'http response': 'network', 'http proxy': 'network', 'tls-config': 'network',
    'websocket in': 'network', 'websocket out': 'network', 'websocket-listener': 'network', 'websocket-client': 'network',
    'tcp in': 'network', 'tcp out': 'network', 'tcp request': 'network', 'udp in': 'network', 'udp out': 'network',
    'csv': 'parsers', 'html': 'parsers', 'json': 'parsers', 'xml': 'parsers', 'yaml': 'parsers',
    'file': 'storage', 'file in': 'storage', 'watch': 'storage',
};
function classify(type) {
    if (STRUCTURAL.has(type) || /^subflow:/.test(type)) return 'structural';
    if (IN_SCOPE.has(type)) return 'in-scope';
    if (DEFERRED[type]) return 'deferred';
    return 'contrib';
}
module.exports = { IN_SCOPE, STRUCTURAL, DEFERRED, classify };
