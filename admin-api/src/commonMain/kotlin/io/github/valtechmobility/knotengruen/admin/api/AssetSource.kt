package io.github.valtechmobility.knotengruen.admin.api

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/**
 * Read-only access to the files of an installed npm package (`@node-red/editor-client`, `@node-red/nodes`), so the
 * editor can be served from a directory (JVM, Node.js) or from bundled app assets (Android, DECISIONS D15) without
 * extracting them.
 *
 * Paths are relative, `/`-separated and never contain empty, `.` or `..` segments (admin-api validates request paths
 * with [AssetPaths.join] before calling); `""` is the root.
 */
public interface AssetSource {
    /** The content of the file at [path], or null if there is no such file. */
    public fun read(path: String): ByteArray?

    /** Names of the entries of the directory at [path], sorted; empty if it is not a directory. */
    public fun list(path: String): List<String>
}

/** The text content (UTF-8) of the file at [path], or null if there is no such file. */
public fun AssetSource.readText(path: String): String? = read(path)?.decodeToString()

/** An [AssetSource] over the directory [root] of the file system (kotlinx-io; JVM, Android, Node.js). */
public class DirectoryAssetSource(public val root: String) : AssetSource {
    override fun read(path: String): ByteArray? {
        val file = resolve(path) ?: return null
        if (SystemFileSystem.metadataOrNull(file)?.isRegularFile != true) return null
        return SystemFileSystem.source(file).buffered().use { it.readByteArray() }
    }

    override fun list(path: String): List<String> {
        val dir = resolve(path) ?: return emptyList()
        if (SystemFileSystem.metadataOrNull(dir)?.isDirectory != true) return emptyList()
        return SystemFileSystem.list(dir).map { it.name }.sorted()
    }

    private fun resolve(path: String): Path? {
        if (path.isEmpty()) return Path(root)
        val segments = AssetPaths.segments(path) ?: return null
        return segments.fold(Path(root)) { path, segment -> Path(path, segment) }
    }

    override fun toString(): String = "DirectoryAssetSource($root)"
}

/** Validation of asset paths built from request URLs. */
public object AssetPaths {
    /** [segments] joined with `/`, or null if any segment is empty, `.`, `..` or contains a separator. */
    public fun join(segments: List<String>): String? =
        segments.takeIf { s -> s.isNotEmpty() && s.all { isSafe(it) } }?.joinToString("/")

    /** The segments of [path], or null if it is not a safe relative path. */
    public fun segments(path: String): List<String>? = path.split('/').takeIf { s -> s.all { isSafe(it) } }

    private fun isSafe(segment: String) =
        segment.isNotEmpty() && segment != "." && segment != ".." && '\\' !in segment && '/' !in segment
}
