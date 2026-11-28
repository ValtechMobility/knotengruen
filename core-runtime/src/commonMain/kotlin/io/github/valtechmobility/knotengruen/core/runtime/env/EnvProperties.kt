// detekt: port of Node-RED flows/util.js evaluateEnvProperties; control flow mirrors the upstream code
@file:Suppress("CyclomaticComplexMethod", "NestedBlockDepth")

package io.github.valtechmobility.knotengruen.core.runtime.env

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf
import io.github.valtechmobility.knotengruen.core.runtime.flow.SettingScope
import io.github.valtechmobility.knotengruen.core.runtime.typed.PropertyScope
import io.github.valtechmobility.knotengruen.core.runtime.typed.TypedInputEvaluator

private val wholeEnvRef = Regex("^\\$\\{[^}]+\\}$")
private val anyEnvRef = Regex("\\$\\{\\S+\\}")
private val envRefs = Regex("\\$\\{([^}]+)\\}")

/**
 * Port of Node-RED's (unexported) `evaluateEnvProperty`: `${X}` → raw value, `X` → lookup, mixed → string
 * substitution (undefined → ""). An undefined result becomes "".
 */
internal fun evaluateEnvProperty(value: String, getSetting: (String) -> KgValue): KgValue {
    val result = when {
        wholeEnvRef.matches(value) -> getSetting(value.substring(2, value.length - 1))

        !anyEnvRef.containsMatchIn(value) -> getSetting(value)

        else -> return KgString(
            envRefs.replace(value) { m ->
                getSetting(m.groupValues[1]).let {
                    if (it ==
                        KgUndefined
                    ) {
                        ""
                    } else {
                        it.toJsString()
                    }
                }
            }
        )
    }
    return if (result == KgUndefined) KgString("") else result
}

/**
 * Node-RED's fake `{_flow: flow}` node used to evaluate env properties: `NR_NODE_*` are undefined, everything
 * else is looked up via [lookup]; it has no `context()`.
 */
private class EnvEvaluationScope(private val lookup: (String) -> KgValue) : PropertyScope {
    override fun getSetting(name: String): KgValue = when (name) {
        "NR_NODE_NAME", "NR_NODE_ID", "NR_NODE_PATH" -> KgUndefined
        else -> lookup(name)
    }
    override val context = null
}

/**
 * Port of `flows/util.js` `evaluateEnvProperties` for the `env` array of a flow, group or global-config node.
 * Types: `bool`, `cred` (from [credentials]), `conf-type`, `jsonata` (reports "unsupported: jsonata"), `env`
 * (resolved last, may reference siblings; a self-reference means `$parent.X`), all others via [typed]
 * (`str`, `num`, `json`, `bin`, `re`, `date`, ...; `flow`/`global` fail like in Node-RED as the fake node has
 * no context). Evaluation errors are reported via [SettingScope.error] and give undefined.
 */
internal fun evaluateEnvProperties(
    scope: SettingScope,
    env: KgValue,
    credentials: KgObject?,
    typed: TypedInputEvaluator,
): Map<String, KgValue> {
    val result = LinkedHashMap<String, KgValue>()
    val envTypes = mutableListOf<KgObject>()
    val flowScope = EnvEvaluationScope { scope.getSetting(it) }
    (env as? KgArray)?.items?.forEach { e ->
        if (e !is KgObject) return@forEach
        val name = e["name"].toJsString()
        val value = e["value"]
        val type = e["type"].toJsString()
        if (type == "env") {
            envTypes += e
            return@forEach
        }
        result[name] = try {
            when (type) {
                "bool" -> KgBool(value == KgString("true") || value == KgBool(true))

                "cred" -> if (credentials?.containsKey(name) == true) credentials[name] else value

                "jsonata" -> throw UnsupportedFeatureException("jsonata")

                "conf-type" -> value.toJsString().let { v ->
                    if (value is KgString &&
                        wholeEnvRef.matches(v)
                    ) {
                        scope.getSetting(v.substring(2, v.length - 1))
                    } else {
                        value
                    }
                }

                else -> typed.evaluateSync(value, type, flowScope, null)
            }
        } catch (e: Exception) {
            scope.error("Error evaluating env property '$name': ${errorMessageOf(e)}")
            KgUndefined
        }
    }
    val siblingScope =
        EnvEvaluationScope { key -> if (result.containsKey(key)) result.getValue(key) else scope.getSetting(key) }
    envTypes.forEach { e ->
        val name = e["name"].toJsString()
        var value = e["value"].toJsString()
        if (value == name) value = "\$parent.$name"
        result[name] =
            if (result.containsKey(
                    value
                )
            ) {
                result.getValue(value)
            } else {
                evaluateEnvProperty(value, siblingScope::getSetting)
            }
    }
    return result
}
