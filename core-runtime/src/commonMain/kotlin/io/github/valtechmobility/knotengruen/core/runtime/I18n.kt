package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.MessageCatalog
import io.github.valtechmobility.knotengruen.core.model.toJsString

/** Translates a namespaced message key (`ns:path.to.key`); see [I18n]. */
public fun interface Translator {
    public fun translate(key: String, params: Map<String, Any?>): String
}

/**
 * Translates message keys with i18next semantics (`ns:key`, `__param__` interpolation, unknown keys return the key
 * without namespace, unknown params stay verbatim) from [catalogs] (DECISIONS D48: the catalogs live in `*-messages`
 * modules, e.g. Node-RED's `node-red` and `runtime` namespaces in core-runtime-messages). Without a catalog for a
 * namespace every key of it translates to itself, without the namespace — see [keys].
 */
public class I18n(catalogs: List<MessageCatalog>) : Translator {
    // read-only after construction; a catalog is parsed once, thread-safely, and shared by every runtime using it (D36)
    private val loaded: Map<String, MessageCatalog> = catalogs.associateBy { it.namespace }

    /** The namespaces with a catalog. */
    public val namespaces: Set<String> get() = loaded.keys

    /** [key] may be prefixed with `namespace:`; otherwise [defaultNamespace] is used. */
    public fun translate(
        key: String,
        params: Map<String, Any?> = emptyMap(),
        defaultNamespace: String = NODES_NAMESPACE,
    ): String {
        val sep = key.indexOf(':')
        val ns = if (sep > 0) key.substring(0, sep) else defaultNamespace
        val path = if (sep > 0) key.substring(sep + 1) else key
        var value: KgValue? = loaded[ns]?.content
        for (part in path.split('.')) {
            // i18next: the key is returned unless the whole path resolves (also when a prefix is a string)
            value = (value as? KgObject)?.takeIf { it.containsKey(part) }?.get(part) ?: return path
        }
        val template = (value as? KgString)?.value ?: return path
        return interpolate(template, params)
    }

    override fun translate(key: String, params: Map<String, Any?>): String = translate(key, params, NODES_NAMESPACE)

    public companion object {
        public const val NODES_NAMESPACE: String = "node-red"
        public const val RUNTIME_NAMESPACE: String = "runtime"

        private val placeholder = Regex("__([A-Za-z0-9_.-]+?)__")

        /** No catalogs: every key translates to itself without namespace (a host that left the catalogs out). */
        public val keys: I18n = I18n(emptyList())

        /** Like the Node-RED test helper (`RED._ = v => v`): returns keys untranslated. */
        public val identity: Translator = Translator { key, _ -> key }

        internal fun interpolate(template: String, params: Map<String, Any?>): String =
            placeholder.replace(template) { m ->
                val name = m.groupValues[1]
                if (!params.containsKey(name)) {
                    m.value
                } else {
                    when (val v = params[name]) {
                        null -> ""
                        is KgValue -> v.toJsString()
                        else -> v.toString()
                    }
                }
            }
    }
}
