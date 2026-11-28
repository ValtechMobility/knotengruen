package io.github.valtechmobility.knotengruen.core.runtime

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.Settings

/** Read-only settings backed by a settings object (the settings.js equivalent). */
public class RuntimeSettings(private val values: KgObject = KgObject()) : Settings {
    override fun get(name: String): KgValue = values[name]
    override fun has(name: String): Boolean = values.containsKey(name)
}
