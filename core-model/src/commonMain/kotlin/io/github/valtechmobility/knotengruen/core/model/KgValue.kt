package io.github.valtechmobility.knotengruen.core.model

/**
 * A JavaScript value as seen by Node-RED nodes (see docs/project/DECISIONS.md D4).
 *
 * Containers ([KgArray], [KgObject]) are mutable and compared by identity with `==`, like JS objects;
 * use [deepEquals] for structural comparison. Primitives are immutable value classes.
 */
public sealed class KgValue {
    public companion object {
        /** Converts plain Kotlin values (null, Boolean, Number, String, ByteArray, List, Map) into a [KgValue]. */
        public fun of(value: Any?): KgValue = when (value) {
            null -> KgNull
            is KgValue -> value
            is Boolean -> KgBool(value)
            is Number -> KgNumber(value.toDouble())
            is String -> KgString(value)
            is ByteArray -> KgBuffer(value)
            is List<*> -> KgArray(value.mapTo(mutableListOf()) { of(it) })
            is Map<*, *> -> KgObject().also { o -> value.forEach { (k, v) -> o[k.toString()] = of(v) } }
            else -> KgOpaque(value)
        }
    }
}

public data object KgUndefined : KgValue()

public data object KgNull : KgValue()

public data class KgBool(val value: Boolean) : KgValue()

/** JS numbers are IEEE-754 doubles. `==` follows Kotlin semantics (NaN == NaN); use [strictEquals] for JS `===`. */
public data class KgNumber(val value: Double) : KgValue() {
    override fun toString(): String = formatJsNumber(value)
}

public data class KgString(val value: String) : KgValue()

public class KgArray(public val items: MutableList<KgValue> = mutableListOf()) : KgValue() {
    public val size: Int get() = items.size
    public operator fun get(index: Int): KgValue = items.getOrElse(index) { KgUndefined }
    override fun toString(): String = "KgArray(${KgJson.stringifyOrNull(this)})"
}

/** A JS plain object. Key iteration follows JS rules: integer-like keys ascending, then insertion order. */
public class KgObject : KgValue() {
    private val map = LinkedHashMap<String, KgValue>()

    public val size: Int get() = map.size

    public operator fun get(key: String): KgValue = map[key] ?: KgUndefined

    public operator fun set(key: String, value: KgValue) {
        map[key] = value
    }

    public fun containsKey(key: String): Boolean = map.containsKey(key)

    public fun remove(key: String): KgValue? = map.remove(key)

    public fun keys(): List<String> {
        val (indices, others) = map.keys.partition { isArrayIndex(it) }
        return if (indices.isEmpty()) others else indices.sortedBy { it.toLong() } + others
    }

    public fun entries(): List<Pair<String, KgValue>> = keys().map { it to map.getValue(it) }

    override fun toString(): String = "KgObject(${KgJson.stringifyOrNull(this)})"

    private companion object {
        fun isArrayIndex(key: String): Boolean = key.isNotEmpty() &&
            key.length <= MAX_INDEX_DIGITS && key.all { it in '0'..'9' } &&
            (key == "0" || key[0] != '0') && key.toLong() < MAX_ARRAY_LENGTH
    }
}

/** A Node.js Buffer. */
public class KgBuffer(public val bytes: ByteArray) : KgValue() {
    override fun toString(): String = "KgBuffer(${bytes.joinToString(",")})"
}

/** A JS Date, stored as epoch milliseconds. */
public data class KgDate(val epochMillis: Double) : KgValue()

/** A host object that is passed by reference and never cloned or serialised (e.g. HTTP req/res). */
public class KgOpaque(public val value: Any) : KgValue() {
    override fun toString(): String = "KgOpaque($value)"
}

/** Deep copy like Node-RED's `RED.util.cloneMessage`; [KgOpaque] values are shared, not copied. */
public fun KgValue.deepClone(): KgValue = when (this) {
    is KgArray -> KgArray(items.mapTo(ArrayList(items.size)) { it.deepClone() })
    is KgObject -> KgObject().also { copy -> entries().forEach { (k, v) -> copy[k] = v.deepClone() } }
    is KgBuffer -> KgBuffer(bytes.copyOf())
    else -> this
}

/** Structural equality; NaN equals NaN, opaque values compare by reference. */
public fun KgValue.deepEquals(other: KgValue): Boolean = when {
    this === other -> true

    this is KgArray && other is KgArray ->
        size == other.size && items.indices.all { items[it].deepEquals(other.items[it]) }

    this is KgObject && other is KgObject ->
        size == other.size && keys().all { other.containsKey(it) && this[it].deepEquals(other[it]) }

    this is KgBuffer && other is KgBuffer -> bytes.contentEquals(other.bytes)

    this is KgOpaque && other is KgOpaque -> value === other.value

    else -> this == other
}
