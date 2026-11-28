package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.testkit.RepoPaths

/** The reference Node-RED packages the tests serve (declared with `testsReadRepoFiles` in build.gradle.kts). */
internal object TestPaths {
    val EDITOR_CLIENT: String get() = RepoPaths.resolve("tools/reference/node_modules/@node-red/editor-client")
    val NODES: String get() = RepoPaths.resolve("tools/reference/node_modules/@node-red/nodes")
}
