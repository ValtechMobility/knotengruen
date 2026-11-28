package io.github.valtechmobility.knotengruen.admin.api

import io.github.valtechmobility.knotengruen.core.model.CredentialDef
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.isTruthy

/** `GET /credentials/:type/:id` masking (Node-RED `runtime/lib/api/flows.js#getNodeCredentials`). */
internal object Credentials {
    private val SUBFLOW = Regex("^subflow(:|$)")

    /**
     * [type] is the editor's dashed type (`http-request`); [definitions] are keyed by dashed type as in Node-RED.
     * Passwords become `has_<name>`; other defined fields are returned (or `""`).
     */
    fun mask(type: String, stored: KgObject?, definitions: Map<String, Map<String, CredentialDef>>): KgObject {
        val result = KgObject()
        if (stored == null) return result
        if (SUBFLOW.containsMatchIn(type) || type == "tab" || type == "group") {
            stored.entries().forEach { (k, v) -> result["has_$k"] = KgBool(isSet(v)) }
            return result
        }
        for ((name, def) in definitions[type].orEmpty()) {
            if (def.type == "password") {
                result["has_$name"] = KgBool(isSet(stored[name]))
            } else {
                result[name] = stored[name].takeIf { it.isTruthy() } ?: KgString("")
            }
        }
        return result
    }

    private fun isSet(v: io.github.valtechmobility.knotengruen.core.model.KgValue) =
        v != KgNull && v != KgUndefined && v != KgString("")

    fun dashed(type: String) = type.replace(Regex("\\s+"), "-")
}
