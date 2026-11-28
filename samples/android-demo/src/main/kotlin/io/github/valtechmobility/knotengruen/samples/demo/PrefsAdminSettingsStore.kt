package io.github.valtechmobility.knotengruen.samples.demo

import android.content.SharedPreferences
import io.github.valtechmobility.knotengruen.admin.embed.AdminSettingsStore
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject

/** Keeps the editor's user settings and the update-notification answer in [prefs], so they survive app restarts. */
class PrefsAdminSettingsStore(private val prefs: SharedPreferences) : AdminSettingsStore {
    override suspend fun getUserSettings(): KgObject =
        prefs.getString(KEY_USER_SETTINGS, null)?.let { KgJson.parse(it) as? KgObject } ?: KgObject()

    override suspend fun saveUserSettings(settings: KgObject) {
        prefs.edit().putString(KEY_USER_SETTINGS, KgJson.stringify(settings)).apply()
    }

    override suspend fun getTelemetryEnabled(): Boolean? =
        if (prefs.contains(KEY_TELEMETRY)) prefs.getBoolean(KEY_TELEMETRY, false) else null

    override suspend fun setTelemetryEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TELEMETRY, enabled).apply()
    }

    private companion object {
        const val KEY_USER_SETTINGS = "userSettings"
        const val KEY_TELEMETRY = "telemetryEnabled"
    }
}
