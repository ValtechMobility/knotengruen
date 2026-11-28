// Type-checked (not run) by run.js against the installed packages' .d.ts.
import { createRuntime, KnotengruenRuntime, HostChannel, RuntimeError, StatusEvent, GeoLocation } from "knotengruen-runtime";

async function main(): Promise<void> {
    const runtime: KnotengruenRuntime = createRuntime({ userDir: "/tmp/x", fileStorage: true, logLevel: "warn", env: { A: "1" },
        locationProvider: async (): Promise<GeoLocation | null> => ({ lat: 48.14, lng: 11.58 }),
        filterStateInContext: true, counterStateInContext: false });
    const remove: () => void = runtime.on("status", (e: StatusEvent) => console.log(e.nodeId, e.status.text));
    runtime.on("log", (e) => console.log(e.level.toUpperCase(), e.message, e.timestamp.toFixed()));
    runtime.on("runtime", (e) => {
        if (e.type === "deployed") console.log(e.revision.length);
        if (e.type === "missing-types") console.log(e.types.join());
    });
    runtime.on("uncaughtError", (e) => console.log(e.nodeId, e.msg?.payload));
    runtime.on("debug", (e) => console.log(e.id, e.msg));
    remove();
    const channel: HostChannel = runtime.channel("in");
    const count: number = await channel.send({ payload: 1, topic: "t" });
    channel.on("message", (msg) => console.log(msg.payload, count));
    const rev: string = await runtime.setFlows([], null, "full");
    const { flows, rev: rev2 } = await runtime.getFlows();
    console.log(rev, rev2, flows.length, runtime.state, runtime.nodeTypes.length);
    try {
        await runtime.start();
    } catch (e) {
        const err = e as RuntimeError;
        console.log(err.code, err.types);
    }
    await runtime.stop();
    await runtime.close();
}

void main();
