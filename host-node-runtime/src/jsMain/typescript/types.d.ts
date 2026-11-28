
// ---- Appended by :host-node-runtime:assembleNpmPackage (src/jsMain/typescript/types.d.ts) -------------------------
// Shapes of the plain JS objects the API takes and emits. Kotlin/JS does not generate declarations for them; the
// interfaces below merge into the generated classes and add typed overloads.

/** A Node-RED message. */
export interface KnotengruenMessage {
    _msgid?: string;
    payload?: any;
    topic?: string;
    [key: string]: any;
}

/**
 * Options of `createRuntime`: Node-RED `settings.js` entries (`userDir`, `flowFile`, `flowFilePretty`,
 * `contextStorage`, `functionGlobalContext`, `nodeMessageBufferMaxLength`, `debugMaxLength`, ...) plus the facade
 * options `fileStorage`, `env`, `logLevel`, `hostChannelBuffer`, `locationProvider`, `httpUrlExpander`,
 * `filterStateInContext`, `counterStateInContext` and `clock`.
 */
export interface RuntimeOptions {
    /** Base directory for `fileStorage` and the `localfilesystem` context store. */
    userDir?: string;
    /** Persist flows in `<userDir>/<flowFile>` (+ unencrypted `_cred` file) and load them on the first `start()`. */
    fileStorage?: boolean;
    /** Flow file name (default `flows.json`). */
    flowFile?: string;
    /** Indent the flow file (default `false` like the Node-RED runtime; its settings.js template sets `true`). */
    flowFilePretty?: boolean;
    /** Environment variables for `env` typed inputs: `process.env` (default, read live), an object, or `false` for none. */
    env?: Record<string, string> | false | null;
    /** Highest level emitted as `log` event (default `"info"`). */
    logLevel?: LogLevelName;
    /** Messages buffered per `host out` channel listener before the oldest are dropped (default 64). */
    hostChannelBuffer?: number;
    /**
     * Current position for `location_switch` nodes, called once per message (in message order). Resolve `null` when
     * there is no position fix (the message is dropped); a rejection is reported to catch nodes. Without it,
     * `location_switch` nodes fail to start.
     */
    locationProvider?: () => Promise<GeoLocation | null> | GeoLocation | null;
    /**
     * Expands the host's own placeholders in the configured URL of `http request` nodes, once per message, before
     * Node-RED's mustache rendering (`{{…}}` in the result is rendered). Gets the configured URL and a copy of the
     * message (`msg.url` is never passed through it). A throw, a rejection or a non-string result is a node error
     * with that message (no request; catch nodes receive it). Default: none (Node-RED's behaviour).
     */
    httpUrlExpander?: (url: string, msg: KnotengruenMessage) => Promise<string> | string;
    /**
     * Keep the filter (`rbe`) node's last values in its node context (default store, key `previous`) instead of in
     * memory (default `false`: Node-RED's behaviour). They survive restarts only with a persistent default context
     * store, e.g. `contextStorage: { default: { module: "localfilesystem" } }`.
     */
    filterStateInContext?: boolean;
    /**
     * Keep the `counter` node's count in its node context (default store, key `count`) instead of in memory (default
     * `false`: the package's behaviour); survives restarts only with a persistent default context store.
     */
    counterStateInContext?: boolean;
    /**
     * The runtime's wall clock, `Date.now()` of the flows in milliseconds since the epoch (default: the system clock).
     * Used by the typed input `date`, inject crontab schedules, debug timestamps, `datetime_switch`, the `throttle`
     * time mode, cookie expiry of http request and log timestamps; timers (`delay`, intervals) still run on real time.
     * Must return a finite number synchronously (else the reading node fails; log timestamps fall back to `Date.now()`).
     */
    clock?: () => number;
    /**
     * Node-RED `runtimeState`: `enabled` lets the editor (knotengruen-admin) stop and start the flows over
     * `POST /flows/state`, `ui` adds "Stop flows"/"Start flows" to its Deploy menu. Default: both false.
     */
    runtimeState?: { enabled?: boolean; ui?: boolean };
    contextStorage?: Record<string, { module: string; config?: Record<string, any> }>;
    functionGlobalContext?: Record<string, any>;
    nodeMessageBufferMaxLength?: number;
    nodeCloseTimeout?: number;
    debugMaxLength?: number;
    [setting: string]: any;
}

/** A WGS 84 position in decimal degrees. */
export interface GeoLocation {
    lat: number;
    lng: number;
}

export type LogLevelName = "fatal" | "error" | "warn" | "info" | "debug" | "trace" | "audit" | "metric";

export type DeployType = "full" | "nodes" | "flows";

export interface StatusEvent {
    nodeId: string;
    /** Empty when the status was cleared. */
    status: { fill?: string; shape?: string; text?: string };
}

/** What a debug node sends to the editor's debug sidebar (`msg` is encoded and truncated like Node-RED). */
export interface DebugEvent {
    id: string;
    z?: string;
    path?: string;
    name?: string;
    topic?: string;
    property?: string;
    msg: any;
    format?: string;
    [key: string]: any;
}

export interface LogEvent {
    level: LogLevelName;
    message: string;
    nodeId?: string;
    nodeType?: string;
    nodeName?: string;
    flowId?: string;
    /** Epoch milliseconds. */
    timestamp: number;
    error?: RuntimeError;
}

/** An error a node reported that no catch node handled. */
export interface UncaughtErrorEvent {
    nodeId: string;
    nodeType?: string;
    nodeName?: string;
    flowId?: string;
    message: string;
    msg?: KnotengruenMessage;
}

export type RuntimeEventInfo =
    | { type: "flows-started" }
    | { type: "flows-stopped" }
    | { type: "deployed"; revision: string }
    | { type: "missing-types"; types: string[] };

/** Errors thrown or rejected by this API. */
export interface RuntimeError extends Error {
    code: "MISSING_TYPES" | "INVALID_ARGUMENT" | "INVALID_STATE" | "UNSUPPORTED" | "CANCELLED" | "RUNTIME_ERROR";
    /** The unknown node types (`MISSING_TYPES`). */
    types?: string[];
}

export interface DeployedFlows {
    flows: any[];
    rev: string;
}

export interface KnotengruenRuntime {
    setFlows(flows: string | any[], credentials?: Record<string, any> | null, type?: DeployType | null): Promise<string>;
    getFlows(): Promise<DeployedFlows>;
    on(event: "status", listener: (event: StatusEvent) => void): () => void;
    on(event: "debug", listener: (event: DebugEvent) => void): () => void;
    on(event: "log", listener: (event: LogEvent) => void): () => void;
    on(event: "uncaughtError", listener: (event: UncaughtErrorEvent) => void): () => void;
    on(event: "runtime", listener: (event: RuntimeEventInfo) => void): () => void;
}

export interface HostChannel {
    send(msg: KnotengruenMessage): Promise<number>;
    on(event: "message", listener: (msg: KnotengruenMessage) => void): () => void;
    off(event: "message", listener: (msg: KnotengruenMessage) => void): void;
}
