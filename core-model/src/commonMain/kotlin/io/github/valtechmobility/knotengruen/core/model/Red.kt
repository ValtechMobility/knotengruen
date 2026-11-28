package io.github.valtechmobility.knotengruen.core.model

/** Runtime services available to nodes (the subset of Node-RED's `RED` object used by in-scope nodes). */
public interface Red {
    public val settings: Settings
    public val events: Events
    public val comms: Comms
    public val linkTargets: LinkTargets
    public val util: RedUtil

    /** The runtime's wall clock (`Date.now()`, `KnotengruenConfig.clock`); nodes read the current time only here. */
    public val clock: KnotengruenClock

    /** Any active node by id (Node-RED `RED.nodes.getNode`). */
    public fun getNode(id: String): KgNode?

    /** Translates a message key from Node-RED's en-US catalog (Node-RED `RED._`). Params replace `__name__`. */
    public fun t(key: String, params: Map<String, Any?> = emptyMap()): String
}

/** Read-only runtime settings (settings.js equivalents). */
public interface Settings {
    public operator fun get(name: String): KgValue
    public fun has(name: String): Boolean = get(name) != KgUndefined
}

public fun interface Subscription {
    public fun cancel()
}

/** Global event bus (Node-RED `RED.events`). Listeners are invoked synchronously. */
public interface Events {
    public fun on(event: String, listener: (KgValue) -> Unit): Subscription
    public fun emit(event: String, value: KgValue)
}

/** Editor websocket publishing (Node-RED `RED.comms.publish`). */
public interface Comms {
    public fun publish(topic: String, data: KgValue, retain: Boolean = false)
}

/** Link-call target resolution (Node-RED `RED.nodes.linkcallTargets`). */
public interface LinkTargets {
    public fun register(node: KgNode)
    public fun remove(node: KgNode)

    /** Resolves by id, then by name in the same flow, then by unique name; throws with Node-RED's messages. */
    public fun getTargetNode(source: KgNode, target: String): KgNode
}

/** Node-RED `RED.util` functions that need runtime state. Pure helpers live in [MessageProperty]. */
public interface RedUtil {
    public fun generateId(): String

    /**
     * Evaluates a typed-input value (Node-RED `evaluateNodeProperty`) for types
     * str, num, bool, json, bin, re, date, env, msg, flow, global; other types return [value] unchanged;
     * `jsonata` throws [UnsupportedFeatureException] (deferred, see docs/project/DECISIONS.md).
     */
    public suspend fun evaluateNodeProperty(value: KgValue, type: String, node: KgNode, msg: KgObject?): KgValue
}

/** Thrown for features deferred in docs/project/DECISIONS.md. */
public class UnsupportedFeatureException(feature: String) : Exception("unsupported: $feature")
