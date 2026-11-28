# 093 — Node.js facade: `createRuntime({ httpTransport })`

- **Status:** deferred (dropped for now)
- **Branch:** task/093-node-http-transport-option
- **Spec:** network (R-NETWORK-17..19), host-node
- **Source:** maintainers (public `HttpTransport`, R-NETWORK-17..19)

## Tasks
1. `host-node-runtime`'s `createRuntime` options get `httpTransport`: an async JS function
   `(request) => Promise<response>` mapped to the public `HttpTransport` (request: method, url, headers as
   `[name, value][]`, body as `Uint8Array | null`, timeoutMillis; response: status, headers, body), so a Node.js host
   can rewrite, abort (reject with an error carrying `code`) or answer requests like a Kotlin host. Cancellation:
   pass an `AbortSignal`. Default = the built-in Node `http`/`https` transport.
2. TypeScript definitions, consumer test in the packed npm package, `docs/user/nodejs.md`.

## Gate
The full gate block.

## Log
