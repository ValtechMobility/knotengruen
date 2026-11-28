// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.messages

import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * D48: the core catalogs carry only the texts the runtime can emit — those Node-RED's runtime code
 * refers to and those our Kotlin code refers to — each exactly as upstream.
 */
class CatalogKeySelectionTest {
    private val upstream: Map<String, Map<String, KgValue>> =
        KeyScan.upstreamFiles.keys.associateWith { KeyScan.upstream(it) }

    private fun shipped(namespace: String): Map<String, KgValue> =
        KeyScan.leaves(CoreRuntimeMessages.catalogs.single { it.namespace == namespace }.content)

    private val kotlinKeys by lazy { KeyScan.kotlinKeys(KeyScan.kotlinMainSources(), upstream) }

    @Test
    fun `every core key the Kotlin runtime and nodes use is shipped with Node-RED's text`() {
        kotlinKeys.getValue("node-red").size shouldBeGreaterThanOrEqual MIN_KOTLIN_NODE_KEYS
        kotlinKeys.getValue("runtime").size shouldBeGreaterThanOrEqual MIN_KOTLIN_RUNTIME_KEYS
        kotlinKeys.forEach { (namespace, keys) ->
            val shipped = shipped(namespace)
            keys.filter {
                !KeyScan.same(shipped[it], upstream.getValue(namespace)[it])
            }.map { "$namespace:$it" }.shouldBeEmpty()
        }
    }

    @Test
    fun `the shipped keys are those Node-RED's runtime code or the Kotlin code refers to`() {
        upstream.forEach { (namespace, texts) ->
            val expected = (KeyScan.jsKeys(namespace, texts.keys) + kotlinKeys.getValue(namespace)).sorted()
            shipped(namespace).keys.sorted() shouldBe expected
        }
    }

    @Test
    fun `editor-only texts are not shipped`() {
        val nodes = shipped("node-red")
        listOf(
            "common.label.name",
            "inject.inject",
            "inject.days",
            "debug.sidebar.clearLog",
            "change.label.rule",
            "httpin.label.method",
            "switch.rules.eq",
            "delay.label.rate"
        ).filter { it in nodes }.shouldBeEmpty()
        // runtime.json: texts of the Node.js server, registry and editor API, never emitted by @node-red/runtime
        val runtime = shipped("runtime")
        listOf("server.now-running", "server.install.installing", "comms.error", "api.library.error-load-flow")
            .filter { it in runtime }.shouldBeEmpty()
    }

    @Test
    fun `every shipped text equals the upstream text`() {
        upstream.forEach { (namespace, texts) ->
            shipped(namespace).filter { (key, value) -> !KeyScan.same(value, texts[key]) }.keys.shouldBeEmpty()
        }
    }

    @Test
    fun `core translation calls in Kotlin pass literal keys`() {
        // A key built at run time (variable, constant, template or concatenation) escapes the literal scan; each such
        // call site is listed here (file to call, whitespace collapsed) with the reason its keys are still covered.
        val rt = "core-runtime/src/commonMain/kotlin/io/github/valtechmobility/knotengruen/core/runtime"
        val host = "nodes-host/src/commonMain/kotlin/io/github/valtechmobility/knotengruen/nodes/host"
        val extra = "nodes-extra/src/commonMain/kotlin/io/github/valtechmobility/knotengruen/nodes/extra"
        val reviewed = listOf(
            // the node-facing `red.t` delegates to the translator
            "$rt/KnotengruenRuntime.kt: translator.translate(key, params)",
            // helpers; their prefixes are KeyScan.helperPrefixes
            "$rt/KnotengruenRuntime.kt: translator.translate(\"\${I18n.RUNTIME_NAMESPACE}:\$key\", params.toMap())",
            "$rt/context/ContextManager.kt: " +
                "translator.translate(\"\${I18n.RUNTIME_NAMESPACE}:context.\$key\", params.toMap())",
            "$rt/context/LocalFileSystemContextStore.kt: " +
                "translator.translate(\"\${I18n.RUNTIME_NAMESPACE}:context.localfilesystem.\$key\", params.toMap())",
            // when-expressions of literals ("…starting-flows" / template "…starting-modified-${…}"), both scanned
            "$rt/KnotengruenRuntime.kt: runtimeMessage( if (type == DeployType.FULL ) {",
            "$rt/KnotengruenRuntime.kt: runtimeMessage( if (type == DeployType.FULL ) {",
            "$rt/KnotengruenRuntime.kt: runtimeMessage( if (deployType == DeployType.FULL ) {",
            "$rt/KnotengruenRuntime.kt: runtimeMessage( if (deployType == DeployType.FULL ) {",
            // own namespaces (node set id constants), not the core catalogs
            "$host/HostInNode.kt: red.t(MISSING_CHANNEL)) else nodes.register(this)",
            "$host/HostOutNode.kt: red.t(HostInNode.MISSING_CHANNEL))",
            "$host/HostOutNode.kt: red.t(NO_COLLECTOR, mapOf(\"channel\" to channel)))",
            "$host/HostOutNode.kt: red.t(TOO_SLOW, params))",
            "$extra/LocationSwitchNode.kt: red.t(\"\$NS:location_switch.geojson.\${e.key}\", e.params) } ?: it.message",
            "$extra/StartNode.kt: red.t( \"\${ExtraNodes.START_ID}:start.errors.\$action\", mapOf( \"key\" to STARTED_KEY,"
        )
        KeyScan.dynamicTranslationCalls(KeyScan.kotlinMainSources()).sorted() shouldBe reviewed.sorted()
    }

    @Test
    fun `every runtime module is scanned`() {
        KeyScan.runtimeModuleCandidates().filter { it !in KeyScan.kotlinModules }.shouldBeEmpty()
    }

    private companion object {
        // sanity floors: the scan finds the keys at all (counts when the floors were set)
        const val MIN_KOTLIN_NODE_KEYS = 25
        const val MIN_KOTLIN_RUNTIME_KEYS = 15
    }
}
