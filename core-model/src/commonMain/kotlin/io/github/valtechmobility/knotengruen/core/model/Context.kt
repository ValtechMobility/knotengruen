package io.github.valtechmobility.knotengruen.core.model

/**
 * One context scope (node, flow or global). Keys are property expressions and may embed a store
 * (`#:(store)::key`); an explicit [store] argument wins. Setting [KgUndefined] deletes the key.
 */
public interface ContextScope {
    public suspend fun get(key: String, store: String? = null): KgValue
    public suspend fun set(key: String, value: KgValue, store: String? = null)
    public suspend fun keys(store: String? = null): List<String>

    /**
     * Multi-key `get` (Node-RED `context.get([keys], store)`): the values of [keys], in order. As in
     * Node-RED, array keys are property expressions of the selected store as they are: a `#:(store)::` prefix or a
     * `$parent.` key is not interpreted, the store comes from [store] only (default: the default store). The global
     * context fills undefined values from `functionGlobalContext`. The runtime fails for an empty list or an empty
     * key ("Invalid context key").
     *
     * The default body calls [get] once per key, so scopes written without the list overloads keep compiling.
     */
    public suspend fun get(keys: List<String>, store: String? = null): List<KgValue> = keys.map { get(it, store) }

    /**
     * Multi-key `set` (Node-RED `context.set([keys], [values], store)`): sets `keys[i]` to `values[i]`;
     * keys without a value are set to [KgNull], extra values are ignored, [KgUndefined] deletes the key. Keys are
     * handled like in the multi-key [get]. A store error stops the call; whether the keys before the failing one are
     * set depends on the store (`memory`: yes, uncached `localfilesystem`: no, like Node-RED).
     *
     * The default body calls [set] once per key, so scopes written without the list overloads keep compiling.
     */
    public suspend fun set(keys: List<String>, values: List<KgValue>, store: String? = null) {
        keys.forEachIndexed { i, key -> set(key, values.getOrElse(i) { KgNull }, store) }
    }

    /**
     * Knotengruen extension (not in Node-RED): writes pending cached changes of [store] (default: the
     * default store; an unknown name falls back to the default store like [get]/[set]) to persistent storage now
     * instead of after the store's flush interval. Only a cached `localfilesystem` store has pending changes; for
     * other stores this does nothing. Write errors are logged by the store, like those of its periodic flush.
     */
    public suspend fun flush(store: String? = null) {}
}

public interface NodeContext : ContextScope {
    public val flow: ContextScope
    public val global: ContextScope
}
