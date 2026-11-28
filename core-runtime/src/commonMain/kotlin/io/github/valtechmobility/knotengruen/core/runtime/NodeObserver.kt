package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeEnv
import io.github.valtechmobility.knotengruen.core.model.NodeStatus

/**
 * Observes calls nodes make on their [NodeEnv] (the equivalent of the Node-RED test helper's
 * `call:send`/`call:error`/... spies). Callbacks run synchronously before the runtime handles the call.
 */
public interface NodeObserver {
    public fun onSend(node: NodeEnv, output: KgValue) {}
    public fun onReceive(node: NodeEnv, msg: KgObject) {}
    public fun onStatus(node: NodeEnv, status: NodeStatus) {}
    public fun onError(node: NodeEnv, error: Any, msg: KgObject?) {}
    public fun onLog(node: NodeEnv, level: LogLevel, message: Any) {}
}
