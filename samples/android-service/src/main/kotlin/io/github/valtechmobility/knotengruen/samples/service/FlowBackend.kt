package io.github.valtechmobility.knotengruen.samples.service

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Stand-in for the cloud backend that delivers flows (DECISIONS D14). A real host would download them; here they come
 * from `files/backend/flows.json` (written by tests via `adb shell run-as`) or, if missing, from the bundled asset
 * `backend/flows.json`. The version is the SHA-256 of the text, like a backend-provided revision.
 */
class FlowBackend(private val context: Context) {
    /** Flows offered by the backend. */
    class Flows(val json: String, val version: String, val source: String)

    /** The current flows of the backend. */
    fun fetch(): Flows {
        val file = File(context.filesDir, "backend/flows.json")
        val (json, source) = if (file.isFile) {
            file.readText() to file.path
        } else {
            context.assets.open(ASSET).use { it.readBytes().decodeToString() } to "asset:$ASSET"
        }
        return Flows(json, sha256(json), source)
    }

    /** The version last deployed successfully (persisted across restarts), or null. */
    var deployedVersion: String?
        get() = prefs().getString(KEY_VERSION, null)
        set(value) {
            prefs().edit().putString(KEY_VERSION, value).apply()
        }

    private fun prefs() = context.getSharedPreferences("backend", Context.MODE_PRIVATE)

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val ASSET = "backend/flows.json"
        const val KEY_VERSION = "deployedVersion"
    }
}
