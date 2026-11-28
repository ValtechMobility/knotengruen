package io.github.valtechmobility.knotengruen.core.runtime.flow

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone
import io.github.valtechmobility.knotengruen.core.runtime.env.evaluateEnvProperties
import io.github.valtechmobility.knotengruen.core.runtime.typed.TypedInputEvaluator

/** Something env vars are resolved against: a group, a flow or the runtime root. */
internal interface SettingScope {
    fun getSetting(key: String): KgValue
    fun error(message: String)
}

/** Holds evaluated env vars of a flow/group; containers are cloned on read (Node-RED `__clone__`). */
internal class EnvValues {
    private val values = LinkedHashMap<String, KgValue>()

    fun putAll(other: Map<String, KgValue>) = values.putAll(other)
    fun has(key: String) = values.containsKey(key)
    fun get(key: String): KgValue =
        values.getValue(key).let { if (it is KgObject || it is KgArray || it is KgBuffer) it.deepClone() else it }
}

/** A group within a flow (port of `flows/Group.js`). */
internal class Group(val parent: SettingScope, val def: KgObject) : SettingScope {
    val id: String = def.id
    val g: String? = def.str("g")
    private val name: KgValue = def["name"]
    private val env = EnvValues()

    fun start(credentials: KgObject?, typed: TypedInputEvaluator) {
        if (def.containsKey("env")) env.putAll(evaluateEnvProperties(this, def["env"], credentials, typed))
    }

    override fun getSetting(key: String): KgValue {
        if (key == "NR_GROUP_NAME") return name
        if (key == "NR_GROUP_ID") return KgString(id)
        val k = if (key.startsWith("\$parent.")) {
            key.substring(PARENT_ENV_PREFIX.length)
        } else if (env.has(key)) {
            return env.get(key)
        } else {
            key
        }
        return parent.getSetting(k)
    }

    override fun error(message: String) = parent.error(message)
}
