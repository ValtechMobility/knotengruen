// detekt: port of Node-RED runtime/lib/nodes/credentials.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod")

package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.model.isTruthy

/**
 * Node credentials by node id (port of `runtime/lib/nodes/credentials.js` without encryption/storage).
 * Not thread-safe; use from the runtime dispatcher.
 */
public class CredentialStore(
    private val registry: NodeRegistry,
    private val log: RuntimeLog,
    private val translator: Translator,
) {
    private val cache = LinkedHashMap<String, KgObject>()

    /** True if credentials changed since the last [export]. */
    public var dirty: Boolean = false
        private set

    public fun get(id: String): KgObject? = cache[id]

    public fun add(id: String, credentials: KgObject) {
        cache[id] = credentials
        dirty = true
    }

    public fun delete(id: String) {
        if (cache.remove(id) != null) dirty = true
    }

    public fun clear() {
        cache.clear()
        dirty = true
    }

    /** All credentials as `{id: {...}}` (unencrypted); resets [dirty]. */
    public fun export(): KgObject {
        dirty = false
        return KgObject().also { o -> cache.forEach { (k, v) -> o[k] = v.deepClone() } }
    }

    /** Extracts `credentials` of every node in [config] (removing them from the node) and drops unknown ids. */
    public fun clean(config: KgArray) {
        val existing = mutableSetOf<String>()
        config.items.forEach { n ->
            n as KgObject
            (n["id"] as? KgString)?.value?.let { existing += it }
            if (n["credentials"] is KgObject) extract(n)
        }
        val stale = cache.keys.filter { it !in existing }
        if (stale.isNotEmpty()) {
            stale.forEach { cache.remove(it) }
            dirty = true
        }
    }

    /** Merges a node's `credentials` property into the store following Node-RED's `__PWRD__`/empty rules. */
    public fun extract(node: KgObject) {
        val newCreds = node["credentials"] as? KgObject ?: return
        node.remove("credentials")
        val id = (node["id"] as KgString).value
        val type = (node["type"] as? KgString)?.value ?: ""
        val saved = cache[id] ?: KgObject()
        val isSubflow = type == "subflow" || type.startsWith("subflow:")
        val nodeType = registry[type]
        if (isSubflow || nodeType == null) {
            newCreds.entries().forEach { (cred, value) ->
                if (value == KgString("__PWRD__")) return@forEach
                if (value is KgString && value.value.isBlank()) {
                    saved.remove(cred)
                    dirty = true
                    return@forEach
                }
                if (!saved.containsKey(cred) || KgJson.stringifyOrNull(saved[cred]) != KgJson.stringifyOrNull(value)) {
                    saved[cred] = value
                    dirty = true
                }
            }
            if (isSubflow) {
                saved.keys().filter { !newCreds.containsKey(it) }.forEach {
                    saved.remove(it)
                    dirty = true
                }
            }
        } else if (type == "global-config") {
            extractGlobalConfig(saved, newCreds)
        } else {
            if (nodeType.credentials.isEmpty()) {
                log.log(
                    LogLevel.WARN,
                    translator.translate("runtime:nodes.credentials.not-registered", mapOf("type" to type))
                )
                return
            }
            nodeType.credentials.forEach { (cred, def) ->
                val value = newCreds[cred]
                if (value == KgUndefined) return@forEach
                if (def.type == "password" && value == KgString("__PWRD__")) return@forEach
                if (value is KgString && value.value.isBlank()) {
                    saved.remove(cred)
                    dirty = true
                    return@forEach
                }
                if (!saved.containsKey(cred) || KgJson.stringifyOrNull(saved[cred]) != KgJson.stringifyOrNull(value)) {
                    saved[cred] = value
                    dirty = true
                }
            }
        }
        cache[id] = saved
    }

    /**
     * The `global-config` branch of `credentials.extract`: merges `credentials.map` (env `cred` values) key by key;
     * `__PWRD__` keeps an existing value, `has_<key>` flags travel with their key, keys missing or falsy in the new map
     * are removed.
     */
    private fun extractGlobalConfig(saved: KgObject, newCreds: KgObject) {
        val savedMap = saved["map"] as? KgObject ?: KgObject().also { saved["map"] = it }
        val newMap = newCreds["map"] as? KgObject ?: KgObject()
        savedMap.keys().forEach { key ->
            if (!newMap[key].isTruthy()) {
                savedMap.remove(key)
                savedMap.remove("has_$key")
                dirty = true
            }
        }
        newMap.keys().forEach { key ->
            if (key.startsWith("has_")) return@forEach
            if (!savedMap[key].isTruthy() || newMap[key] != KgString("__PWRD__")) {
                savedMap[key] = newMap[key]
                // JS stores `undefined` when the flag is missing; it never reaches JSON, so it is dropped here
                val flag = newMap["has_$key"]
                if (flag == KgUndefined) savedMap.remove("has_$key") else savedMap["has_$key"] = flag
                dirty = true
            }
        }
    }
}
