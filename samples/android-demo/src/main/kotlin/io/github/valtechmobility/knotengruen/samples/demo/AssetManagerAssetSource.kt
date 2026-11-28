package io.github.valtechmobility.knotengruen.samples.demo

import android.content.res.AssetManager
import io.github.valtechmobility.knotengruen.admin.api.AssetSource
import java.io.FileNotFoundException

/**
 * An [AssetSource] over the APK assets below [root] (e.g. `editor/editor-client`): files are streamed from the APK,
 * nothing is extracted (DECISIONS D15).
 *
 * admin-api passes relative, `/`-separated paths that are already validated
 * ([io.github.valtechmobility.knotengruen.admin.api.AssetPaths]), so they are appended to [root] as they are.
 * `AssetManager.open` fails for directories and missing files (both "no such file" here); `AssetManager.list` returns
 * nothing for files and missing paths (both "not a directory").
 */
class AssetManagerAssetSource(private val assets: AssetManager, private val root: String) : AssetSource {
    override fun read(path: String): ByteArray? = try {
        assets.open(resolve(path), AssetManager.ACCESS_STREAMING).use { it.readBytes() }
    } catch (_: FileNotFoundException) {
        null
    }

    override fun list(path: String): List<String> = assets.list(resolve(path)).orEmpty().sorted()

    private fun resolve(path: String) = if (path.isEmpty()) root else "$root/$path"

    override fun toString(): String = "AssetManagerAssetSource($root)"
}
