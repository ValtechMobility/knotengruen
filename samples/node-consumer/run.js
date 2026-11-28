#!/usr/bin/env node
// Installs the packed tarball into a fresh temp project (like applications would) and runs consumer.test.js there with
// Node's built-in test runner, then type-checks consumer-types.ts against the package's .d.ts (if a tsc path is given).
// (The knotengruen-admin package and its admin.test.js are parked on a separate branch.)
// Usage: node run.js <knotengruen-runtime.tgz> [path/to/typescript/bin/tsc]
"use strict";
const { execFileSync } = require("node:child_process");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");

const [runtimeTgz, tsc] = process.argv.slice(2).map((p) => path.resolve(p));
if (!runtimeTgz || !fs.existsSync(runtimeTgz)) {
    console.error(`usage: node run.js <runtime.tgz> [tsc]; missing ${runtimeTgz}`);
    process.exit(2);
}

function inTempProject(tarballs, files, body) {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), "knotengruen-consumer-"));
    const run = (cmd, args) => execFileSync(cmd, args, { cwd: dir, stdio: "inherit" });
    try {
        fs.writeFileSync(path.join(dir, "package.json"), JSON.stringify({ name: "consumer", private: true }));
        run("npm", ["install", "--no-audit", "--no-fund", "--no-package-lock", ...tarballs]);
        for (const f of files) fs.copyFileSync(path.join(__dirname, f), path.join(dir, f));
        body(run, dir);
    } finally {
        fs.rmSync(dir, { recursive: true, force: true });
    }
}

const test = (file) => [process.execPath, ["--test", "--test-reporter=spec", "--test-concurrency=1", file]];
let failed = false;
try {
    inTempProject([runtimeTgz], ["consumer.test.js", "consumer-types.ts"], (run, dir) => {
        run(...test("consumer.test.js"));
        if (tsc) {
            const compilerOptions = { strict: true, noEmit: true, module: "nodenext", moduleResolution: "nodenext",
                target: "es2020", lib: ["es2020", "dom"], types: [] };
            fs.writeFileSync(path.join(dir, "tsconfig.json"), JSON.stringify({ compilerOptions, files: ["consumer-types.ts"] }));
            run(process.execPath, [tsc, "-p", "tsconfig.json"]);
            console.log("consumer-types.ts: type check passed");
        }
    });
} catch (e) {
    failed = true;
    console.error(e.message);
}
process.exit(failed ? 1 : 0);
