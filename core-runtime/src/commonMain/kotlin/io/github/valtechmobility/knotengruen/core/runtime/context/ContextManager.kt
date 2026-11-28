// detekt: port of Node-RED runtime/lib/nodes/context/index.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod", "LoopWithTooManyJumpStatements")

package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.NodeContext
import io.github.valtechmobility.knotengruen.core.model.Settings
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.runtime.ContextProvider
import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeLog
import io.github.valtechmobility.knotengruen.core.runtime.Translator
import io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

/**
 * Creates a context store from its `config` object. Hosts put one into `settings.contextStorage.<name>.module`
 * wrapped in a [KgOpaque] (Node-RED allows an already-required module there).
 */
public fun interface ContextStoreFactory {
    public fun create(config: KgObject): ContextStore
}

/** Thrown by [ContextManager.load] for an invalid `contextStorage` configuration. */
public class ContextStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Thrown by context `get`/`set` for an empty key (Node-RED `Error("Invalid context key")`). */
public class InvalidContextKeyException : Exception("Invalid context key")

/**
 * Port of Node-RED's context manager (`runtime/lib/nodes/context/index.js`): node, flow and global contexts with
 * `$parent` chains, the `settings.contextStorage` store configuration (built-in module `memory`, or a
 * [ContextStoreFactory] in a [KgOpaque]), the `functionGlobalContext` seed of the global context, `delete` and
 * `clean`. See docs/project/node-red-runtime-reference.md §4.
 *
 * Settings used: `contextStorage`, `functionGlobalContext`, `exportGlobalContextKeys`.
 */
internal class ContextManager(
    private val settings: Settings,
    private val log: RuntimeLog,
    private val translator: Translator,
    /** Scope for store timers (the localfilesystem flush timer); [KnotengruenRuntime] passes its own scope. */
    private val scope: CoroutineScope? = null,
) : ContextProvider,
    ContextInspector {
    private val contexts = LinkedHashMap<String, BaseContext>()
    private val stores = LinkedHashMap<String, ContextStore>()
    private var storeList: List<String> = emptyList()
    private var defaultStore = "memory"
    private var hasConfiguredStore = false
    private val unknownStores = mutableSetOf<String>()
    private var loaded = false

    init {
        initialiseGlobalContext()
        // Default memory store, replaced if stores are configured (Node-RED `init`)
        stores["_"] = MemoryContextStore()
    }

    private fun t(key: String, vararg params: Pair<String, Any?>) =
        translator.translate("${I18n.RUNTIME_NAMESPACE}:context.$key", params.toMap())

    private fun initialiseGlobalContext() {
        val seed = settings["functionGlobalContext"] as? KgObject ?: KgObject()
        contexts["global"] = ContextImpl("global", seed, null)
    }

    /**
     * Instantiates and opens the configured stores (Node-RED `load()`). Called by the runtime before flows start;
     * further calls do nothing until [close]. After [close] (Node-RED's runtime `stop()`), the next call creates the
     * configured stores again like Node-RED's `start()` (a configured `memory` store starts empty, `localfilesystem`
     * reads its files) and re-opens the default memory store used without `contextStorage` (its data is kept).
     * @throws ContextStoreException for invalid configurations.
     */
    override suspend fun load() {
        if (loaded) return
        try {
            loadStores()
            loaded = true
        } catch (e: ContextStoreException) {
            throw ContextStoreException(t("error-loading-module", "message" to "Error: ${e.message}"), e)
        }
    }

    private suspend fun loadStores() {
        val plugins = settings["contextStorage"] as? KgObject
        if (plugins == null || plugins.size == 0) {
            log.log(LogLevel.INFO, t("log-store-init", "name" to "default", "info" to "module=memory"))
            stores.getValue("_").open()
            storeList = listOf("memory")
            defaultStore = "memory"
            return
        }
        // A reload after close(): "_" still points at a closed store of the previous load. Node-RED opens that one
        // again before replacing it; we take it out so stores of the previous load are never re-opened, and put it
        // back if this load does not replace it (no usable store configured, or a failure).
        val previousDefault = if (hasConfiguredStore) stores.remove("_") else null
        try {
            loadConfiguredStores(plugins)
        } finally {
            if (previousDefault != null && "_" !in stores) stores["_"] = previousDefault
        }
    }

    private suspend fun loadConfiguredStores(plugins: KgObject) {
        val hasDefault = plugins.containsKey("default")
        var defaultIsAlias = false
        var defaultName: String? = null
        for ((name, plugin) in plugins.entries()) {
            if (name == "_") continue
            if (!validStoreName.matches(
                    name
                )
            ) {
                throw ContextStoreException(t("error-invalid-module-name", "name" to name))
            }
            if (name == "default" && plugin is KgString) {
                if (!plugins.containsKey(plugin.value)) {
                    throw ContextStoreException(t("error-invalid-default-module", "storage" to plugin.value))
                }
                defaultIsAlias = true
                continue
            }
            if (!hasDefault && defaultName == null) defaultName = name
            val module = (plugin as? KgObject)?.takeIf { it.containsKey("module") }?.get("module")
                ?: throw ContextStoreException(t("error-module-not-defined", "storage" to name))
            val config = copySettings((plugin["config"] as? KgObject) ?: KgObject())
            val factory = when (module) {
                is KgString -> builtInStore(module.value)
                is KgOpaque -> module.value as? ContextStoreFactory
                else -> null
            } ?: throw ContextStoreException(
                t("error-loading-module2", "module" to module.toString(), "message" to "Error: invalid module")
            )
            stores[name] = try {
                factory.create(config)
            } catch (e: UnsupportedFeatureException) {
                throw e
            } catch (e: Exception) {
                throw ContextStoreException(
                    t("error-loading-module2", "module" to name, "message" to errorMessageOf(e))
                )
            }
            val info = if (module is KgString) module.value else "custom"
            log.log(LogLevel.INFO, t("log-store-init", "name" to name, "info" to "module=$info"))
        }
        stores.values.toSet().forEach { it.open() }
        if (hasDefault) {
            if (defaultIsAlias) {
                val alias = (plugins["default"] as KgString).value
                stores["_"] = stores.getValue(alias)
                defaultStore = alias
            } else {
                stores["_"] = stores.getValue("default")
                defaultStore = "default"
            }
        } else if (defaultName != null) {
            stores["_"] = stores.getValue(defaultName)
            defaultStore = defaultName
            defaultIsAlias = true
        } else {
            defaultStore = "memory"
        }
        hasConfiguredStore = true
        storeList = stores.keys.filter { !(defaultIsAlias && it == "default") && it != "_" }
    }

    private fun builtInStore(module: String): ContextStoreFactory = when (module) {
        "memory" -> ContextStoreFactory { MemoryContextStore() }

        "localfilesystem" -> ContextStoreFactory { LocalFileSystemContextStore(it, log, translator, scope) }

        else -> throw ContextStoreException(
            t("error-loading-module2", "module" to module, "message" to "Error: Cannot find module './$module'")
        )
    }

    /** Node-RED `copySettings`: a copy of [config] with the approved settings (`userDir`) in `config.settings`. */
    private fun copySettings(config: KgObject): KgObject = KgObject().also { copy ->
        config.entries().forEach { (k, v) -> copy[k] = v }
        copy["settings"] = KgObject().also { it["userDir"] = KgUtil.cloneMessage(settings["userDir"]) }
    }

    /** Node-RED `listStores()`. */
    override fun listStores(): ContextStoreList = ContextStoreList(defaultStore, storeList)

    override fun inspect(contextId: String): ContextScope =
        contexts[contextId] ?: ContextImpl(contextId, null, RootContext)

    private fun storage(name: String): ContextStore {
        stores[name]?.let { return it }
        if (name != defaultStore && unknownStores.add(name)) log.log(LogLevel.WARN, t("unknown-store", "name" to name))
        return stores.getValue("_")
    }

    /** Node-RED `getFlowContext(flowId, parentFlowId)`. */
    override fun flowContext(flowId: String, parentFlowId: String?): ContextScope {
        contexts[flowId]?.let { return it }
        val parentKey = parentFlowId ?: "undefined"
        val parent = contexts.getOrPut(parentKey) { RootContext }
        return ContextImpl(flowId, null, parent).also { contexts[flowId] = it }
    }

    /** Node-RED `get(nodeId, flowId)`; `nodeContext("global", null)` gives the global context's scope. */
    override fun nodeContext(nodeKey: String, flowId: String?): NodeContext {
        val contextId = if (flowId != null) "$nodeKey:$flowId" else nodeKey
        (contexts[contextId] as? NodeContext)?.let { return it }
        val flow = if (flowId != null) {
            contexts.getOrPut(flowId) { ContextImpl(flowId, null, RootContext) }
        } else {
            RootContext
        }
        val existing = contexts[contextId]
        val context = NodeContextImpl(existing ?: ContextImpl(contextId, null, null), flow, contexts.getValue("global"))
        contexts[contextId] = context
        return context
    }

    /** The global context. */
    val global: ContextScope get() = contexts.getValue("global")

    /** Node-RED `delete(id, flowId)`: a no-op for node/flow contexts when stores are configured. */
    override suspend fun delete(nodeKey: String, flowId: String?) {
        if (nodeKey == "global") {
            stores.values.toSet().forEach { it.delete("global") }
            contexts.remove("global")
            initialiseGlobalContext()
        } else if (!hasConfiguredStore) {
            val contextId = if (flowId != null) "$nodeKey:$flowId" else nodeKey
            contexts.remove(contextId)
            stores.getValue("_").delete(contextId)
        }
    }

    /**
     * Node-RED `clean(flowConfig)`: [activeIds] are the ids of all deployed nodes (incl. subflow instance contents).
     */
    override suspend fun clean(activeIds: Set<String>) {
        val known = activeIds.toList()
        stores.values.toSet().forEach { it.clean(known) }
        contexts.keys.filter { it != "global" && it.split(':')[0] !in activeIds }.forEach { contexts.remove(it) }
    }

    /**
     * Node-RED `clear()`: removes all contexts and resets the global context to its seed. Unlike Node-RED, pending
     * `localfilesystem` writes of the removed scopes are dropped (Node-RED would write them back as `{}` files) and
     * the then empty `global` directory is removed, so no context files are left.
     */
    override suspend fun clear() {
        clean(emptySet())
        delete("global", null)
        stores.values.toSet().forEach { (it as? LocalFileSystemContextStore)?.discardPendingWrites() }
    }

    /**
     * Closes all stores (Node-RED `close()`; `localfilesystem` flushes); does nothing unless [load]ed. All stores are
     * closed even if one fails; the first failure is rethrown (later ones suppressed).
     */
    override suspend fun close() {
        if (!loaded) return
        loaded = false
        // every store is closed (flushed) even if an earlier one fails; the first failure is rethrown
        var failure: Exception? = null
        for (store in stores.values.toSet()) {
            try {
                store.close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure?.addSuppressed(e) ?: run { failure = e }
            }
        }
        failure?.let { throw it }
    }

    // ---- context objects ------------------------------------------------------------------------------------------

    private abstract class BaseContext : ContextScope {
        abstract val parent: BaseContext?
    }

    /** The parent of a top-level flow context that has no real parent: reads give undefined, writes are ignored. */
    private object RootContext : BaseContext() {
        override val parent: BaseContext? = null
        override suspend fun get(key: String, store: String?): KgValue = KgUndefined
        override suspend fun set(key: String, value: KgValue, store: String?): Unit = Unit // writes are ignored
        override suspend fun keys(store: String?): List<String> = emptyList()
    }

    private open inner class ContextImpl(
        val scope: String,
        private val seed: KgObject?,
        override val parent: BaseContext?,
    ) : BaseContext() {
        /** Resolves the key/store; returns the parent context and key if the key starts with `$parent`. */
        private fun resolve(key: String, store: String?): Triple<String, String, Pair<BaseContext?, String?>?> {
            if (key.isEmpty()) throw InvalidContextKeyException()
            val parts = KgUtil.parseContextStore(key)
            val storage = store?.takeIf { it.isNotEmpty() } ?: parts.store ?: "_"
            return Triple(parts.key, storage, followParent(parts.key))
        }

        private fun followParent(key: String): Pair<BaseContext?, String?>? {
            if (key == "\$parent") return parent to null
            if (!key.startsWith(PARENT)) return null
            var newKey = key.substring(PARENT.length)
            var ctx = parent
            while (ctx != null && newKey.startsWith(PARENT)) {
                ctx = ctx.parent
                newKey = newKey.substring(PARENT.length)
            }
            return ctx to newKey
        }

        override suspend fun get(key: String, store: String?): KgValue {
            val (k, storage, viaParent) = resolve(key, store)
            if (viaParent != null) {
                val (ctx, newKey) = viaParent
                return if (ctx != null && !newKey.isNullOrEmpty()) ctx.get(newKey, storage) else KgUndefined
            }
            val result = storage(storage).get(scope, k)
            return if (seed == null || result != KgUndefined) result else seedValue(k)
        }

        override suspend fun set(key: String, value: KgValue, store: String?) {
            val (k, storage, viaParent) = resolve(key, store)
            if (viaParent != null) {
                val (ctx, newKey) = viaParent
                if (ctx != null && !newKey.isNullOrEmpty()) ctx.set(newKey, value, storage)
                return
            }
            storage(storage).set(scope, k, value)
        }

        /**
         * Node-RED `get` with a key array: no store prefix or `$parent` handling, the store comes from [store] only;
         * the global context fills undefined values from its seed.
         */
        override suspend fun get(keys: List<String>, store: String?): List<KgValue> {
            validateKeys(keys)
            val results = storage(store?.takeIf { it.isNotEmpty() } ?: "_").get(scope, keys)
            if (seed == null) return results
            return results.mapIndexed { i, value -> if (value == KgUndefined) seedValue(keys[i]) else value }
        }

        /** Node-RED `set` with a key array: keys are passed to the store as they are (see [get]). */
        override suspend fun set(keys: List<String>, values: List<KgValue>, store: String?) {
            validateKeys(keys)
            storage(store?.takeIf { it.isNotEmpty() } ?: "_").set(scope, keys, values)
        }

        /** Node-RED `validateContextKey` for a key array. */
        private fun validateKeys(keys: List<String>) {
            if (keys.isEmpty() || keys.any { it.isEmpty() }) throw InvalidContextKeyException()
        }

        private fun seedValue(key: String): KgValue = try {
            KgUtil.getObjectProperty(seed!!, key)
        } catch (e: InvalidExpressionException) {
            throw e
        } catch (_: Exception) {
            KgUndefined
        }

        override suspend fun keys(store: String?): List<String> {
            val context = if (store == null) stores.getValue("_") else storage(store)
            val keys = context.keys(scope)
            if (seed == null || settings["exportGlobalContextKeys"] == KgBool(false)) return keys
            return LinkedHashSet(seed.keys() + keys).toList()
        }

        override suspend fun flush(store: String?) {
            storage(store?.takeIf { it.isNotEmpty() } ?: "_").flush()
        }
    }

    private inner class NodeContextImpl(
        private val base: BaseContext,
        override val flow: ContextScope,
        override val global: ContextScope,
    ) : BaseContext(),
        NodeContext {
        override val parent: BaseContext? get() = base.parent
        override suspend fun get(key: String, store: String?) = base.get(key, store)
        override suspend fun set(key: String, value: KgValue, store: String?) = base.set(key, value, store)
        override suspend fun get(keys: List<String>, store: String?) = base.get(keys, store)
        override suspend fun set(keys: List<String>, values: List<KgValue>, store: String?) =
            base.set(keys, values, store)
        override suspend fun keys(store: String?) = base.keys(store)
        override suspend fun flush(store: String?) = base.flush(store)
    }

    private companion object {
        const val PARENT = "\$parent."
        val validStoreName = Regex("^[a-zA-Z0-9_]+$")
    }
}
