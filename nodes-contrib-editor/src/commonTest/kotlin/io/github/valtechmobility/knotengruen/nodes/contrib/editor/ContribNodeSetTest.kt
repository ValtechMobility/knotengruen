// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.contrib.editor

import io.github.valtechmobility.knotengruen.nodes.contrib.ContribNodes
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.test.Test

/** R-CONTRIB-1: node sets as the npm packages register them, editor files bundled unchanged. */
class ContribNodeSetTest {
    private fun packageFile(path: String): ByteArray =
        SystemFileSystem.source(Path(RepoPaths.resolve("tools/reference/node_modules/$path"))).buffered()
            .use { it.readByteArray() }

    @Test
    fun `ContribNodes registers throttle and counter in the packages' node sets`() {
        ContribNodes().types.map { it.type to it.nodeSet } shouldContainExactly listOf(
            "throttle" to "node-red-contrib-throttle/throttle",
            "counter" to "node-red-contrib-counter/counter"
        )
        ContribNodeSet.ALL.map { it.id } shouldContainExactly listOf(
            "node-red-contrib-throttle/throttle",
            "node-red-contrib-counter/counter"
        )
        ContribNodeSet.forTypes(ContribNodes().types) shouldContainExactly ContribNodeSet.ALL
        ContribNodeSet.forTypes(ContribNodes().types.drop(1)) shouldContainExactly listOf(ContribNodeSet.COUNTER)
        ContribNodeSet.forTypes(emptyList()) shouldContainExactly emptyList()
    }

    @Test
    fun `module names and versions are the ported packages'`() {
        with(ContribNodeSet.THROTTLE) {
            module shouldBe "node-red-contrib-throttle"
            version shouldBe "0.1.7"
            name shouldBe "throttle"
            types shouldContainExactly listOf("throttle")
            files.shouldBeEmpty()
        }
        with(ContribNodeSet.COUNTER) {
            module shouldBe "node-red-contrib-counter"
            version shouldBe "0.1.6"
            name shouldBe "counter"
            types shouldContainExactly listOf("counter")
            files.shouldBeEmpty()
        }
    }

    @Test
    fun `editor html and icons are the packages' files unchanged`() {
        for ((set, type) in listOf(ContribNodeSet.THROTTLE to "throttle", ContribNodeSet.COUNTER to "counter")) {
            set.html shouldBe packageFile("${set.module}/$type.html").decodeToString()
            set.icons.keys shouldContainExactly setOf("$type.png")
            val icon = set.icons.getValue("$type.png")
            icon.contentType shouldBe "image/png"
            icon.bytes().contentEquals(packageFile("${set.module}/icons/$type.png")) shouldBe true
        }
    }
}
