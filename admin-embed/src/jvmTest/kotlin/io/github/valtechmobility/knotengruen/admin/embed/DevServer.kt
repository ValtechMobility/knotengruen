package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.DirectoryAssetSource
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.nodes.common.CommonNodes
import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.nodes.extra.ExtraNodes
import io.github.valtechmobility.knotengruen.nodes.extra.editor.MapTiles
import io.github.valtechmobility.knotengruen.nodes.function.FunctionNodes
import io.github.valtechmobility.knotengruen.nodes.host.HostNodes
import io.github.valtechmobility.knotengruen.runtime.embed.Knotengruen
import io.github.valtechmobility.knotengruen.runtime.embed.storage.FileFlowStorage
import kotlinx.coroutines.runBlocking

/**
 * Manual dev server for editor smoke tests (`./gradlew :admin-embed:runDevServer -Pport=18803 -PuserDir=/tmp/x`):
 * the stock editor from tools/reference on the real runtime, flows and context (`localfilesystem` default store plus a
 * `memory` store) stored in `userDir`. Stop it with Ctrl-C / kill. Environment `KNOTENGRUEN_MAP_TILE_URL` sets the
 * location_switch editor's tile server (R-EXTRA-18; default OpenStreetMap).
 */
fun main(args: Array<String>): Unit = runBlocking {
    val port = args.getOrNull(0)?.toInt() ?: 18803
    val userDir = args.getOrNull(1) ?: System.getProperty("java.io.tmpdir") + "/knotengruen-dev"
    java.io.File(userDir).mkdirs()
    val knotengruen = Knotengruen {
        nodes(CommonNodes, FunctionNodes, HostNodes(), ContribNodes(), ExtraNodes())
        this.userDir = userDir
        // a persistent default store (the start node needs one) and a memory store: the Context Data sidebar's
        // store selector
        contextStorage = KgJson.parse(
            """{"default":{"module":"localfilesystem"},"memory":{"module":"memory"}}"""
        ) as KgObject
        storage = FileFlowStorage(userDir)
        // Deploy menu "Stop flows"/"Start flows"
        setting("runtimeState", mapOf("enabled" to true, "ui" to true))
        logger { println("[${it.level}] ${it.nodeType ?: ""} ${it.message}") }
    }
    knotengruen.start()
    val admin =
        KnotengruenAdmin(
            knotengruen,
            KnotengruenAdminConfig(
                DirectoryAssetSource(TestPaths.EDITOR_CLIENT),
                DirectoryAssetSource(TestPaths.NODES),
                locationSwitchMapTiles = System.getenv("KNOTENGRUEN_MAP_TILE_URL")
                    ?.let { MapTiles(it, "&copy; dev tile server") } ?: MapTiles.OPEN_STREET_MAP
            )
        )
    val bound = admin.start(port, "127.0.0.1")
    println("knotengruen editor: http://127.0.0.1:$bound/ (userDir $userDir)")
    Runtime.getRuntime().addShutdownHook(
        Thread {
            runBlocking {
                admin.stop()
                knotengruen.close()
            }
        }
    )
    kotlinx.coroutines.awaitCancellation()
}
