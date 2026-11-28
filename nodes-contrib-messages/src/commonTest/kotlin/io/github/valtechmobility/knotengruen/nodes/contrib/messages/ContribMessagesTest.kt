// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.contrib.messages

import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.testkit.RepoPaths
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlin.test.Test

/** D48: the packages hard-code their texts; the catalogs keep the exact upstream wording. */
class ContribMessagesTest {
    private val sources = mapOf(
        "node-red-contrib-throttle/throttle" to "node-red-contrib-throttle/throttle.js",
        "node-red-contrib-counter/counter" to "node-red-contrib-counter/counter.js"
    )

    private fun leaves(value: KgValue, path: String = ""): List<Pair<String, String>> = when (value) {
        is KgObject -> value.keys().flatMap { leaves(value[it], if (path.isEmpty()) it else "$path.$it") }
        is KgString -> listOf(path to value.value)
        else -> emptyList()
    }

    @Test
    fun `one catalog per ported node set`() {
        ContribMessages.catalogs.map { it.namespace } shouldContainExactly sources.keys.sorted()
    }

    @Test
    fun `every text is the package's own wording`() {
        ContribMessages.catalogs.forEach { catalog ->
            val file = "tools/reference/node_modules/${sources.getValue(catalog.namespace)}"
            val js = SystemFileSystem.source(Path(RepoPaths.resolve(file))).buffered().use { it.readString() }
            val texts = leaves(catalog.content)
            (texts.isNotEmpty()) shouldBe true
            texts.forEach { (key, text) ->
                // the literal parts between __placeholders__ appear in the package source
                text.split(Regex("__[A-Za-z0-9_.-]+__")).filter { it.isNotEmpty() }.forEach { part ->
                    withClue("${catalog.namespace}:$key") { js shouldContain part }
                }
            }
        }
    }
}
