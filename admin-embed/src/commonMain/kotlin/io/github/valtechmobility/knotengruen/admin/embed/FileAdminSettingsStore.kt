package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepClone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.coroutines.CoroutineContext

/**
 * An [AdminSettingsStore] in the settings files of Node-RED's `localfilesystem` storage
 * (`runtime/lib/storage/localfilesystem/settings.js`) in [userDir], so a Node-RED userDir and a Knotengruen one can
 * be used interchangeably:
 * - the editor's user settings are those of the anonymous user (`"_"`, no `adminAuth`) in `.config.users.json`;
 *   other users' entries are kept;
 * - the update-notification answer is `telemetryEnabled` in `.config.runtime.json`; other keys are kept;
 * - files are `JSON.stringify(section, null, 4)`, written only when their content changes, via `<file>.$$$` renamed
 *   over the original after copying the old file to `<file>.backup` (kotlinx-io offers no fsync, unlike Node-RED);
 * - an empty file is restored from its non-empty backup; a missing or invalid file reads as `{}`. The directory is
 *   created on the first write.
 *
 * Node-RED's migration of the pre-1.2 `.config.json` is not supported. File I/O is blocking and runs in [ioContext]
 * (e.g. `Dispatchers.IO` on Android/JVM).
 */
public class FileAdminSettingsStore(
    public val userDir: String,
    private val ioContext: CoroutineContext = Dispatchers.Default,
) : AdminSettingsStore {
    private val fs = SystemFileSystem
    private val dir = Path(userDir)
    private val usersFile = Path(dir, ".config.users.json")
    private val runtimeFile = Path(dir, ".config.runtime.json")
    private val lock = Mutex()

    override suspend fun getUserSettings(): KgObject = io {
        (readSection(usersFile)[ANONYMOUS] as? KgObject)?.deepClone() as KgObject? ?: KgObject()
    }

    override suspend fun saveUserSettings(settings: KgObject): Unit = io {
        val users = readSection(usersFile)
        users[ANONYMOUS] = settings.deepClone()
        writeSection(usersFile, users)
    }

    override suspend fun getTelemetryEnabled(): Boolean? = io {
        (readSection(runtimeFile)[TELEMETRY_ENABLED] as? KgBool)?.value
    }

    override suspend fun setTelemetryEnabled(enabled: Boolean): Unit = io {
        val runtime = readSection(runtimeFile)
        runtime[TELEMETRY_ENABLED] = KgBool(enabled)
        writeSection(runtimeFile, runtime)
    }

    private suspend fun <T> io(block: () -> T): T = lock.withLock { withContext(ioContext) { block() } }

    private fun backupOf(path: Path) = Path(dir, path.name + ".backup")

    /** Node-RED `util.readFile(path, path + ".backup", {})`. */
    private fun readSection(path: Path): KgObject {
        val text = readText(path) ?: return KgObject()
        if (text.isEmpty()) {
            val backup = backupOf(path)
            if ((fs.metadataOrNull(backup)?.size ?: 0L) == 0L) return KgObject()
            copy(backup, path)
            return readSection(path)
        }
        val parsed: KgValue? = try {
            KgJson.parse(text.removePrefix("\uFEFF"))
        } catch (ignored: Exception) {
            null
        }
        return parsed as? KgObject ?: KgObject()
    }

    /** Node-RED `writeSettings` + `util.writeFile`: skipped if unchanged; backup, temp file, rename. */
    private fun writeSection(path: Path, section: KgObject) {
        val content = KgJson.stringify(section, INDENT)
        val current = readText(path)
        if (content == current) return
        if (current != null) copy(path, backupOf(path))
        fs.createDirectories(dir)
        val temp = Path(dir, path.name + ".\$\$\$")
        fs.sink(temp).buffered().use { it.writeString(content) }
        fs.atomicMove(temp, path)
    }

    private fun readText(path: Path): String? =
        if (fs.metadataOrNull(path)?.isRegularFile == true) fs.source(path).buffered().use { it.readString() } else null

    private fun copy(from: Path, to: Path) {
        val text = readText(from) ?: return
        fs.sink(to).buffered().use { it.writeString(text) }
    }

    private companion object {
        /** Node-RED's user name for settings without `adminAuth` (`runtime/lib/api/settings.js`). */
        const val ANONYMOUS = "_"
        const val TELEMETRY_ENABLED = "telemetryEnabled"
        const val INDENT = 4
    }
}
