package io.github.valtechmobility.knotengruen.runtime.embed.storage

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.Settings
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.FileSystem
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.coroutines.CoroutineContext

/**
 * [FlowStorage] in files compatible with Node-RED's `localfilesystem` storage (`runtime/lib/storage/localfilesystem`,
 * projects disabled, `credentialSecret: false`):
 * - flows in [flowFile] (default `flows.json`, as in Node-RED's default `settings.js`), resolved against [directory]
 *   (Node-RED's `userDir`) unless absolute; Node-RED's lookup of relative names in the working directory is not
 *   supported;
 * - credentials **unencrypted** (DECISIONS D19) in `<name>_cred<ext>` — in [directory] if that file exists there,
 *   otherwise next to the flow file. Encrypted credential files (`{"$": ...}`) are rejected;
 * - JSON indented by 4 spaces if [pretty], else compact — byte-identical to Node-RED's output. Like the Node-RED
 *   runtime (DECISIONS D23) files are compact unless the runtime setting `flowFilePretty` is true; an explicit
 *   `pretty` constructor argument overrides the setting;
 * - before overwriting a file it is copied to `.<file name>.backup`; files are written to `<file>.$$$` and renamed
 *   over the original (kotlinx-io offers no fsync, unlike Node-RED);
 * - an empty file is restored from its non-empty backup; a missing or invalid file reads as `[]` / `{}`;
 * - the flow run state ([saveRuntimeFlowState]) is the key `runtimeFlowState` of `<directory>/.config.runtime.json`
 *   (Node-RED's runtime settings file: `JSON.stringify(settings, null, 4)`, written only when it changes, backup
 *   `.config.runtime.json.backup`); other keys of the file (e.g. `telemetryEnabled` of the editor) are kept.
 *
 * File I/O is blocking and runs in [ioContext] (e.g. `Dispatchers.IO` on Android/JVM).
 */
public class FileFlowStorage(
    public val directory: String,
    flowFile: String = "flows.json",
    pretty: Boolean? = null,
    private val ioContext: CoroutineContext = Dispatchers.Default,
) : FlowStorage {
    private val fs: FileSystem = SystemFileSystem
    private val dir = Path(directory)

    /** The flow file. */
    public val flowsPath: Path = Path(flowFile).let { if (it.isAbsolute) it else Path(directory, flowFile) }

    /** The credentials file (`<name>_cred<ext>`). */
    public val credentialsPath: Path by lazy {
        val name = flowsPath.name
        val ext = name.lastIndexOf('.').takeIf { it > 0 }?.let { name.substring(it) } ?: ""
        val credName = name.removeSuffix(ext) + "_cred" + ext
        Path(dir, credName).takeIf { fs.exists(it) } ?: Path(flowsPath.parent ?: dir, credName)
    }

    private val lock = Mutex()
    private var log: (LogLevel, String) -> Unit = { _, _ -> }
    private var initialLoadDone = false
    private val explicitPretty = pretty
    private var prettySetting = false

    /** Whether files are indented: the constructor argument, else the `flowFilePretty` setting (default false). */
    public val pretty: Boolean get() = explicitPretty ?: prettySetting

    override suspend fun init(log: (LogLevel, String) -> Unit) {
        this.log = log
    }

    /** Node-RED's localfilesystem storage indents only if `settings.flowFilePretty` is truthy (no projects). */
    override suspend fun init(settings: Settings, log: (LogLevel, String) -> Unit) {
        prettySetting = settings["flowFilePretty"].isTruthy()
        init(log)
    }

    override suspend fun getFlows(): KgArray = io {
        if (!initialLoadDone) {
            initialLoadDone = true
            log(LogLevel.INFO, "User directory : $directory")
            log(LogLevel.INFO, "Flows file     : $flowsPath")
        }
        readJson(flowsPath, backupOf(flowsPath), "flow") as? KgArray ?: KgArray()
    }

    override suspend fun saveFlows(flows: KgArray): Unit = io {
        writeFile(flowsPath, stringify(flows), backupOf(flowsPath))
    }

    override suspend fun getCredentials(): KgObject = io {
        val creds = readJson(credentialsPath, backupOf(credentialsPath), "credentials") as? KgObject ?: KgObject()
        if (creds.containsKey("$")) throw UnsupportedFeatureException("encrypted credentials file $credentialsPath")
        creds
    }

    override suspend fun saveCredentials(credentials: KgObject): Unit =
        io { writeFile(credentialsPath, stringify(credentials), backupOf(credentialsPath)) }

    override suspend fun getRuntimeFlowState(): String? = io {
        (readRuntimeSettings()[RUNTIME_FLOW_STATE] as? KgString)?.value
    }

    override suspend fun saveRuntimeFlowState(state: String): Unit = io {
        val settings = readRuntimeSettings()
        settings[RUNTIME_FLOW_STATE] = KgString(state)
        val content = KgJson.stringify(settings, PRETTY_INDENT)
        val current = readText(runtimeSettingsPath)
        // own temp file name: admin-embed's FileAdminSettingsStore writes the same file with `.$$$`
        if (content != current) writeFile(runtimeSettingsPath, content, runtimeSettingsBackup, ".flow-state.\$\$\$")
    }

    private val runtimeSettingsPath = Path(dir, ".config.runtime.json")
    private val runtimeSettingsBackup = Path(dir, ".config.runtime.json.backup")

    /** Node-RED `util.readFile(path, path + ".backup", {})` of the runtime settings file. */
    private fun readRuntimeSettings(): KgObject {
        val text = readText(runtimeSettingsPath) ?: return KgObject()
        if (text.isEmpty()) {
            if ((fs.metadataOrNull(runtimeSettingsBackup)?.size ?: 0L) == 0L) return KgObject()
            copy(runtimeSettingsBackup, runtimeSettingsPath)
            return readRuntimeSettings()
        }
        return try {
            KgJson.parse(text.removePrefix("\uFEFF")) as? KgObject
        } catch (ignored: Exception) {
            null
        } ?: KgObject()
    }

    private suspend fun <T> io(block: () -> T): T = lock.withLock { withContext(ioContext) { block() } }

    private fun stringify(value: KgValue) = KgJson.stringify(value, if (pretty) PRETTY_INDENT else 0)

    private fun backupOf(path: Path) = Path(path.parent ?: dir, ".${path.name}.backup")

    /** Node-RED `util.readFile`: null for a missing file or an empty file without usable backup. */
    private fun readJson(path: Path, backup: Path, type: String): KgValue? {
        val text = readText(path)
        if (text == null) {
            if (type == "flow") log(LogLevel.INFO, "Creating new $type file")
            return null
        }
        if (text.isEmpty()) {
            log(LogLevel.WARN, "Existing $type file is empty")
            val backupSize = fs.metadataOrNull(backup)?.size ?: return null
            if (backupSize == 0L) return null
            log(LogLevel.WARN, "Restoring $type file backup : $backup")
            copy(backup, path)
            return readJson(path, backup, type)
        }
        return try {
            KgJson.parse(text.removePrefix("\uFEFF"))
        } catch (ignored: Exception) {
            log(LogLevel.WARN, "Existing $type file is not valid json")
            null
        }
    }

    private fun readText(path: Path): String? =
        if (fs.metadataOrNull(path)?.isRegularFile == true) fs.source(path).buffered().use { it.readString() } else null

    private fun writeFile(path: Path, content: String, backup: Path, tempSuffix: String = ".\$\$\$") {
        if (fs.exists(path)) copy(path, backup)
        path.parent?.let { fs.createDirectories(it) }
        val temp = Path(path.parent ?: dir, path.name + tempSuffix)
        fs.sink(temp).buffered().use { it.writeString(content) }
        fs.atomicMove(temp, path)
    }

    private fun copy(from: Path, to: Path) {
        val text = readText(from) ?: return
        fs.sink(to).buffered().use { it.writeString(text) }
    }
}

/** Indentation of pretty-printed flow files (Node-RED: `JSON.stringify(flows, null, 4)`). */
private const val PRETTY_INDENT = 4

private const val RUNTIME_FLOW_STATE = "runtimeFlowState"
