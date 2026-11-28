// Golden files for runtime-embed's FileFlowStorage: runs Node-RED 5.0.8's own localfilesystem storage
// (flowFile + flowFilePretty, credentialSecret false = plain credentials) and prints the resulting files and the flow
// revision (storage/index.js: sha256 of JSON.stringify(flows)) as JSON.
// Usage: node tools/reference/flow-storage-fixtures.js tools/reference <tmpdir>
const path = require("path"), fs = require("fs"), crypto = require("crypto");
const REF = path.resolve(process.argv[2]);
const lfs = require(path.join(REF, "node_modules/@node-red/runtime/lib/storage/localfilesystem"));
const mockRuntime = { log: { _: () => "", info() {}, warn() {}, trace() {} } };
const flows1 = [
  { id: "t1", type: "tab", label: "Flow 1", disabled: false, info: "", env: [] },
  { id: "n1", type: "inject", z: "t1", name: "unié€ 😀 \"q\" \\ \n\t\u0001", props: [{ p: "payload" }],
    repeat: "", once: false, onceDelay: 0.1, topic: "", payload: "", payloadType: "date", x: 120.5, y: 80, wires: [["n2"]] },
  { id: "n2", type: "debug", z: "t1", active: true, complete: "false", numbers: [0, -1, 1e21, 0.000001, 1e-7, 3.14],
    nested: { a: null, b: true, c: {}, d: [] }, x: 300, y: 80, wires: [] },
];
const flows2 = [{ id: "t1", type: "tab", label: "Flow 1" }];
const creds = { n3: { user: "u", password: "p€" } };
function dump(dir) {
  const out = {};
  for (const f of fs.readdirSync(dir).sort()) {
    const p = path.join(dir, f);
    if (fs.statSync(p).isFile() && f.includes("flows")) out[f] = fs.readFileSync(p, "utf8");
  }
  return out;
}
(async () => {
  const result = {};
  for (const pretty of [true, false]) {
    const userDir = path.join(path.resolve(process.argv[3]), pretty ? "pretty" : "compact");
    fs.rmSync(userDir, { recursive: true, force: true });
    fs.mkdirSync(userDir, { recursive: true });
    await lfs.init({ userDir, flowFile: "flows.json", flowFilePretty: pretty, getUserSettings: () => ({}) }, mockRuntime);
    await lfs.saveFlows(flows1);
    await lfs.saveFlows(flows2);
    await lfs.saveCredentials(creds);
    result[pretty ? "pretty" : "compact"] = dump(userDir);
  }
  result.rev1 = crypto.createHash("sha256").update(JSON.stringify(flows1)).digest("hex");
  result.rev2 = crypto.createHash("sha256").update(JSON.stringify(flows2)).digest("hex");
  result.revEmpty = crypto.createHash("sha256").update(JSON.stringify([])).digest("hex");
  process.stdout.write(JSON.stringify(result, null, 2) + "\n");
})().catch((e) => { console.error(e); process.exit(1); });
