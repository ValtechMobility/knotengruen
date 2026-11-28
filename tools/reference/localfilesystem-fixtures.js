const path = require("path"), fs = require("fs");
const REF = process.argv[2];
const LFS = require(path.join(REF, "node_modules/@node-red/runtime/lib/nodes/context/localfilesystem.js"));
function dump(dir) {
  const out = {};
  (function walk(d, rel) {
    if (!fs.existsSync(d)) return;
    for (const f of fs.readdirSync(d).sort()) {
      const p = path.join(d, f), r = rel ? rel + "/" + f : f;
      if (fs.statSync(p).isDirectory()) walk(p, r); else out[r] = fs.readFileSync(p, "utf8");
    }
  })(dir, "");
  return out;
}
function p(fn) { return new Promise((res, rej) => fn((e) => e ? rej(e) : res())); }
async function ops(ctx) {
  const set = (s, k, v) => ctx.cache ? Promise.resolve(ctx.set(s, k, v)) : p(cb => ctx.set(s, k, v, cb));
  await set("global", "foo", "bar");
  await set("global", "num", 42);
  await set("flow1", "obj", { a: 1, b: [1, 2.5, -3, 1e21, 0.000001, 1e-7], c: { d: null, e: true, f: false }, empty: {}, emptyArr: [] });
  await set("flow1", "str", "quote\" backslash\\ nl\n tab\t unié€ 😀 ctrl\u0001");
  await set("flow1", "nested.deep.value", "x");
  await set("n1:flow1", "date", new Date(Date.UTC(2024, 0, 2, 3, 4, 5, 6)));
  await set("n1:flow1", "buf", Buffer.from([1, 2, 255]));
  await set("n1:flow1", "arr", [[1, 2], [{ x: "y" }], null, "s"]);
  const circ = { name: "c", list: [1] }; circ.self = circ; circ.list.push(circ);
  await set("n2:flow2", "circ", circ);
  await set("n2:flow2", "other", 1);
  await set("n2:flow2", "other", undefined);
}
(async () => {
  const base = process.argv[3];
  const result = {};
  for (const mode of ["nocache", "cache"]) {
    const dir = path.join(base, mode);
    fs.rmSync(dir, { recursive: true, force: true });
    const ctx = LFS({ dir, cache: mode === "cache", flushInterval: 30 });
    await ctx.open();
    await ops(ctx);
    await ctx.close();
    result[mode] = dump(path.join(dir, "context"));
  }
  // clean quirk with pending writes
  {
    const dir = path.join(base, "cleanquirk");
    fs.rmSync(dir, { recursive: true, force: true });
    const ctx = LFS({ dir, cache: true });
    await ctx.open();
    ctx.set("n1:flow1", "a", 1); ctx.set("n2:flow1", "b", 2); ctx.set("flowX", "c", 3);
    await ctx.clean(["flow1", "n1"]);
    await ctx.close();
    result.cleanquirk = dump(path.join(dir, "context"));
  }
  console.log(JSON.stringify(result, null, 2));
})().catch(e => { console.error(e); process.exit(1); });
