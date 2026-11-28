#!/usr/bin/env node
// Deterministic local HTTP server used by the `http request` conformance cases
// (conformance/cases/corpus/gaps/http-request/*, field "requires": "http-test-server").
// Start it before generating goldens for those cases:
//   node tools/corpus/http-test-server.js &      (listens on 127.0.0.1:18321, or $PORT)
// The KMP testkit must provide an equivalent server with the same responses.
//
// Responses never contain a Date header, so goldens are stable. Endpoints:
//   ANY  /echo[?q]      200 application/json {method, path, query, contentType, body, headers:{selected}}
//   GET  /text          200 text/plain "hello world"
//   GET  /json          200 application/json {"a":1,"b":[true,null,"x"]}
//   GET  /bin           200 application/octet-stream bytes 00 01 02 ff
//   GET  /status/<n>    <n> text/plain "status <n>"
//   GET  /redirect      302 -> /text
//   GET  /cookie        200 text/plain "ok", Set-Cookie: session=abc; Path=/
//   GET  /basic         200 if Authorization is Basic dTpw (u:p), else 401 with WWW-Authenticate Basic
//   GET  /bearer        200 if Authorization is "Bearer tok123", else 401
//   GET  /digest        401 Digest challenge; 200 once an Authorization: Digest username="u" header is sent
//   POST /multipart     200 application/json {contentType (without parameters), parts:[{name, filename,
//                       contentType, body (hex)}]}: the multipart body parsed, so the random boundary does not matter
//   GET  /slow          200 text/plain "slow" after 500 ms (request timeouts)
//   GET  /cookies       302 -> /echo with Set-Cookie: valid, expired (Expires in the past, RFC 850 date, Max-Age=0)
//                       and session cookies (the cookie jar's expiry handling decides what /echo receives)
//
// HTTPS (cases with "requires": "https-test-server"): with TLS_CERT and TLS_KEY (PEM file paths) set, the same
// endpoints are also served over HTTPS on 127.0.0.1:18322 (or $HTTPS_PORT). Use the test-only certificates and
// let the reference trust the test-only CA for that run only:
//   TLS_CERT=nodes-network/src/commonTest/testcerts/test-server-cert.pem \
//   TLS_KEY=nodes-network/src/commonTest/testcerts/test-server-key.pem node tools/corpus/http-test-server.js &
//   NODE_EXTRA_CA_CERTS=nodes-network/src/commonTest/testcerts/test-ca.pem node tools/reference/golden.js <dir>
'use strict';
const http = require('http');
const https = require('https');
const fs = require('fs');

const PORT = Number(process.env.PORT || 18321);
const ECHO_HEADERS = ['content-type', 'authorization', 'accept', 'x-custom', 'x-msg-header', 'cookie', 'content-length'];
const COOKIES = ['valid=1; Expires=Wed, 21 Oct 2099 07:28:00 GMT; Path=/', 'expired=2; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/',
    'rfc850=3; Expires=Sunday, 06-Nov-94 08:49:37 GMT; Path=/', 'maxage0=4; Max-Age=0; Path=/', 'session=5; Path=/',
    'future850=6; Expires=Friday, 31-Dec-99 23:59:59 GMT; Path=/', 'maxage=7; Max-Age=3600; Path=/'];

function send(res, status, type, body, extra = {}) {
    const buf = Buffer.isBuffer(body) ? body : Buffer.from(body);
    res.sendDate = false;
    res.writeHead(status, Object.assign({ 'Content-Type': type, 'Content-Length': buf.length, 'Connection': 'close' }, extra));
    res.end(buf);
}

function handler(req, res) {
    const chunks = [];
    req.on('data', c => chunks.push(c));
    req.on('end', () => {
        const url = new URL(req.url, 'http://127.0.0.1');
        const auth = req.headers.authorization || '';
        const p = url.pathname;
        if (p === '/echo') {
            const headers = {};
            for (const h of ECHO_HEADERS) if (req.headers[h] !== undefined) headers[h] = req.headers[h];
            return send(res, 200, 'application/json', JSON.stringify({
                method: req.method, path: p, query: Object.fromEntries(url.searchParams), contentType: req.headers['content-type'] || null,
                body: Buffer.concat(chunks).toString('utf8'), headers,
            }));
        }
        if (p === '/multipart') {
            const ct = req.headers['content-type'] || '';
            const bm = /boundary=(?:"([^"]+)"|([^;]+))/.exec(ct);
            const parts = [];
            if (bm) {
                const body = Buffer.concat(chunks).toString('latin1');
                for (const seg of body.split('--' + (bm[1] || bm[2])).slice(1)) {
                    if (seg.startsWith('--')) break;
                    const s = seg.replace(/^\r\n/, '').replace(/\r\n$/, '');
                    const i = s.indexOf('\r\n\r\n');
                    if (i < 0) continue;
                    const h = {};
                    for (const line of s.slice(0, i).split('\r\n')) {
                        const k = line.indexOf(':');
                        h[line.slice(0, k).toLowerCase()] = line.slice(k + 1).trim();
                    }
                    const cd = h['content-disposition'] || '';
                    const name = /(?:^|;)\s*name="([^"]*)"/.exec(cd);
                    const filename = /(?:^|;)\s*filename="([^"]*)"/.exec(cd);
                    parts.push({ name: name ? name[1] : null, filename: filename ? filename[1] : null,
                        contentType: h['content-type'] || null, body: Buffer.from(s.slice(i + 4), 'latin1').toString('hex') });
                }
            }
            return send(res, 200, 'application/json', JSON.stringify({ contentType: ct.split(';')[0], parts }));
        }
        if (p === '/slow') return setTimeout(() => send(res, 200, 'text/plain', 'slow'), 500);
        if (p === '/cookies') {
            return send(res, 302, 'text/plain', 'moved', { Location: '/echo', 'Set-Cookie': COOKIES });
        }
        if (p === '/text') return send(res, 200, 'text/plain; charset=utf-8', 'hello world');
        if (p === '/json') return send(res, 200, 'application/json', '{"a":1,"b":[true,null,"x"]}');
        if (p === '/bin') return send(res, 200, 'application/octet-stream', Buffer.from([0, 1, 2, 255]));
        const m = /^\/status\/(\d{3})$/.exec(p);
        if (m) return send(res, Number(m[1]), 'text/plain', 'status ' + m[1]);
        if (p === '/redirect') return send(res, 302, 'text/plain', 'moved', { Location: '/text' });
        if (p === '/cookie') return send(res, 200, 'text/plain', 'ok', { 'Set-Cookie': 'session=abc; Path=/' });
        if (p === '/basic') {
            return auth === 'Basic ' + Buffer.from('u:p').toString('base64')
                ? send(res, 200, 'text/plain', 'basic ok')
                : send(res, 401, 'text/plain', 'unauthorised', { 'WWW-Authenticate': 'Basic realm="test"' });
        }
        if (p === '/bearer') return auth === 'Bearer tok123' ? send(res, 200, 'text/plain', 'bearer ok') : send(res, 401, 'text/plain', 'unauthorised');
        if (p === '/digest') {
            return /^Digest .*username="u"/.test(auth)
                ? send(res, 200, 'text/plain', 'digest ok')
                : send(res, 401, 'text/plain', 'unauthorised', { 'WWW-Authenticate': 'Digest realm="test", qop="auth", nonce="abc123", opaque="xyz"' });
        }
        return send(res, 404, 'text/plain', 'not found');
    });
}

http.createServer(handler).listen(PORT, '127.0.0.1', () => console.log(`http-test-server listening on 127.0.0.1:${PORT}`));
if (process.env.TLS_CERT && process.env.TLS_KEY) {
    const HTTPS_PORT = Number(process.env.HTTPS_PORT || 18322);
    https.createServer({ cert: fs.readFileSync(process.env.TLS_CERT), key: fs.readFileSync(process.env.TLS_KEY) }, handler)
        .listen(HTTPS_PORT, '127.0.0.1', () => console.log(`http-test-server listening on https://127.0.0.1:${HTTPS_PORT}`));
}
// Started by a test harness (e.g. conformance-tests/build.gradle.kts): exit as soon as the parent closes our stdin,
// so the server never outlives a crashed or killed build.
if (process.env.EXIT_ON_STDIN_END) {
    process.stdin.on('end', () => process.exit(0));
    process.stdin.on('error', () => process.exit(0));
    process.stdin.resume();
}
