package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue

/**
 * `GET /settings` and user-settings merging (Node-RED `runtime/lib/api/settings.js`,
 * `editor-api/lib/admin/settings.js`).
 */
internal object RuntimeSettings {
    fun build(config: AdminConfig, languages: List<String>, telemetryEnabled: Boolean?): KgObject = KgObject().apply {
        this["httpNodeRoot"] = KgString(config.httpNodeRoot)
        this["version"] = KgString(config.version)
        this["context"] = obj(
            "default" to KgString(config.defaultContextStore ?: config.contextStores.first()),
            "stores" to strings(config.contextStores)
        )
        this["codeEditor"] = obj("lib" to KgString("monaco"), "options" to KgObject())
        this["markdownEditor"] = obj("mermaid" to obj("enabled" to KgBool(true)))
        this["libraries"] = KgArray(
            mutableListOf(
                obj(
                    "id" to KgString("local"),
                    "label" to KgString("editor:library.types.local"),
                    "user" to KgBool(false),
                    "icon" to KgString("font-awesome/fa-hdd-o")
                )
            )
        )
        if (config.flowFilePretty) this["flowFilePretty"] = KgBool(true)
        // No palette manager: modules cannot be installed at runtime (also stops the editor fetching the catalogue).
        this["externalModules"] = obj("palette" to obj("allowInstall" to KgBool(false), "allowUpload" to KgBool(false)))
        // credentials are never encrypted (D19): Node-RED's key type with `credentialSecret: false`
        this["flowEncryptionType"] = KgString("disabled")
        this["diagnostics"] = obj("enabled" to KgBool(false), "ui" to KgBool(false))
        if (telemetryEnabled != null) this["telemetryEnabled"] = KgBool(telemetryEnabled)
        // unless runtimeState.enabled is true there is no UI (no endpoint), as in Node-RED
        val runtimeState = config.runtimeState
        this["runtimeState"] = obj(
            "enabled" to KgBool(runtimeState.enabled),
            "ui" to KgBool(runtimeState.enabled && runtimeState.ui)
        )
        this["editorTheme"] = obj(
            "palette" to KgObject(),
            "projects" to obj("enabled" to KgBool(false), "workflow" to obj("mode" to KgString("manual"))),
            "multiplayer" to obj("enabled" to KgBool(false)),
            "languages" to strings(languages)
        )
    }

    /** Node-RED's settings `extend`: primitives and arrays replace, null deletes, objects merge recursively. */
    fun extend(target: KgObject, source: KgObject): KgObject {
        for ((key, value) in source.entries().asReversed()) {
            when (value) {
                is KgString, is KgNumber, is KgBool, is KgArray -> target[key] = value

                KgNull -> target.remove(key)

                is KgObject -> {
                    val existing = target[key]
                    target[key] = if (existing is KgObject) extend(existing, value) else value
                }

                else -> target[key] = value
            }
        }
        return target
    }

    private fun obj(vararg entries: Pair<String, KgValue>) = KgObject().apply {
        entries.forEach { (k, v) -> this[k] = v }
    }

    private fun strings(values: List<String>) = KgArray(values.mapTo(mutableListOf()) { KgString(it) })
}
