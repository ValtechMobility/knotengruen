package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.admin.api.EditorAsset
import io.github.valtechmobility.knotengruen.admin.api.EditorNodeSet
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readBytes
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray
import kotlin.test.Test

/**
 * The `knotengruen.editor-assets` build convention bundles `src/commonTest/editor/` into the generated
 * `TestEditorFiles` (larger than the JVM's 64 KB string constant limit: `fixture/big.bin`), on every platform.
 */
class BundledEditorFilesTest {
    private fun repoFile(path: String): ByteArray =
        SystemFileSystem.source(Path(RepoPaths.resolve("admin-embed/src/commonTest/editor/$path"))).buffered()
            .use { it.readByteArray() }

    private val bigBin = ByteArray(BIG_SIZE) { i -> ((i * 31 + i / 256) % 256).toByte() }

    @Test
    fun theGeneratedSourceHoldsTheFilesWithContentTypes() {
        TestEditorFiles.ALL.keys.toList() shouldBe
            listOf("fixture/app.js", "fixture/big.bin", "icons/fixture.png", "icons/fixture.svg")
        TestEditorFiles.ALL.mapValues { it.value.contentType } shouldBe mapOf(
            "fixture/app.js" to "application/javascript",
            "fixture/big.bin" to "application/octet-stream",
            "icons/fixture.png" to "image/png",
            "icons/fixture.svg" to "image/svg+xml"
        )
        for ((path, file) in TestEditorFiles.ALL) {
            file.path shouldBe path
            val bytes = file.bytes()
            bytes.toList() shouldBe repoFile(path).toList()
            file.size shouldBe bytes.size
        }
        TestEditorFiles.ALL.getValue("fixture/big.bin").bytes().toList() shouldBe bigBin.toList()
        TestEditorFiles.ALL.getValue("fixture/app.js").bytes().decodeToString() shouldBe
            "// fixture: quotes \" ' backslash \\ dollar \${x} umlaut ä euro €\nvar fixture = \"ok\";\n"
    }

    @Test
    fun bundledFilesAreServedThroughAnEditorNodeSet() = adminTest(
        {},
        testAdminConfig.copy(extraNodeSets = listOf(fixtureSet()))
    ) {
        val png = client.get("$base/icons/fixture-module/fixture.png")
        png.headers["Content-Type"]!! shouldStartWith "image/png"
        png.readBytes().toList() shouldBe repoFile("icons/fixture.png").toList()
        client.get("$base/icons/fixture-module/fixture.svg").bodyAsText() shouldStartWith "<svg"
        // the png is hidden by the svg of the same name (Node-RED scanIconDir)
        client.get("$base/icons").bodyAsText() shouldContain """"fixture-module":["fixture.svg"]"""
        val big = client.get("$base/fixture/big.bin")
        big.headers["Content-Type"]!! shouldStartWith "application/octet-stream"
        big.readBytes().toList() shouldBe bigBin.toList()
        val js = client.get("$base/fixture/app.js")
        js.headers["Content-Type"]!! shouldStartWith "application/javascript"
        js.bodyAsText() shouldStartWith "// fixture"
    }

    private fun fixtureSet(): EditorNodeSet {
        fun assets(prefix: String) = TestEditorFiles.ALL.filterKeys { it.startsWith(prefix) }
            .mapKeys { it.key.removePrefix(prefix) }
            .mapValues { (_, file) -> EditorAsset(file.contentType) { file.bytes() } }
        return EditorNodeSet(
            "fixture-module",
            "fixture",
            "1.0.0",
            emptyList(),
            "",
            icons = assets("icons/"),
            files = assets("fixture/").mapKeys { "fixture/" + it.key }
        )
    }

    private companion object {
        const val BIG_SIZE = 100_000
    }
}
