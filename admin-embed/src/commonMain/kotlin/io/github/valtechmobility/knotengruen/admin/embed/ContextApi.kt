// detekt: port of Node-RED runtime/lib/api/context.js; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "LongMethod")
@file:OptIn(InternalKnotengruenApi::class)

package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.AdminApiException
import io.github.valtechmobility.knotengruen.admin.api.ContextRequest
import io.github.valtechmobility.knotengruen.core.model.ContextScope
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.jsTypeOf
import io.github.valtechmobility.knotengruen.core.runtime.InternalKnotengruenApi
import io.github.valtechmobility.knotengruen.core.runtime.KnotengruenRuntime
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextInspector
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreList
import io.github.valtechmobility.knotengruen.nodes.common.EncodeObject
import kotlinx.coroutines.CancellationException

/** What [ContextApi] needs from the runtime (Node-RED `runtime.nodes` / `runtime.settings`). */
internal interface ContextApiRuntime {
    /** Node-RED `runtime.nodes.listContextStores()`. */
    fun listContextStores(): ContextStoreList

    /** Node-RED `runtime.nodes.getContext(id)` (`global` or a flow id); null if there is none. */
    fun getContext(id: String): ContextScope?

    /**
     * Node-RED's node lookup: `runtime.nodes.getNode(id)`, then `getContext(node.id)` for a subflow instance node and
     * `node.context()` otherwise; null if no active node has this id.
     */
    fun getNodeContext(id: String): ContextScope?

    /** `runtime.settings.functionGlobalContext`, null if it is not set. */
    val functionGlobalContext: KgObject?
}

/**
 * [ContextApiRuntime] over a running [KnotengruenRuntime]; reads do not create contexts ([ContextInspector.inspect]).
 */
internal class RuntimeContextAccess(private val runtime: KnotengruenRuntime, private val inspector: ContextInspector) :
    ContextApiRuntime {
    override fun listContextStores(): ContextStoreList = inspector.listStores()

    override fun getContext(id: String): ContextScope = inspector.inspect(id)

    override fun getNodeContext(id: String): ContextScope? = runtime.nodeContextId(id)?.let { inspector.inspect(it) }

    override val functionGlobalContext: KgObject? get() = runtime.settings["functionGlobalContext"] as? KgObject
}

/**
 * Port of Node-RED's runtime context API (`runtime/lib/api/context.js`) behind `GET`/`DELETE /context/...`:
 * values are encoded like the debug sidebar (`util.encodeObject` with its default `maxLength` 1000, as upstream).
 * Audit log records are not written (see COMPATIBILITY "Audit log"). Call on the runtime dispatcher.
 */
internal class ContextApi(private val runtime: ContextApiRuntime) {
    /** Node-RED `getValue(opts)`. */
    suspend fun getValue(request: ContextRequest): KgValue {
        val availableStores = runtime.listContextStores()
        val store = request.store
        if (store != null && store !in availableStores.stores) throw notFound()
        val ctx = contextOf(request) ?: return KgObject()
        val key = request.key
        if (key != null) {
            val keyStore = store ?: availableStores.default
            // upstream ignores the error of a single-key get (the value is undefined)
            val v = try {
                ctx.get(key, keyStore)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                KgUndefined
            }
            if (request.keysOnly) return KgObject().also { it[keyStore] = keysOf(v) }
            val encoded = EncodeObject.encode(KgObject().also { it["msg"] = v })
            if (keyStore != availableStores.default) encoded["store"] = KgString(keyStore)
            return encoded
        }
        val stores = if (store == null) availableStores.stores else listOf(store)
        val result = KgObject()
        try {
            for (s in stores) {
                if (request.keysOnly) {
                    result[s] = KgObject().also { o ->
                        o["keys"] = KgArray(ctx.keys(s).mapTo(mutableListOf()) { keyEntry(it) })
                    }
                } else {
                    result[s] = exportContextStore(request.scope, ctx, s, availableStores.default)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // upstream: `new Error()` with code unexpected_error, status 400 (message "Error")
            throw AdminApiException(HTTP_BAD_REQUEST, "unexpected_error", "Error", e)
        }
        return result
    }

    /** Node-RED `delete(opts)`: sets the key to undefined; a context without a key is not deleted (`404`). */
    suspend fun delete(request: ContextRequest) {
        val availableStores = runtime.listContextStores()
        val store = request.store
        if (store != null && store !in availableStores.stores) throw notFound()
        val ctx = contextOf(request) ?: return
        val key = request.key ?: throw notFound()
        // upstream passes a callback, so store errors (e.g. an invalid key) are not reported
        try {
            ctx.set(key, KgUndefined, store ?: availableStores.default)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // ignored like upstream
        }
    }

    private fun contextOf(request: ContextRequest): ContextScope? = when (request.scope) {
        "global" -> runtime.getContext("global")
        "flow" -> request.id?.let { runtime.getContext(it) }
        "node" -> request.id?.let { runtime.getNodeContext(it) }
        else -> null
    }

    /** Node-RED `exportContextStore`: hides `functionGlobalContext` values in the global scope of other stores. */
    private suspend fun exportContextStore(scope: String, ctx: ContextScope, store: String, default: String): KgObject {
        val result = KgObject()
        val seed = runtime.functionGlobalContext
        for (key in ctx.keys(store)) {
            val v = ctx.get(key, store)
            val seedValue = seed?.takeIf { scope == "global" && store != default && it.containsKey(key) }?.get(key)
            if (seedValue == null || !strictEquals(seedValue, v)) {
                result[key] = EncodeObject.encode(KgObject().also { it["msg"] = v })
            }
        }
        return result
    }

    /** The `keysOnly` answer for one value: its keys (`Object.keys`) with array/object hints. */
    private fun keysOf(v: KgValue): KgObject {
        val result = KgObject()
        if (v is KgArray) {
            result["format"] = KgString("array[${v.items.size}]")
        } else if (v.jsTypeOf() == "object") {
            result["keys"] = KgArray(
                objectEntries(v).mapTo(mutableListOf()) { (k, value) ->
                    when {
                        value is KgArray -> keyEntry(k).also {
                            it["format"] = KgString("array[${value.items.size}]")
                            it["length"] = KgNumber(value.items.size.toDouble())
                        }

                        value.jsTypeOf() == "object" -> keyEntry(k).also { it["format"] = KgString("object") }

                        else -> keyEntry(k)
                    }
                }
            )
            result["format"] = KgString("object")
        } else {
            result["keys"] = KgArray()
        }
        return result
    }

    /** JS `Object.keys(v)` with the values, for a value whose `typeof` is `object` (null throws like V8). */
    private fun objectEntries(v: KgValue): List<Pair<String, KgValue>> = when (v) {
        KgNull -> throw AdminApiException(
            HTTP_BAD_REQUEST,
            "unexpected_error",
            "Cannot convert undefined or null to object"
        )

        is KgObject -> v.keys().map { it to v[it] }

        is KgBuffer -> v.bytes.indices.map { it.toString() to KgNumber((v.bytes[it].toInt() and BYTE_MASK).toDouble()) }

        else -> emptyList() // Date, Map, Set, Error: no own enumerable keys
    }

    private fun keyEntry(key: String) = KgObject().also { it["key"] = KgString(key) }

    /** JS `===`: primitives by value, objects by identity. */
    private fun strictEquals(a: KgValue, b: KgValue): Boolean = when {
        a is KgNumber && b is KgNumber -> a.value == b.value
        a is KgString && b is KgString -> a.value == b.value
        a is KgBool && b is KgBool -> a.value == b.value
        else -> a === b
    }

    private fun notFound() = AdminApiException(HTTP_NOT_FOUND, "not_found", "Error")

    private companion object {
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_NOT_FOUND = 404
        const val BYTE_MASK = 0xff
    }
}
