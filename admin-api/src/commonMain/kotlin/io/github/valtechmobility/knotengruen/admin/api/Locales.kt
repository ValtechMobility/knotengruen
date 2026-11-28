package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.isTruthy

/** Message catalogs served under `/locales/<namespace>?lng=<lang>` (Node-RED `editor-api/lib/editor/locales.js`). */
internal class Locales(
    editorClient: AssetSource,
    nodes: AssetSource,
    extraNodeSets: List<EditorNodeSet> = emptyList(),
) {
    private val catalogs: Map<String, (String) -> String?> = mapOf<String, (String) -> String?>(
        "editor" to { lang -> editorClient.readText("locales/$lang/editor.json") },
        "jsonata" to { lang -> editorClient.readText("locales/$lang/jsonata.json") },
        "infotips" to { lang -> editorClient.readText("locales/$lang/infotips.json") },
        "node-red" to { lang -> nodes.readText("locales/$lang/messages.json") }
    ) +
        extraNodeSets.associate<EditorNodeSet, String, (String) -> String?> { set ->
            set.id to
                { lang -> set.messages[lang] }
        }

    /** Languages the editor catalog exists in (`i18n.availableLanguages("editor")`). */
    val languages: List<String> = editorClient.list("locales").filter {
        editorClient.read("locales/$it/editor.json") !=
            null
    }

    /**
     * The catalog of [namespace] in [lang] as Node-RED's i18n loader builds it (`@node-red/util/lib/i18n.js`):
     * `ll-CC` falls back to `ll`; v3 `_plural` keys become `_other`; non-default languages are completed from `en-US`.
     * `{}` if there is none.
     */
    fun catalog(namespace: String, lang: String): KgValue {
        if (!isValidLanguage(lang)) return KgObject()
        val read = catalogs[namespace] ?: return KgObject()
        return load(read, lang)
            ?: lang.split("-").takeIf { it.size == 2 }?.let { load(read, it[0]) }
            ?: KgObject()
    }

    /** Namespaces of the [extraNodeSets] (`GET /nodes/messages` lists only non-core catalogs). */
    val nodeSetNamespaces: List<String> = extraNodeSets.map { it.id }

    private fun load(read: (String) -> String?, lang: String): KgObject? {
        if (!LOADABLE_LANGUAGE.matches(lang)) return null
        val catalog = read(lang)?.let { migrate(KgJson.parse(it.removePrefix("\uFEFF")) as? KgObject ?: return null) }
            ?: return null
        if (lang != NodeCatalog.DEFAULT_LANG) {
            read(NodeCatalog.DEFAULT_LANG)?.let {
                merge(migrate(KgJson.parse(it.removePrefix("\uFEFF")) as KgObject), catalog)
            }
        }
        return catalog
    }

    companion object {
        private val LOADABLE_LANGUAGE = Regex("[a-z\\-]+", RegexOption.IGNORE_CASE)

        /** i18next v3 to v4: `FOO_plural` becomes `FOO_other` (unless present). */
        fun migrate(catalog: KgObject): KgObject {
            for (key in catalog.keys()) {
                val value = catalog[key]
                if (value is KgObject) {
                    migrate(value)
                } else if (key.endsWith("_plural")) {
                    val other = key.replace("_plural", "_other")
                    if (!catalog[other].isTruthy()) catalog[other] = value
                    catalog.remove(key)
                }
            }
            return catalog
        }

        /** Fills keys missing (or falsy) in [catalog] from [fallback], recursively. */
        fun merge(fallback: KgObject, catalog: KgObject) {
            for ((key, value) in fallback.entries()) {
                val existing = catalog[key]
                if (!existing.isTruthy()) {
                    catalog[key] = value
                } else if (value is KgObject && existing is KgObject) {
                    merge(value, existing)
                }
            }
        }

        private val INVALID_LANGUAGE = Regex("[^0-9a-z=\\-*]", RegexOption.IGNORE_CASE)

        fun isValidLanguage(lang: String) = !INVALID_LANGUAGE.containsMatchIn(lang)
    }
}
