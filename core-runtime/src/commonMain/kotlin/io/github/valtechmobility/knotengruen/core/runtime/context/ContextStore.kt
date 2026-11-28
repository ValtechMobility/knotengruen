package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue

/**
 * A context store plugin (Node-RED context store API). [scope] is a node context id (`nodeId:flowId`), a flow id
 * or `"global"`; keys are property expressions. A store that delegates with `by` and overrides the single-key
 * `get`/`set` should also override the multi-key ones, which otherwise go to the delegate directly.
 */
public interface ContextStore {
    public suspend fun open() {}
    public suspend fun close() {}
    public suspend fun get(scope: String, key: String): KgValue
    public suspend fun set(scope: String, key: String, value: KgValue)
    public suspend fun keys(scope: String): List<String>
    public suspend fun delete(scope: String)

    /**
     * Multi-key get (Node-RED `get(scope, [keys])`): the values of [keys] in order. The first failing key
     * fails the call. Default: one [get] per key; stores override it to read all keys in one step.
     */
    public suspend fun get(scope: String, keys: List<String>): List<KgValue> = keys.map { get(scope, it) }

    /**
     * Multi-key set (Node-RED `set(scope, [keys], [values])`): `keys[i]` gets `values[i]`, [KgNull] when
     * [values] is shorter, extra values are ignored. Default: one [set] per key (keys before a failing one stay
     * set); stores override it to write all keys in one step.
     */
    public suspend fun set(scope: String, keys: List<String>, values: List<KgValue>) {
        keys.forEachIndexed { i, key -> set(scope, key, values.getOrElse(i) { KgNull }) }
    }

    /** Removes all scopes (except `global`) whose id before `:` is not in [activeNodes]. */
    public suspend fun clean(activeNodes: List<String>)

    /**
     * Knotengruen extension ([io.github.valtechmobility.knotengruen.core.model.ContextScope.flush]): writes
     * pending cached changes to persistent storage now. Default: nothing to flush.
     */
    public suspend fun flush() {}
}

/** Port of Node-RED's `memory` context store: values are stored by reference. */
public class MemoryContextStore : ContextStore {
    private val data = LinkedHashMap<String, KgObject>()

    override suspend fun get(scope: String, key: String): KgValue = getOne(scope, key)

    override suspend fun set(scope: String, key: String, value: KgValue) {
        KgUtil.setObjectProperty(data.getOrPut(scope) { KgObject() }, key, value)
    }

    /** Node-RED `get` with a key array: stops at the first invalid key expression. */
    override suspend fun get(scope: String, keys: List<String>): List<KgValue> = keys.map { getOne(scope, it) }

    /** Node-RED `set` with a key array: keys before an invalid key expression stay set. */
    override suspend fun set(scope: String, keys: List<String>, values: List<KgValue>) {
        val obj = data.getOrPut(scope) { KgObject() }
        keys.forEachIndexed { i, key -> KgUtil.setObjectProperty(obj, key, values.getOrElse(i) { KgNull }) }
    }

    private fun getOne(scope: String, key: String): KgValue {
        val obj = data[scope] ?: return KgUndefined
        return try {
            KgUtil.getObjectProperty(obj, key)
        } catch (e: InvalidExpressionException) {
            throw e
        } catch (_: Exception) {
            KgUndefined
        }
    }

    override suspend fun keys(scope: String): List<String> {
        val keys = data[scope]?.keys() ?: return emptyList()
        return if (scope == "global") keys.filter { it != "set" && it != "get" && it != "keys" } else keys
    }

    override suspend fun delete(scope: String) {
        data.remove(scope)
    }

    override suspend fun clean(activeNodes: List<String>) {
        data.keys.filter { it != "global" && it.split(':')[0] !in activeNodes }.forEach { data.remove(it) }
    }

    /** Node-RED `_export()`: the live scope objects (used by [LocalFileSystemContextStore] to flush its cache). */
    internal fun export(): Map<String, KgObject> = data
}
