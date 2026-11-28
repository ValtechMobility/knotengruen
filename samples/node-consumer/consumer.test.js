// Runs in a temp project where knotengruen-runtime was installed from its tarball (see run.js).
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { createRuntime } = require("knotengruen-runtime");

/** Resolves with the first `count` messages of a host channel. */
function nextMessages(channel, count) {
    return new Promise((resolve) => {
        const received = [];
        const remove = channel.on("message", (msg) => {
            received.push(msg);
            if (received.length === count) {
                remove();
                resolve(received);
            }
        });
    });
}

function withTimeout(promise, ms = 5000) {
    let timer;
    return Promise.race([
        promise,
        new Promise((_, reject) => { timer = setTimeout(() => reject(new Error(`timeout after ${ms} ms`)), ms); }),
    ]).finally(() => clearTimeout(timer));
}

test("the installed package has no dependencies", () => {
    const pkg = JSON.parse(fs.readFileSync(require.resolve("knotengruen-runtime/package.json"), "utf8"));
    assert.equal(pkg.license, "Apache-2.0");
    assert.equal(pkg.name, "knotengruen-runtime");
    // no kotlinx-datetime / @js-joda/core (time zones from JS Date and Intl)
    assert.deepEqual(Object.keys(pkg.dependencies ?? {}), []);
    assert.deepEqual(fs.readdirSync("node_modules").filter((d) => !d.startsWith(".")).sort(), ["knotengruen-runtime"]);
});

test("the type declarations expose no Ktor internals", () => {
    const dts = fs.readFileSync(require.resolve("knotengruen-runtime/knotengruen-runtime.d.ts"), "utf8");
    assert.ok(!dts.includes("io.ktor"), "io.ktor namespaces in the .d.ts");
    assert.ok(dts.includes("export declare function createRuntime"));
});

test("inject -> host out", async () => {
    const runtime = createRuntime({ logLevel: "warn" });
    try {
        const messages = nextMessages(runtime.channel("events"), 2);
        await runtime.setFlows([
            { id: "t1", type: "tab", label: "Flow 1" },
            { id: "inj", type: "inject", z: "t1", once: true, onceDelay: 0.01, repeat: "0.05",
              props: [{ p: "payload" }, { p: "topic", vt: "str" }], payload: "", payloadType: "date", topic: "tick",
              wires: [["out"]] },
            { id: "out", type: "host out", z: "t1", channel: "events", wires: [] },
        ]);
        await runtime.start();
        const [first, second] = await withTimeout(messages);
        assert.equal(first.topic, "tick");
        assert.equal(typeof first.payload, "number");
        assert.ok(second.payload >= first.payload);
        assert.notEqual(first._msgid, second._msgid);
    } finally {
        await runtime.close();
    }
});

test("host in -> switch -> host out", async () => {
    const runtime = createRuntime();
    const errors = [];
    runtime.on("uncaughtError", (e) => errors.push(e));
    try {
        await runtime.setFlows(JSON.stringify([
            { id: "t1", type: "tab" },
            { id: "in", type: "host in", z: "t1", channel: "readings", wires: [["sw"]] },
            { id: "sw", type: "switch", z: "t1", property: "payload.temp", propertyType: "msg", checkall: "false",
              rules: [{ t: "gte", v: "30", vt: "num" }, { t: "else" }], outputs: 2, wires: [["hot"], ["ok"]] },
            { id: "hot", type: "host out", z: "t1", channel: "alerts", wires: [] },
            { id: "ok", type: "host out", z: "t1", channel: "normal", wires: [] },
        ]));
        await runtime.start();
        const alerts = nextMessages(runtime.channel("alerts"), 1);
        const normal = nextMessages(runtime.channel("normal"), 2);
        const readings = runtime.channel("readings");
        assert.equal(await readings.send({ payload: { temp: 21 } }), 1);
        assert.equal(await readings.send({ payload: { temp: 35 }, raw: Buffer.from("x") }), 1);
        assert.equal(await readings.send({ payload: { temp: 18 } }), 1);
        const [alert] = await withTimeout(alerts);
        assert.equal(alert.payload.temp, 35);
        assert.ok(Buffer.isBuffer(alert.raw));
        assert.deepEqual((await withTimeout(normal)).map((m) => m.payload.temp), [21, 18]);
        assert.deepEqual(errors, []);
        const { flows, rev } = await runtime.getFlows();
        assert.equal(flows.length, 5);
        assert.match(rev, /^[0-9a-f]{64}$/);
    } finally {
        await runtime.close();
    }
    assert.equal(runtime.state, "closed");
});

test("flows with unknown node types are rejected", async () => {
    const runtime = createRuntime();
    try {
        await assert.rejects(runtime.setFlows([{ id: "x", type: "mqtt in", wires: [] }]), (e) => {
            assert.ok(e instanceof Error);
            assert.equal(e.code, "MISSING_TYPES");
            assert.deepEqual(e.types, ["mqtt in"]);
            return true;
        });
    } finally {
        await runtime.close();
    }
});
