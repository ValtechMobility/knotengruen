<!-- Generated from Node-RED 5.0.8 source by a research agent on 2026-10-17. Verify against tools/reference/node-red-src when in doubt. -->
## Node-RED 5.0.8 node-facing API reference for the Kotlin runtime

Base path: `tools/reference/node-red-src/packages/node_modules/@node-red/`. Below, `NR/` stands for that path.
- Nodes live in `NR/nodes/core/{common,function,network,sequence}/`.
- `Node.js` = `NR/runtime/lib/nodes/Node.js`
- `Flow.js`, `Subflow.js`, `Group.js`, `flows/util.js`, `flows/index.js` are in `NR/runtime/lib/flows/`.
- `util.js` = `NR/util/lib/util.js`
- `ctx/` = `NR/runtime/lib/nodes/context/`
- The `RED` object is built in `NR/registry/lib/util.js:65-133` (`createNodeApi`).

Everything below was read directly from the source. Where I'm unsure, it says so.

---
### 1. `RED.*` and node-method usage by in-scope nodes

**How the `RED` object is built** (`registry/lib/util.js:65`):
- **`RED.nodes`**: `createNode`, `getNode`, `eachNode`, `addCredentials`, `getCredentials`, `deleteCredentials` are copied from runtime.nodes. `registerType(type, ctor, opts)` and `registerSubflow` are wrapped so they pass the node-set id. `linkcallTargets` is exposed as well.
- **`RED.util`** is the `@node-red/util` util module (section 3).
- **`RED.log`** is a copy of the log module except `init`. Levels: FATAL 10, ERROR 20, WARN 30, INFO 40, DEBUG 50, TRACE 60, AUDIT 98, METRIC 99 (`util/lib/log.js:134`). Also has `addHandler(emitter)` / `removeHandler`, `log/info/warn/error/trace/debug`, and `metric()` (bool).
- **`RED.settings`** is a property-descriptor copy of runtime settings minus `init/load/reset`. Values are read-only getters (`runtime/lib/settings.js:36-48`), and `hasOwnProperty` works on them. `registerType(...,{settings:{x:{value}}})` registers per-type settings (`nodes/index.js:55`).
- **`RED.events`**: global EventEmitter.
- **`RED.hooks`**: runtime.hooks. No in-scope node calls it (httprequest's `opts.hooks` is the `got` library, not RED).
- **`RED.comms.publish(topic, data, retain)`** emits `events.emit("comms",{topic,data,retain})`.
- **`RED.library.register(type)`**.
- **`RED.httpNode`** / **`RED.httpAdmin`**: express apps. **`RED.server`**.
- **`RED.auth.needsPermission(p)`** returns middleware.
- **`RED._(key, subs)`**: i18n. If the key has no `:`, it is prefixed with `<nodeSetNamespace>:`.
- Also `RED.version`, `require`, `import`, `plugins`.

**`RED.*` calls per API (file:line):**
- **`RED.nodes.createNode(this,n)`**: all nodes.
  - Does `Node.call(node,def)`, then attaches credentials looked up by `_alias||id`.
  - Credential values get `${ENV}` mapping via `mapEnvVarProperties`.
  - If the type has a credential definition but nothing is stored, `node.credentials = {}` (`nodes/index.js:92-112`).
- **`RED.nodes.registerType`**: all nodes. If the constructor doesn't inherit Node, `util.inherits` is applied (`nodes/index.js:63`).
- **`RED.nodes.getNode(id)`** (= `flows.get`, which searches all active flows with cancelBubble):
  - inject:180, debug:259,276, link out:67 (return node), httprequest:95 (tls), 107 (proxy).
- **`RED.nodes.linkcallTargets.register/remove/getTargetNode(srcNode,target,isDynamic)`**: link:40,47,102.
  - Implemented in `nodes/index.js:202-336`.
  - Lookup order: id, then name within the same flow, then a unique name across non-subflow flows.
  - Throws "Multiple link-in nodes named" or "target link-in node '' not found".
  - The target must have `constructor.name === 'LinkInNode'`.
- **`RED.events.on/emit/removeListener("node:"+linkInId, msg)`**: link in:41,48; link out:62.
  - The emit is synchronous, with no clone.
  - Link in sets `msg._event` and calls `node.receive(msg)`.
- **`RED.comms.publish("debug", encodedMsg)`**: debug:231.
- **`RED.log.addHandler(emitter)`**, `RED.log.WARN/ERROR`: debug:236-240 (it forwards WARN/ERROR log events to the debug sidebar). `RED.log.warn`: httprequest:52.
- **`RED.httpAdmin`**:
  - `post /inject/:id` (inject:179). If `req.body.__user_inject_props__` is set it calls `node.receive(body)`, otherwise `node.receive()`.
  - `post /debug/:state`, `post /debug/:id/:state` (debug:250,270). Sets `node.active`. Responds 200 for enable, 201 for disable.
  - `get /debug/view/*` (debug:286,310).
- **`RED.auth.needsPermission("inject.write"|"debug.write")`**.
- **`RED.settings`**:
  - `debugMaxLength` (default 1000), `debugStatusLength` (32), `debugUseColors`, `editorTheme.page._.css` (debug).
  - `nodeMessageBufferMaxLength` via `hasOwnProperty`: switch:86, delay:27, split/join:284, sort:24, batch:24.
  - `httpRequestTimeout` (default 120000), `httpRequestTimingLog`, `proxyOptions`, `userDir` (httprequest).
- **`RED.library.register("templates")`**: template:223.
- **`RED._`**: inject, debug, link, switch, change, range, delay, httprequest, split, sort, batch.
- **`RED.util.*` used**:
  - `cloneMessage`: link, switch, change, delay, trigger, rbe, split, batch.
  - `getMessageProperty`: debug, change, range, trigger, rbe, split, sort.
  - `setMessageProperty`: inject (with `createMissing=true`), change, range, template, split, sort.
  - `evaluateNodeProperty`: inject, switch, change, template, trigger, httprequest, split.
  - `prepareJSONataExpression` / `evaluateJSONataExpression`: inject, debug, switch, change, split/join, sort.
  - `generateId`: switch, split, batch.
  - `parseContextStore`: change, template.
  - `normalisePropertyExpression(key,msg,true)`: change.
  - `compareObjects`: rbe.
  - `encodeObject`: debug.

**Node methods and fields used by nodes:**
- **`this.on("input", fn)`**:
  - 3-arg `(msg,send,done)`: every in-scope node except switch and rbe.
  - switch:516 and rbe:26 use legacy 1-arg `function(msg)` and call `node.send`. They never call `done`, so **'complete' nodes never fire for them**.
- **`this.on("close", fn)`**:
  - 0-arg in debug, switch, delay, trigger, sort, batch, split, link, httprequest.
  - Subflow instance nodes use `(done)`.
  - **inject overrides `InjectNode.prototype.close`** (inject:167). That bypasses `Node.close`, so close callbacks, the `removeAllListeners("input")` cleanup and context deletion all do not run.
- **`node.send(msg|array)`**: link call (`returnLinkMessage` fallback), switch, delay, rbe, batch. Every other node uses the `send` argument.
- **`node.status(obj)`**: debug, delay, trigger, httprequest.
- **`node.error(err[,msg])`**: inject, debug, link, switch, change, delay, trigger, httprequest, split, sort, batch.
- **`node.warn`**: link, switch, change, rbe, httprequest, split. **`node.log`**: debug (console), range:64, sort:253. **`node.debug`**: inject:78,83, delay:157.
- **`node.metric()`** with no args returns whether metrics are on; `metric(name,msg,value)` records one (httprequest:644-721).
- **`node.context().flow/.global .get/.set(key, store, cb)`**: change:175,262; template:140,188,207. JSONata `$flowContext` / `$globalContext` go through it too.
- **`node.receive(msg)`**: link in:38, link call → `targetNode.receive`, inject admin.
- **`node.emit("input", {})`**: inject:80,84,90 (repeat/cron/once). This **bypasses `receive()`**, so there is no `_msgid` until send.
- **Fields read**:
  - `id`, `z`, `name`, `_alias`, `_flow.path` (debug:71,82,185), `type`, `wires` (complete/status `.wires.flat()` for loopback filtering), `credentials` (httprequest).
  - Custom `returnLinkMessage(eventId,msg)` on link call.
  - `scope`, `uncaught` on catch; `scope` on status/complete. Flow.js reads these.

---
### 2. Node class (`Node.js`)

**Constructor `Node(n)` (Node.js:37-70):**
- Sets `id`, `type`, `z`, `g`. Sets `name` only if truthy, and `_alias` if present.
- `_flow`, `_module`, `_path` are **non-enumerable, writable**.
- Internal fields: `_closeCallbacks=[]`, `_inputCallback(s)`, `_expectedDoneCount=0`.
- Calls `updateWires(n.wires)`.
- `_path = flow.path + "/" + (_alias||id)` (flows/util.js:204).

**`updateWires(wires)` (:89):**
- Sets `wires` (array of arrays of ids) and `_wireCount`.
- With 0 wires, `send` becomes a NOOP. With exactly 1 output × 1 wire, `_wire = id` (fast path).

**`on(event, cb)` (:158):**
- `"close"` callbacks are pushed onto `_closeCallbacks`.
- `"input"` callbacks are stored. `_expectedDoneCount++` only if `cb.length === 3`.
- Other events go to EventEmitter.

**`_emitInput(msg)` (:201):**
- Calls `metric("receive")`, then hook `onReceive`. If the hook returns err, it calls `node.error(err)`; if it returns false, the message is dropped.
- Each handler is called as `cb(msg, send, done)`:
  - `send = (...a) => node.send(...a)`.
  - Single handler: `done = err => node._complete(msg, err)`.
  - Multiple handlers: `done` counts calls and runs `_complete` when the count `=== _expectedDoneCount`, using the err from the last call.
- A synchronous throw in a handler becomes `node.error(err, msg)`, which goes to catch routing.
- Then hook `postReceive`.
- Legacy 1/2-arg handlers simply ignore `done`, so there is no complete event.

**`_complete(msg, err)` (:132):**
- Calls `metric("done")` and hook `onComplete`.
- If `err`, it calls `this.error(err, msg)` (catch routing) and does **not** trigger complete nodes.
- Otherwise it calls `_flow.handleComplete(this, msg)`.

**`send(msg)` (:381):**
- `null`/`undefined` is a no-op. A non-object non-array logs an error ("non-message-returned").
- **Single object + `_wire` fast path:** sets `_msgid = generateId()` if missing, then `_flow.send([{msg, source{id,node,port:0}, destination{id:_wire}, cloneMessage:false}])`.
- **Otherwise**, a non-array is wrapped as `[msg]`. For output `i < wires.length`, `msg[i]` may be a single msg, an array of msgs, or null.
- Loop order is per output → per wire `j` → per msg `k`. Events are built **before** any delivery.
- **Cloning rule:** the very first send event overall has `cloneMessage:false`. Every later event has `cloneMessage:true` (fan-out and multi-port). Cloning happens later in `handlePreRoute`, and only if the destination exists.
- **`_msgid`:** `sentMessageId` is the first msg's `_msgid` (or a new id). Messages missing `_msgid` are given **that same id**.
- Non-object array elements log an error and are skipped. Extra outputs beyond `wires.length` are ignored.

**Delivery** (`Flow.send` → hooks `onSend` → `preRoute`):
- The destination is resolved with `flow.getNode(id)`. Unknown ids are silently dropped.
- Clone if flagged, then `preDeliver`, then delivery.
- Delivery is `setImmediate(receive)` unless `settings.runtimeSyncDelivery` (Flow.js:839,859).
- Then `postDeliver`.

**`receive(msg)` (:499):**
- `msg ||= {}`. Sets `_msgid` if missing, then `emit("input")`.

**`close(removed)` (:314):**
- For each close callback:
  - `length 0`: called synchronously; throws are swallowed.
  - `length 1`: called as `cb(done)`.
  - `length 2`: called as `cb(removed:boolean, done)`.
- Waits for all done callbacks (`Promise.all`), then `removeAllListeners("input")`.
- If `_context` was created: `context.delete(_alias||id, z)`. This is a no-op when a custom context store is configured.
- `stopNode` (Flow.js:768) races this against `nodeCloseTimeout` (default 15000ms). On timeout it calls `node.error("stopping-error")`.

**Logging (:509):**
- `log/warn/debug/trace(msg)` → `_flow.log({level,id,type,msg,_alias?,z?,name?})`. `Flow.log` adds `path`, and the root (`flowAPI`) calls `log.log`.
- **`error(logMessage, msg)` (:565):**
  - If `msg` is an object and `_flow` exists, it calls `handled = _flow.handleError(this, logMessage, msg)`.
  - It logs at ERROR only if not handled.
  - Without `msg` it always logs and never reaches catch.

**Other methods:**
- **`metric(event,msg,value)`:** no args returns `Log.metric()`. Otherwise it logs `{level:99, nodeid, event:"node."+type+"."+event, msgid, value}`.
- **`status(s)`:** a string/number/boolean becomes `{text:""+s}`, then `_flow.handleStatus(this,s)`. The `{}` status clears.
- **`context()`:** lazy `context.get(_alias||id, z)` (section 4).

**`Flow.handleError(node, logMessage, msg, reportingNode=node)` (Flow.js:596):**
- **Loop guard:** if `msg.error.source.id === node.id`, then `count = source.count+1`. At 10 it warns "error-loop" and returns false.
- **Global config nodes:** if `this.id==='global'` and `node.users`, the error is delegated to each user's flow with that user as reportingNode. (`users` is set by config nodes themselves; none in scope. `_users` from parseConfig is a different field.)
- **Candidates:** all catch nodes in this flow, filtered:
  - Skip if the catch has `g`, `scope==='group'`, and the reporter has no `g`.
  - Skip if the scope is an array without the reporter id.
  - Distance = number of group hops from the reporter's group up to the catch's `g`. If the chain ends without match and the catch is group-scoped, skip.
- **Ordering:** by distance, then non-uncaught first. An `uncaught` catch fires only if nothing has handled it yet; once one uncaught fires, the other uncaught catches also fire.
- **Each target gets:**
  - `errorMessage = cloneMessage(msg)` (or `{}`). An existing `error` moves to `_error`.
  - `error = {message: logMessage.toString(), source:{id,type,name,count}}`, plus `code`/`stack`/`cause` if `logMessage` has them as own props.
  - Then `target.receive(errorMessage)`.
- **Inheritance:** Flow (tab) doesn't bubble. Subflow.handleError (Subflow.js:445) bubbles to the parent if unhandled, with `reportingNode = subflow instance node`. The root `flowAPI.handleError` returns false.
- **Note:** `node.scope` falsy means all nodes in the flow (it isn't an array and isn't 'group').

**`handleStatus(node, status, reportingNode, mute)` (Flow.js:510):**
- Unless muted, coerces `text` with `toString` and emits `events "node-status" {id, status}`.
- Uses the same candidate, group-distance and sort logic as catch (no uncaught).
- Each target receives `{status: clone(status) + text.toString() + source:{id,type,name}}`.
- **Subflow (Subflow.js:420):** if unhandled and (there is no subflow-status node, or the node is the instance node), it bubbles to the parent with `reportingNode = this.node`, muted.
- The debug node ignores status msgs whose `source.id === self` (debug:124).

**`handleComplete(node,msg)` (Flow.js:698):**
- For each complete node whose `scope` array contains `node.id`, it calls `receive(cloneMessage(msg) + complete:{source:{id,type,name}})`.
- The map is built in `start()` (Flow.js:317). A complete node without a scope array receives nothing.
- Complete/status nodes remove ids they are directly wired to from their scope (complete:24-29, status:24-31).

**Catch node ordering:** `catchNodes` are sorted at start (Flow.js:327). Scoped nodes come first. Among unscoped nodes, non-uncaught come before uncaught.

---
### 3. util (`util.js`, exports at :1198)

- **`generateId()`** (:43): 8 random bytes, giving 16 lowercase hex characters (`Math.random`).
- **`ensureString(o)`** (:59):
  - Buffer → `toString()` (utf8).
  - object (including null) → `JSON.stringify`, so null gives "null".
  - string → as is; otherwise `""+o`.
- **`ensureBuffer(o)`** (:78): Buffer → as is. object → JSON. non-string → `""+o`. Then `Buffer.from`.
- **`cloneMessage(msg)`** (:97):
  - Deep clone with `lodash.clonedeep`. **Only `msg.req` and `msg.res` are kept by reference** (removed, cloned, then reattached to both).
  - null/undefined is returned as is. Works on any value (rbe clones values).
- **`compareObjects(a,b)`** (:127): deep equality.
  - `===` short-circuits. null/undefined vs anything else → false.
  - Arrays: elementwise. Buffers: `equals`. Objects: same own-key count, then recursive per key of a.
  - Primitives of differing value → false. No NaN special case.
- **`normalisePropertyExpression(str, msg?, toString?)`** (:216):
  - Parses `a.b["c"][0]['d'].e` into parts. Purely numeric dot or `[n]` segments become ints.
  - **Errors** (`code "INVALID_EXPR"`): empty string, leading `.` or `[`, a space anywhere outside quotes, unterminated input, a quote not at segment start, a zero-length quoted string, the character after `.` not `[a-z0-9$_]` (case-insensitive), a non-quote/digit/`msg` after `[`.
  - **Nested refs:** `[msg.x]` / `[msg[...]]` with depth scanning.
    - With `msg`: the inner ref is evaluated via `getMessageProperty`. undefined throws "undefined reference".
    - Without `msg`: the nested parts array is pushed.
  - `toString=true` returns a canonical string `first["a"][0]['q"uote']`. change and evaluateNodeProperty use this to resolve context keys containing `[msg`.
- **`getMessageProperty(msg, expr)`** (:396): strips a leading `msg.`, then `getObjectProperty`.
- **`getObjectProperty(obj, expr)`** (:425): reduces over parts. A missing leaf gives undefined; a missing parent **throws a JS TypeError**.
- **`setMessageProperty(msg, prop, value, createMissing?)`** (:447): strips `msg.`, then `setObjectProperty`.
- **`setObjectProperty`** (:463):
  - `createMissing` defaults to `value !== undefined`.
  - Intermediate missing nodes are created as `{}` if the next key is a string, `[]` if it is a number.
  - Returns false if traversing a non-object, or if an existing intermediate is a primitive/null.
  - `value===undefined` deletes the key (array index → `splice`).
  - Returns true/false and does not throw except on a parse error.
- **`getSetting(node, name, flow?)`** (:542):
  - `NR_NODE_NAME/ID/PATH` come from node `name/id/_path`.
  - Otherwise `flow = flow || node._flow`. If `node.g` and the group exists, `group.getSetting`; else `flow.getSetting`; with no flow, `process.env`.
  - **Chain:** Group (`NR_GROUP_NAME/ID`, own `_env`, `$parent.` prefix skips self) → parent group/flow.
  - Flow: `NR_FLOW_NAME/ID`, `_env`. Subflow: `NR_SUBFLOW_NAME/ID/PATH` (and the `NR_NODE_*` aliases). Then the parent (via the instance's group if `instance.g`).
  - The global flow's `_env` comes from `global-config` env. Root: `process.env` minus `settings.envVarExcludes`.
  - Object env values are wrapped `{value,__clone__:true}` and deep-cloned on read.
- **`evaluateEnvProperty(value,node)`** (:579): **not exported**.
  - `"${X}"` → raw value (could be non-string). `"X"` (no `${`) → `getSetting(X)`. Mixed text → regex replace, undefined becomes "".
  - Final undefined → "".
- **`parseContextStore(key)`** (:611): `/^#:\((\S+?)\)::(.*)$/` gives `{store,key}`, otherwise `{key}`.
- **`evaluateNodeProperty(value, type, node, msg, cb?)`** (:635), by type:
  - `str` → `""+v`.
  - `num` → `Number(v)`.
  - `json` → `JSON.parse` (throws).
  - `re` → `new RegExp(v)`.
  - `date`: empty → `Date.now()` (ms number). `'object'` → `new Date()`. `'iso'` → `toISOString()`. Otherwise `moment().format(v)` (a moment format string, local tz).
  - `bin` → `JSON.parse`, then `Buffer.from(array|string)`; otherwise throws `INVALID_BUFFER_DATA`.
  - `msg` (only if `msg` truthy) → `getMessageProperty`. On error it calls `cb(err)` or throws. If `msg` is null, the raw value is returned.
  - `flow`/`global` (needs node) → `parseContextStore`, resolves `[msg` refs with toString, then `node.context()[type].get(key,store,cb)`.
  - `bool` → `/^true$/i`.
  - `jsonata` → prepare + evaluate. **The callback is mandatory**: without `cb`, evaluateJSONataExpression throws "must include a callback".
  - `env` → `evaluateEnvProperty`.
  - **Any other type** (`cred`, `node`, `conf-type`, unknown) → returns `value` unchanged.
  - With `cb`, it calls `cb(null,result)` (async only for flow/global/jsonata).
- **`prepareJSONataExpression(v,node)`** (:712):
  - Binds `$flowContext(k,store)`, `$globalContext`, `$env(name)` (undefined → ""), `$moment`, `$clone`.
  - `_legacyMode` if the expression references bare `msg` (then the input is `{msg}`).
- **`evaluateJSONataExpression(expr,msg,cb)`** (:756):
  - Async. Binds async context getters. Restores the Object prototype on results (:824).
- **`encodeObject(debugMsg,{maxLength})`** (:930):
  - Encodes the debug payload into `msg.msg` + `msg.format`: `string[n]`, `number`, `boolean`, `Object`, `array[n]`, `buffer[n]` as hex, `error`, `set[n]`, `map`, `regexp`, `bigint`, `function`, `null`/`undefined`.
  - Complex values become `__enc__` wrappers; truncation at maxLength.
- **`normaliseNodeTypeName`**: camelCase.

**Flow-JSON `${VAR}` substitution** (flows/util.js:55-82, applied to every config prop at createNode :206):
- Only whole-string `${X}` or legacy `$(X)` (no whitespace) is replaced with `getSetting(conf,X,flow)`.
- If the result is undefined, the original string is kept.
- Recurses into arrays and objects but not Buffers.

---
### 4. Context API (`ctx/index.js`, memory.js)

**Context ids:**
- `node.context()` = `getContext(_alias||id, z)` → `contexts[nodeKey+":"+z]` (:520).
- In a subflow, `_alias` = template node id and `z` = instance id.
- It has non-enumerable `.flow` (the `contexts[z]` flow context) and `.global`.

**Flow contexts:**
- `getFlowContext(flowId, parentFlowId)` (:504) is created in the Flow ctor (Flow.js:64) with `parent.id`.
- **Tab flow parent id = 'global'**, so (as coded) a tab's `$parent` resolves to the global context.
- A subflow's parent is the containing flow/subflow context. A missing parent gets an empty root context.

**`get(key, [store], [cb])`** (:281):
- `key` is a string or array of strings (non-empty strings, else "Invalid context key").
- A string key may embed `#:(store)::`.
- The explicit `store` argument wins over the embedded one. The default is `"_"`, the default store.
- `$parent.` prefixes walk the `$parent` chain. A bare `$parent` returns undefined.
- Sync form returns the value (or an array). Callback form is `cb(err, v1, v2...)` (spread for array keys).
- Global context falls back to the `settings.functionGlobalContext` seed for undefined values.
- An unknown store warns once (`logUnknownStore`) and uses the default.

**`set(key, value, [store], [cb])`** (:369):
- Same key/store rules. `value===undefined` deletes.
- Array key + array value sets pairwise (memory.js:87). A missing value becomes **null**.
- Memory stores values **by reference** (no clone).

**`keys([store],[cb])`** (:416):
- Global also includes the seed keys unless `exportGlobalContextKeys===false`.
- Memory filters out `get/set/keys` for global.

**Memory store** (memory.js):
- `data[scope]` is an object.
- `get` uses `getObjectProperty`, so **keys are property expressions** (`a.b[0]`). Non-`INVALID_EXPR` errors become undefined.
- `set` uses `setObjectProperty` with `createMissing` (fires when value is defined).

**Store config** (`settings.contextStorage`, :69):
- Name `_` is reserved. The `default` key may be an alias string.
- Without a `default`, the first configured store becomes the default.
- With no config, a memory store named "memory" is used.

**Lifecycle:**
- `context.delete` on node close (skipped when a configured store exists).
- `context.clean(flowConfig)` after deploy stop removes ids whose prefix before `:` is unknown. Subflow instance contents count as `instanceId-nodeId`.

---
### 5. Flow lifecycle

**`parseConfig(array)`** (flows/util.js:275) produces `{allNodes, flows(tabs), subflows, configs(global), missingTypes}`:
- Tabs/subflows get `configs/nodes/groups{}`; subflows also get `instances[]`.
- A node with **`x` and `y`** is a flow node (`container.nodes`). Without them it is a config node: in `container.configs` if `z` matches a tab/subflow, else global `flow.configs` with `_users`.
- `type:"subflow:ID"` sets `n.subflow=ID` and adds to `instances`.
- Groups go to `container.groups`.
- **Link nodes:** link-out `wires` are **rebuilt** as `[[ids]]` from link-out `links`, unioned with link-in `links` (:336-360). Link-out still also emits on `RED.events` "node:"+linkOutId.
- A node whose `z` is an unknown tab gets a stub tab `{type:'tab',id:z}` added.
- Unknown types go to `missingTypes`; start then aborts entirely (flows/index.js:282).
- Junctions are ordinary nodes (`x`/`y` + wires, pass-through).

**`Flow.start(diff)`** (Flow.js:147), in order:
1. Global flow only: evaluate `global-config` node `env` into `_env`, with credentials.
2. Flow `env` via `evaluateEnvProperties` (flows/util.js:84). Types: bool, cred, jsonata (async), conf-type, other via `evaluateNodeProperty`. `env` type is resolved last and may reference siblings; a self-reference means `$parent.X`.
3. Groups are created outer to inner (`Group(parent=group|flow)`) and started (each evaluates its own env).
4. Config nodes are created, deferring any that reference a not-yet-created config node. 100 retries means "Circular config node dependency".
5. Rewired nodes get `updateWires`.
6. Flow nodes are created in object-key order. Subflow instances: `Subflow.create` + `start`, with the instance node in `activeNodes`.
7. catch/status/complete maps are built.

Disabled nodes and configs (`d:true`) are skipped. Disabled tabs (`disabled:true`) never get a Flow object (flows/index.js:364).

**`createNode`** (flows/util.js:193):
- jsonClones the config and drops `credentials`.
- Defines non-enumerable `_module/_flow/_path`, maps `${ENV}`, then calls `new Ctor(conf)`.
- Constructor throws are logged and the node is skipped.
- Registered subflow modules are handled separately.

**Subflow instance** (Subflow.js:61-338):
- Internal ids are `instanceId + "-" + origId`, with `_alias=origId` and `z=instanceId`.
- Wires and scope arrays are remapped. Unknown wire targets become null; other props matching ids are remapped.
- Env = template env overlaid by instance env (cred from credentials). `path = parent.path + "/" + (_alias||id)`.
- The instance node is a plain Node whose input re-sends to the internal "in" wires. Outputs are rewired by appending the instance's wires to internal nodes' ports.
- An optional `subflow-status` node maps payload/status to `instance.status`.
- Closing the instance node stops the whole subflow.

**Global flow** (id `"global"`):
- Parent is `flowAPI {getNode, handleError:false, handleStatus:false, getSetting:process.env, log}`.
- Tab flows have `parent = global flow`. `getNode` asks the parent when the id isn't local.

**Deploy** (flows/index.js `setFlows`:118, `stop`:434, `start`:272):
- Types are `full` (default), `nodes`, `flows`, `load` (load → full).
- `diffConfigs` (flows/util.js:399) returns `{added, changed, removed, rewired, linked, flowChanged, globalConfigChanged}`.
  - **removed** = tabs now gone or newly disabled, nodes gone from `allNodes`, nodes on removed tabs, nodes that became `d:true`.
  - **changed** = `diffNodes` differences (ignoring `x`, `y`, `wires`; groups also ignore `nodes`, `style`, `w`, `h`) or credentials present. It propagates to referencing nodes (config refs), to group members, and to every instance of a changed subflow.
  - **rewired** = changed wires.
  - **linked** = transitively wired neighbours of all modified nodes.
  - **flowChanged** = a tab's env changed.
- **Stop lists:**
  - `nodes`: `changed + removed`.
  - `flows`: `changed + removed + linked + rewired`.
  - `full`: everything.
  - Changed global-config forces `full`.
  - A flow in `flowChanged`, `added` or `removed` stops entirely.
- **Order:** all non-global flows stop first, then global. Within a flow, regular nodes stop first, then config nodes, all in parallel (`Promise.all`).
- `removed` flag passed to `close(removed)` is `removedMap[id]`, i.e. `id ∈ diff.removed`. A full deploy without a diff passes false.
- Then `context.clean`, then start. Modified deploys `update()` existing flows and only create nodes missing from `activeNodes`.
- **Events:** `flows:starting/started/stopping/stopped`, `nodes-started/stopped`, `runtime-event`.

---
### 6. Message identity and msg.parts

**`_msgid`:**
- Assigned in `receive()` if missing, or in `send()` (first msg's id shared by id-less siblings; the fast path makes a new one). Clones keep the same `_msgid`.
- inject's timer `emit("input",{})` has no id until send.
- split `delete msg._msgid` before each send (split:83), so every part gets a fresh id.
- Catch/complete/status messages are clones (catch, complete) or new objects (status gets an id via `receive`).

**`msg.parts`** (split:77-256):
- Common fields: `{id: generateId(), index, count, type: "string"|"array"|"object"|"buffer", ch, len, key, property}`.
  - `ch` is the split char string, or the byte array for bin. `len` is for fixed-length or array chunk size. `key` is the object key. `property` is set only if not "payload".
- An existing `msg.parts` is **pushed as `msg.parts.parts`** (stack). Join pops it back on completion, otherwise deletes `parts` (join:537-541).
- **Stream mode** omits `count` and carries the remainder across messages.
- **Quirk at split:256:** `msg.parts.count = node.c++`. As written, count = the final index+1 and `c` increments twice.
- **Join auto mode** requires `parts.id`, then reads `id, type, count, ch, key, len, index, property`.
- **Join manual mode** honours `msg.complete` (deleted from output), `msg.restartTimeout`, and `msg.reset`. (Exact `msg.reset` semantics weren't read in detail.)
- **sort** requires `parts.id` + `parts.index` (uses `count` if present) and rewrites `parts.index` in sorted order.
- **batch:**
  - count/interval modes set `parts = {id: first msg's _msgid, index, count}`, creating `parts` if absent (batch:35-48).
  - Empty interval output (when enabled) is `{payload:null, parts:{id:generateId(), index:0, count:1}}`.
  - Concat mode needs `id`, `index` and `count`, else `done(RED._("batch.no-parts"))`.
- **switch with "repair" (`recreate sequences`):** buffers by `parts.id` and rewrites `parts.id` (one new id per port), `parts.index` and `parts.count` (switch:380-412).

**Not verified:**
- Behaviour of the group "disabled" flag (none found in the runtime).
- Exact `msg.reset`/timeout code paths in delay, trigger and join.
- Whether `node.users` is ever set for in-scope config nodes (no in-scope config node sets it).
