package io.github.valtechmobility.knotengruen.core.model

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.MissingFieldException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer

/**
 * A node's configuration object from the flow JSON (after `${ENV}` substitution), plus its credentials. [deployed] is
 * the definition as deployed, before the substitution (default: [raw]); the deploy diff compares that one.
 */
public class NodeConfig(public val raw: KgObject, public val credentials: KgObject, public val deployed: KgObject) {
    public constructor(raw: KgObject, credentials: KgObject = KgObject()) : this(raw, credentials, raw)

    public val id: String get() = string("id")!!
    public val type: String get() = string("type")!!

    /** Flow (tab) or subflow-instance id. */
    public val z: String? get() = string("z")

    /** Group id. */
    public val g: String? get() = string("g")
    public val name: String? get() = string("name")?.takeIf { it.isNotEmpty() }

    /** Original id inside a subflow template (Node-RED `_alias`). */
    public val alias: String? get() = string("_alias")

    /** `wires[port] = target node ids`. */
    public val wires: List<List<String>>
        get() = (raw["wires"] as? KgArray)?.items?.map { port ->
            (port as? KgArray)?.items?.mapNotNull { (it as? KgString)?.value } ?: emptyList()
        } ?: emptyList()

    public operator fun get(key: String): KgValue = raw[key]

    /** The property as a string if it is one (no coercion). */
    public fun string(key: String): String? = (raw[key] as? KgString)?.value

    /**
     * The configuration as Node-RED's deploy diff (`flows/util.js` `diffNodes`) compares it: every property of
     * [deployed] (so `${ENV}` references, not their values) except `x`, `y` and `wires` (a copy). Knotengruen extension
     *, for nodes that store it next to persisted state.
     */
    public fun diffedProperties(): KgObject = KgObject().also { o ->
        deployed.entries().forEach { (k, v) -> if (k !in UNDIFFED) o[k] = v.deepClone() }
    }

    /** `diffNodes` without a change: [other] has the same [diffedProperties] (`RED.util.compareObjects` per key). */
    public fun sameDiffedProperties(other: KgValue): Boolean {
        val stored = (other as? KgObject)?.entries()?.filter { it.first !in UNDIFFED } ?: return false
        val current = diffedProperties()
        return stored.size == current.keys().size && stored.all { (k, v) -> KgUtil.compareObjects(current[k], v) }
    }

    /**
     * Decodes the configuration ([raw], after `${ENV}` substitution, without credentials) into [T] with
     * [deserializer] (Knotengruen extension). The object is converted like `JSON.stringify` (see
     * [toJsonElement]: undefined properties are left out, NaN becomes `null`), so integral numbers decode into `Int`
     * and `Long` properties. With [defaultJson], editor fields such as `id`, `type`, `z`, `x`, `y` and `wires` that
     * [T] does not declare are ignored, and unquoted numbers and booleans decode into `String` properties
     * (`isLenient`); strings like `"5"` or `"true"` decode into numbers and booleans with any [Json] (an empty
     * editor field `""` does not: use a `String` or nullable property for it). Credentials are not part of it (as
     * in Node-RED, where a node gets them separately as `this.credentials`): use [decodeCredentials].
     * @throws NodeConfigException if the configuration does not match [T]. Its message names the node and the
     *   failing property, never a value (a substituted `${ENV}` value may be a secret), and it has no cause
     *   (kotlinx-serialization messages quote the input).
     */
    public fun <T> decode(deserializer: DeserializationStrategy<T>, json: Json = defaultJson): T = try {
        json.decodeFromJsonElement(deserializer, raw.toJsonElement())
    } catch (e: Exception) {
        throw failure("configuration", e, deserializer)
    }

    /**
     * Decodes [credentials] (the values declared in `NodeType.credentials`) into [T] with [deserializer], like
     * [decode].
     * @throws NodeConfigException if the credentials do not match [T]; like [decode]'s, it names the node and the
     *   failing property but carries no value and no cause.
     */
    public fun <T> decodeCredentials(deserializer: DeserializationStrategy<T>, json: Json = defaultJson): T = try {
        json.decodeFromJsonElement(deserializer, credentials.toJsonElement())
    } catch (e: Exception) {
        throw failure("credentials", e, deserializer)
    }

    /**
     * A [NodeConfigException] that describes [e] without the input values kotlinx-serialization (or a custom
     * serializer) puts into its messages (`Failed to parse literal '"…"'`, `JSON input: …`): only property names.
     */
    private fun failure(what: String, e: Exception, deserializer: DeserializationStrategy<*>) =
        NodeConfigException(string("id"), string("type"), "Invalid $what of ${nodeLabel()}: ${reason(e, deserializer)}")

    private fun reason(e: Exception, deserializer: DeserializationStrategy<*>): String {
        val message = e.message.orEmpty()
        val missing = (e as? MissingFieldException)?.missingFields
        if (!missing.isNullOrEmpty()) return "missing ${missing.joinToString(", ") { "'$it'" }}"
        // the message also quotes input values, which might look like a path: only accept paths made of the
        // property names of the target type (and list indices); map keys are data, so such paths are not shown
        val names = elementNames(deserializer.descriptor)
        val path = elementPath.findAll(message).map { it.groupValues[1] }.firstOrNull { validPath(it, names) }
        if (path != null) return "invalid value at $path"
        // kotlinx-serialization starts the message with the unknown key, before any quoted input
        unknownKey.find(message)?.let { return "unknown property '${it.groupValues[1]}'" }
        return "does not match ${deserializer.descriptor.serialName}"
    }

    private fun validPath(path: String, names: Set<String>): Boolean {
        val rest = path.removePrefix("$")
        var index = 0
        while (index < rest.length) {
            val segment = pathSegment.matchAt(rest, index) ?: return false
            val name = segment.groupValues[1].ifEmpty { segment.groupValues[2] }
            if (name !in names && !name.all { it.isDigit() }) return false
            index = segment.range.last + 1
        }
        return rest.isNotEmpty()
    }

    /** All element (property) names of [descriptor] and of the types it contains. */
    private fun elementNames(descriptor: SerialDescriptor): Set<String> {
        val names = mutableSetOf<String>()
        val seen = mutableSetOf<String>()
        fun collect(d: SerialDescriptor) {
            if (!seen.add(d.serialName)) return
            if (d.kind == StructureKind.CLASS || d.kind == StructureKind.OBJECT) {
                for (i in 0 until d.elementsCount) names += d.getElementName(i)
            }
            for (i in 0 until d.elementsCount) collect(d.getElementDescriptor(i))
        }
        collect(descriptor)
        return names
    }

    private fun nodeLabel() = "node ${string("id") ?: "?"} (${string("type") ?: "?"})"

    public companion object {
        /**
         * The default [Json] of [decode] and [decodeCredentials]: `Json { ignoreUnknownKeys = true; isLenient = true }`
         * (node configurations carry editor fields such as `x`, `y` and `wires`).
         */
        public val defaultJson: Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private val UNDIFFED = setOf("x", "y", "wires")

        // kotlinx-serialization 1.7 (jvm/android): "… at element: $.a"; 1.8+ (js): "… at path: $.a.b[0]"
        private val elementPath = Regex("""at (?:element|path): (\$\S*)""")
        private val pathSegment = Regex("""\.([^.\[\]]+)|\[(\d+)\]""")
        private val unknownKey =
            Regex("""^(?:Unexpected JSON token at offset -?\d+: )?Encountered an unknown key '([^']*)'""")
    }
}

/** [NodeConfig.decode] with the serializer of [T] from [json]'s serializers module. */
public inline fun <reified T> NodeConfig.decode(json: Json = NodeConfig.defaultJson): T =
    decode(json.serializersModule.serializer<T>(), json)

/** [NodeConfig.decodeCredentials] with the serializer of [T] from [json]'s serializers module. */
public inline fun <reified T> NodeConfig.decodeCredentials(json: Json = NodeConfig.defaultJson): T =
    decodeCredentials(json.serializersModule.serializer<T>(), json)

/**
 * A node's configuration or credentials could not be decoded ([NodeConfig.decode], [NodeConfig.decodeCredentials]).
 * [nodeId] and [nodeType] are null if the configuration has none.
 */
public class NodeConfigException(public val nodeId: String?, public val nodeType: String?, message: String) :
    IllegalArgumentException(message)
