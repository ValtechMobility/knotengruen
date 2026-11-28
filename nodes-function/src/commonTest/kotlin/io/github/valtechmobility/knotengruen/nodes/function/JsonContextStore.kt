package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStore
import io.github.valtechmobility.knotengruen.core.runtime.context.ContextStoreFactory
import io.github.valtechmobility.knotengruen.core.runtime.context.MemoryContextStore

/**
 * A memory store that keeps every value as JSON text, like `localfilesystem` on disk (NaN → null, undefined members
 * dropped, no shared references), without file I/O. Records the single-key reads and writes per key.
 */
class JsonContextStore : ContextStore {
    private val memory = MemoryContextStore()
    val reads = mutableListOf<String>()
    val writes = mutableListOf<String>()

    override suspend fun get(scope: String, key: String): KgValue {
        reads += key
        return roundTrip(memory.get(scope, key))
    }

    override suspend fun set(scope: String, key: String, value: KgValue) {
        writes += key
        memory.set(scope, key, roundTrip(value))
    }

    override suspend fun keys(scope: String): List<String> = memory.keys(scope)

    override suspend fun delete(scope: String) = memory.delete(scope)

    override suspend fun clean(activeNodes: List<String>) = memory.clean(activeNodes)

    /** Runtime settings with this store as the `default` context store. */
    fun settings(): KgObject = KgObject().also { s ->
        s["contextStorage"] = KgObject().also { c ->
            c["default"] = KgObject().also { it["module"] = KgOpaque(ContextStoreFactory { this@JsonContextStore }) }
        }
    }

    private fun roundTrip(value: KgValue): KgValue =
        KgJson.stringifyOrNull(value)?.let { KgJson.parse(it) } ?: KgUndefined
}
