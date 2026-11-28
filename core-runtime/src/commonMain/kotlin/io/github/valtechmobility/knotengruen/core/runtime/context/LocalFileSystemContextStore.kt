package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgUtil
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.isTruthy
import io.github.valtechmobility.knotengruen.core.model.toJsNumber
import io.github.valtechmobility.knotengruen.core.model.toJsString
import io.github.valtechmobility.knotengruen.core.runtime.I18n
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeLog
import io.github.valtechmobility.knotengruen.core.runtime.Translator
import io.github.valtechmobility.knotengruen.core.runtime.errorMessageOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/**
 * Port of Node-RED's `localfilesystem` context store (`runtime/lib/nodes/context/localfilesystem.js`). Files are
 * interchangeable with a Node-RED userDir:
 * ```
 * <dir>/<base>/global/global.json
 * <dir>/<base>/<flowId>/flow.json
 * <dir>/<base>/<flowId>/<nodeId>.json      (scope "nodeId:flowId")
 * ```
 * written as `JSON.stringify(value, null, 4)` (circular references dropped, like `json-stringify-safe` with a
 * cycle replacer returning undefined) to `<file>.<Date.now()>.tmp` and renamed into place.
 *
 * Config (`settings.contextStorage.<name>.config`): `base` (default `"context"`), `dir` (default
 * `settings.userDir`, which [ContextManager] copies into `config.settings.userDir` like Node-RED), `cache` (default
 * true: all files are loaded on [open], writes are flushed after `flushInterval` seconds, default 30, and on
 * [close]). Node-RED's `NODE_RED_HOME`/`HOME` fallbacks are not available: without `dir` and `userDir` the store is
 * unsupported.
 *
 * File I/O is blocking kotlinx-io `SystemFileSystem` (JVM, Android, Node.js). Calls must come from the runtime's
 * single-threaded dispatcher (DECISIONS D8). The flush timer runs in [scope]; if none is given, [open] uses a new
 * scope on the caller's dispatcher (the runtime dispatcher, or the test dispatcher with virtual time) that [close]
 * cancels.
 */
public class LocalFileSystemContextStore(
    config: KgObject,
    private val log: RuntimeLog = RuntimeLog(),
    /** Translator of the log/error texts (D48: no default, the catalogs are not part of core-runtime). */
    private val translator: Translator,
    private val scope: CoroutineScope? = null,
) : ContextStore {
    /** `<dir>/<base>`: the directory holding the scope directories. */
    public val storageBaseDir: Path = basePath(config)
    private val cache: MemoryContextStore? =
        if (!config.containsKey("cache") || config["cache"].isTruthy()) MemoryContextStore() else null
    private var flushInterval: Long = if (config.containsKey("flushInterval")) {
        // Math.max(0, NaN) is NaN, which setTimeout treats as 0
        val millis = maxOf(0.0, config["flushInterval"].toJsNumber()) * MILLIS_PER_SECOND
        if (millis.isNaN()) 0L else millis.toLong()
    } else {
        DEFAULT_FLUSH_INTERVAL_MS
    }
    private val pendingWrites = LinkedHashSet<String>()
    private val knownCircularRefs = mutableSetOf<String>()
    private var closing = false
    private var pendingWriteTimeout: Job? = null
    private var timerScope: CoroutineScope? = scope
    private var ownsTimerScope = false

    private fun t(key: String, vararg params: Pair<String, Any?>) =
        translator.translate("${I18n.RUNTIME_NAMESPACE}:context.localfilesystem.$key", params.toMap())

    override suspend fun open() {
        ensureTimerScope()
        val cache = cache
        if (cache == null) {
            SystemFileSystem.createDirectories(storageBaseDir)
            return
        }
        if (!SystemFileSystem.exists(storageBaseDir)) {
            SystemFileSystem.createDirectories(storageBaseDir)
            return
        }
        for (file in listFiles(storageBaseDir)) {
            val (dir, name) = file
            val scope = when {
                dir == "global" -> "global"
                name == "flow.json" -> dir
                else -> name.removeSuffix(JSON_EXTENSION) + ":" + dir
            }
            val contextFile = Path(storageBaseDir, dir, name)
            val text = readTextOrNull(contextFile)
            val data = try {
                if (text.isNullOrEmpty()) KgObject() else KgJson.parse(text)
            } catch (_: Exception) {
                throw ContextStoreException(t("invalid-json", "file" to contextFile.toString()))
            }
            (data as? KgObject)?.entries()?.forEach { (key, value) -> cache.set(scope, key, value) }
        }
    }

    override suspend fun close() {
        closing = true
        if (cache != null) {
            pendingWriteTimeout?.cancel()
            pendingWriteTimeout = null
            flushInterval = 0
            // Always flush pending writes on close, even if no timeout was pending
            flushPendingWrites()
        }
        if (ownsTimerScope) timerScope?.cancel()
    }

    /**
     * Writes the pending cached changes now (extension) and cancels the pending flush timer; later sets
     * schedule a new one. Runs synchronously on the runtime dispatcher, so it cannot interleave with the timer's
     * flush or [close]. Without cache every set is written immediately, so there is nothing to do; after [close]
     * nothing is written any more (like sets after close, which are never scheduled).
     */
    override suspend fun flush() {
        if (cache == null || closing || pendingWrites.isEmpty()) return
        pendingWriteTimeout?.cancel()
        flushPendingWrites()
    }

    override suspend fun get(scope: String, key: String): KgValue {
        cache?.let { return it.get(scope, key) }
        val data = readScope(scope) ?: return KgUndefined
        return getProperty(data, key)
    }

    /** Multi-key get: one cache lookup, or one file read without cache. */
    override suspend fun get(scope: String, keys: List<String>): List<KgValue> {
        cache?.let { return it.get(scope, keys) }
        val data = readScope(scope) ?: return keys.map { KgUndefined }
        return keys.map { getProperty(data, it) }
    }

    override suspend fun set(scope: String, key: String, value: KgValue) {
        val cache = cache
        if (cache != null) {
            cache.set(scope, key, value)
            schedulePendingWrite(scope)
            return
        }
        val path = storagePath(scope)
        val obj = readScope(scope) ?: KgObject()
        KgUtil.setObjectProperty(obj, key, value)
        writeFileAtomic(path, stringify(scope, obj))
    }

    /**
     * Multi-key set: with cache one cache update and one pending write (keys before an invalid key stay
     * set and are flushed); without cache one file read and one write, and nothing is written if a key is invalid
     * (like Node-RED).
     */
    override suspend fun set(scope: String, keys: List<String>, values: List<KgValue>) {
        val cache = cache
        if (cache != null) {
            // keys set before an invalid key stay in the cache: mark the scope pending anyway (Node-RED's callback
            // form does the same), so they are persisted
            try {
                cache.set(scope, keys, values)
            } finally {
                schedulePendingWrite(scope)
            }
            return
        }
        val path = storagePath(scope)
        val obj = readScope(scope) ?: KgObject()
        keys.forEachIndexed { i, key -> KgUtil.setObjectProperty(obj, key, values.getOrElse(i) { KgNull }) }
        writeFileAtomic(path, stringify(scope, obj))
    }

    /** Marks [scope] for the next flush and starts the flush timer unless one is pending or the store is closing. */
    private suspend fun schedulePendingWrite(scope: String) {
        pendingWrites += scope
        // A pending write handles this, or we're closing and the close() flush handles it
        if (pendingWriteTimeout != null || closing) return
        val interval = flushInterval
        pendingWriteTimeout = ensureTimerScope().launch {
            delay(interval)
            flushPendingWrites()
        }
    }

    /** The parsed file of [scope] without cache; null for a missing or empty file. */
    private fun readScope(scope: String): KgValue? {
        val text = readTextOrNull(storagePath(scope))
        return if (text.isNullOrEmpty()) null else KgJson.parse(text)
    }

    private fun getProperty(data: KgValue, key: String): KgValue = try {
        KgUtil.getObjectProperty(data, key)
    } catch (e: InvalidExpressionException) {
        throw e
    } catch (_: Exception) {
        KgUndefined
    }

    override suspend fun keys(scope: String): List<String> {
        cache?.let { return it.keys(scope) }
        val text = readTextOrNull(storagePath(scope))
        if (text.isNullOrEmpty()) return emptyList()
        return (KgJson.parse(text) as? KgObject)?.keys() ?: emptyList()
    }

    override suspend fun delete(scope: String) {
        cache?.delete(scope)
        pendingWrites -= scope
        // an unsafe scope id never had a file
        if (scope.split(':').all { isSafeId(it) }) removeRecursively(storagePath(scope))
    }

    override suspend fun clean(activeNodes: List<String>) {
        val active = activeNodes.toSet()
        cache?.clean(activeNodes)
        knownCircularRefs.clear()
        if (!SystemFileSystem.exists(storageBaseDir)) return
        for ((dir, name) in listFiles(storageBaseDir)) {
            when {
                // never clean global
                dir == "global" -> Unit

                // Flow removed - remove the whole dir
                dir !in active -> removeRecursively(Path(storageBaseDir, dir))

                // Node removed - remove the context file
                name != "flow.json" && name.removeSuffix(JSON_EXTENSION) !in active ->
                    removeRecursively(Path(storageBaseDir, dir, name))
            }
        }
    }

    /**
     * After [ContextManager.clear]: drops pending writes (they would recreate removed scopes as `{}` files) and
     * removes the `global` directory if it is empty.
     */
    internal fun discardPendingWrites() {
        pendingWriteTimeout?.cancel()
        pendingWriteTimeout = null
        pendingWrites.clear()
        val globalDir = Path(storageBaseDir, "global")
        val isDir = SystemFileSystem.metadataOrNull(globalDir)?.isDirectory == true
        if (isDir && SystemFileSystem.list(globalDir).isEmpty()) SystemFileSystem.delete(globalDir, mustExist = false)
    }

    private suspend fun ensureTimerScope(): CoroutineScope = timerScope ?: CoroutineScope(
        currentCoroutineContext().minusKey(Job) + SupervisorJob()
    ).also {
        timerScope = it
        ownsTimerScope = true
    }

    private fun flushPendingWrites() {
        val scopes = pendingWrites.toList()
        pendingWrites.clear()
        val newContext = cache!!.export()
        var error: Exception? = null
        for (scope in scopes) {
            val json = stringify(scope, newContext[scope] ?: KgObject())
            log.log(LogLevel.DEBUG, "Flushing localfilesystem context scope $scope")
            try {
                writeFileAtomic(storagePath(scope), json)
            } catch (e: Exception) {
                if (error == null) error = e
            }
        }
        pendingWriteTimeout = null
        error?.let { log.log(LogLevel.ERROR, t("error-write", "message" to errorMessageOf(it))) }
    }

    /** `stringify` + the circular reference warning of Node-RED (which, as coded, warns on every other write). */
    private fun stringify(scope: String, value: KgValue): String {
        var circular = false
        val json = KgJson.stringify(decycle(value, mutableListOf()) { circular = true }, FILE_INDENT)
        if (circular && scope !in knownCircularRefs) {
            log.log(LogLevel.WARN, t("error-circular", "scope" to scope))
            knownCircularRefs += scope
        } else {
            knownCircularRefs -= scope
        }
        return json
    }

    /**
     * The file of [scope]. Hardening (RT-3, D41a): Node-RED joins the ids into the path unchecked; ids that could
     * resolve outside [storageBaseDir] fail with [IllegalArgumentException].
     */
    private fun storagePath(scope: String): Path {
        scope.split(':').firstOrNull { !isSafeId(it) }?.let {
            throw IllegalArgumentException("invalid context scope id: $it")
        }
        val name = if (':' !in scope) {
            if (scope == "global") Path(storageBaseDir, "global", scope) else Path(storageBaseDir, scope, "flow")
        } else {
            val ids = scope.split(':')
            Path(storageBaseDir, ids[1], ids[0])
        }
        return Path(name.parent!!, name.name + ".json")
    }

    private fun writeFileAtomic(finalFile: Path, content: String) {
        // To protect against file corruption, write to a tmp file first and then rename to the destination file
        val tmpFile = Path(finalFile.parent!!, "${finalFile.name}.${KnotengruenClock.System.nowMillis()}.tmp")
        writeTextFile(tmpFile, content)
        SystemFileSystem.atomicMove(tmpFile, finalFile)
    }

    private companion object {
        fun isSafeId(id: String): Boolean =
            id.isNotEmpty() && id != "." && id != ".." && id.none { it == '/' || it == '\\' || it == '\u0000' }

        fun basePath(config: KgObject): Path {
            val base = config["base"].takeIf { it.isTruthy() }?.let { (it as? KgString)?.value ?: it.toJsString() }
                ?: "context"
            val dir = config["dir"].takeIf { it.isTruthy() } as? KgString
            if (dir != null) return Path(dir.value, base)
            val userDir = (config["settings"] as? KgObject)?.get("userDir")?.takeIf { it.isTruthy() } as? KgString
                ?: throw UnsupportedFeatureException(
                    "localfilesystem context store without config.dir or settings.userDir"
                )
            return Path(userDir.value, base)
        }

        /** `listFiles`: `<dir>/<file>.json` pairs of the non-hidden directories of [base], sorted like libuv. */
        fun listFiles(base: Path): List<Pair<String, String>> =
            SystemFileSystem.list(base).map { it.name }.sorted().filter { !it.startsWith(".") }.flatMap { dir ->
                val full = Path(base, dir)
                if (SystemFileSystem.metadataOrNull(full)?.isDirectory != true) return@flatMap emptyList()
                SystemFileSystem.list(full).map { it.name }.sorted().filter { it.endsWith(".json") }.map { dir to it }
            }

        /**
         * Copy of [value] without circular references: a container that is its own ancestor is replaced by
         * undefined (omitted in objects, `null` in arrays), as `json-stringify-safe` does with Node-RED's replacer.
         */
        fun decycle(value: KgValue, ancestors: MutableList<KgValue>, onCircular: () -> Unit): KgValue {
            if (value !is KgObject && value !is KgArray) return value
            if (ancestors.any { it === value }) {
                onCircular()
                return KgUndefined
            }
            ancestors += value
            val copy = when (value) {
                is KgObject -> KgObject().also { o ->
                    value.entries().forEach { (k, v) -> o[k] = decycle(v, ancestors, onCircular) }
                }

                else -> KgArray((value as KgArray).items.mapTo(ArrayList()) { decycle(it, ancestors, onCircular) })
            }
            ancestors.removeAt(ancestors.size - 1)
            return copy
        }
    }
}

internal fun readTextOrNull(path: Path): String? {
    if (SystemFileSystem.metadataOrNull(path)?.isRegularFile != true) return null
    return SystemFileSystem.source(path).buffered().use { it.readString() }
}

/** `fs.outputFile`: writes UTF-8 [content], creating missing parent directories. */
internal fun writeTextFile(path: Path, content: String) {
    path.parent?.let { SystemFileSystem.createDirectories(it) }
    SystemFileSystem.sink(path).buffered().use { it.writeString(content) }
}

/** `fs.remove`: deletes a file or directory tree; missing paths are ignored. */
internal fun removeRecursively(path: Path) {
    val metadata = SystemFileSystem.metadataOrNull(path) ?: return
    if (metadata.isDirectory) SystemFileSystem.list(path).forEach { removeRecursively(it) }
    SystemFileSystem.delete(path, mustExist = false)
}

private const val MILLIS_PER_SECOND = 1000

/** Node-RED `localfilesystem` default `flushInterval` (30 s). */
private const val DEFAULT_FLUSH_INTERVAL_MS = 30_000L

private const val JSON_EXTENSION = ".json"

/** Store files are written with `JSON.stringify(value, null, 4)`. */
private const val FILE_INDENT = 4
