// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.runtime.embed.storage

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.Settings
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.runtime.embed.StorageFixtures
import io.github.valtechmobility.knotengruen.runtime.embed.deleteRecursively
import io.github.valtechmobility.knotengruen.runtime.embed.tempDir
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Port of the flows/credentials cases of `test/unit/@node-red/runtime/lib/storage/localfilesystem/index_spec.js` and
 * `util_spec.js`. Skipped: userDir defaults (NODE_RED_HOME/HOME/USERPROFILE — the host passes the directory),
 * hostname-based default file name (default is `flows.json` as in settings.js), fsync (not offered by kotlinx-io),
 * concurrent writeFile (serialised by a mutex), win32 UNC paths.
 */
class FileFlowStorageTest {
    private val testFlow = KgJson.parse("""[{"type":"tab","id":"d8be2a6d.2741d8","label":"Sheet 1"}]""") as KgArray

    private fun storageTest(block: suspend (dir: String) -> Unit): TestResult = runTest {
        val dir = tempDir()
        SystemFileSystem.createDirectories(Path(dir))
        try {
            block(dir)
        } finally {
            deleteRecursively(dir)
        }
    }

    private fun exists(vararg parts: String) = SystemFileSystem.exists(Path(parts[0], *parts.drop(1).toTypedArray()))

    private fun read(path: Path) = SystemFileSystem.source(path).buffered().use { it.readString() }

    private fun read(dir: String, name: String) = read(Path(dir, name))

    private fun write(dir: String, name: String, text: String) =
        SystemFileSystem.sink(Path(dir, name)).buffered().use { it.writeString(text) }

    private fun settings(pretty: Boolean) = object : Settings {
        override fun get(name: String) = if (name == "flowFilePretty") KgBool(pretty) else KgUndefined
    }

    private suspend fun FileFlowStorage.ready(logs: MutableList<Pair<LogLevel, String>> = mutableListOf()) =
        apply { init { level, message -> logs += level to message } }

    @Test
    fun `should handle missing flow file`() = storageTest { dir ->
        val logs = mutableListOf<Pair<LogLevel, String>>()
        val storage = FileFlowStorage(dir).ready(logs)
        exists(dir, "flows.json") shouldBe false
        storage.getFlows().size shouldBe 0
        logs.map { it.second } shouldBe
            listOf("User directory : $dir", "Flows file     : ${Path(dir, "flows.json")}", "Creating new flow file")
    }

    @Test
    fun `should handle empty flow file, no backup`() = storageTest { dir ->
        write(dir, "flows.json", "")
        val logs = mutableListOf<Pair<LogLevel, String>>()
        FileFlowStorage(dir).ready(logs).getFlows().size shouldBe 0
        logs.last() shouldBe (LogLevel.WARN to "Existing flow file is empty")
    }

    @Test
    fun `should handle empty flow file, restores backup`() = storageTest { dir ->
        write(dir, "flows.json", "")
        write(dir, ".flows.json.backup", KgJson.stringify(testFlow))
        val logs = mutableListOf<Pair<LogLevel, String>>()
        FileFlowStorage(dir).ready(logs).getFlows().deepEquals(testFlow) shouldBe true
        logs.map { it.second }.last() shouldContain "Restoring flow file backup : "
        read(dir, "flows.json") shouldBe KgJson.stringify(testFlow)
    }

    @Test
    fun `empty flow file with empty backup reads as no flows`() = storageTest { dir ->
        write(dir, "flows.json", "")
        write(dir, ".flows.json.backup", "")
        FileFlowStorage(dir).ready().getFlows().size shouldBe 0
    }

    @Test
    fun `should save flows to the default file`() = storageTest { dir ->
        val storage = FileFlowStorage(dir).ready()
        exists(dir, "flows.json") shouldBe false
        storage.saveFlows(testFlow)
        exists(dir, "flows.json") shouldBe true
        exists(dir, ".flows.json.backup") shouldBe false
        exists(dir, "flows.json.\$\$\$") shouldBe false
        storage.getFlows().deepEquals(testFlow) shouldBe true
    }

    @Test
    fun `should save flows to the specified file`() = storageTest { dir ->
        val flowFilePath = Path(dir, "test.json").toString()
        val storage = FileFlowStorage(dir, flowFile = flowFilePath).ready()
        storage.saveFlows(testFlow)
        exists(dir, "flows.json") shouldBe false
        exists(dir, "test.json") shouldBe true
        storage.getFlows().deepEquals(testFlow) shouldBe true
    }

    @Test
    fun `should format the flows file when flowFilePretty specified`() = storageTest { dir ->
        val storage = FileFlowStorage(dir, flowFile = "test.json", pretty = true).ready()
        storage.saveFlows(testFlow)
        assertTrue(read(dir, "test.json").split("\n").size > 1)
        storage.getFlows().deepEquals(testFlow) shouldBe true
        FileFlowStorage(dir, flowFile = "test.json", pretty = false).ready().saveFlows(testFlow)
        read(dir, "test.json").split("\n").size shouldBe 1
    }

    @Test
    fun `the flows file is compact unless flowFilePretty is set, like the Node-RED runtime`() = storageTest { dir ->
        FileFlowStorage(dir).ready().saveFlows(testFlow)
        read(dir, "flows.json").split("\n").size shouldBe 1
        val pretty = settings(true)
        FileFlowStorage(dir).apply { init(pretty) { _, _ -> } }.saveFlows(testFlow)
        assertTrue(read(dir, "flows.json").split("\n").size > 1)
        val compact = settings(false)
        FileFlowStorage(dir).apply { init(compact) { _, _ -> } }.saveFlows(testFlow)
        read(dir, "flows.json").split("\n").size shouldBe 1
    }

    @Test
    fun `an explicit pretty argument overrides the flowFilePretty setting`() = storageTest { dir ->
        val settings = settings(true)
        val storage = FileFlowStorage(dir, pretty = false).apply { init(settings) { _, _ -> } }
        storage.pretty shouldBe false
        storage.saveFlows(testFlow)
        read(dir, "flows.json").split("\n").size shouldBe 1
        FileFlowStorage(dir).pretty shouldBe false
    }

    @Test
    fun `should backup the flows file`() = storageTest { dir ->
        val storage = FileFlowStorage(dir, flowFile = "test.json").ready()
        storage.saveFlows(testFlow)
        exists(dir, ".test.json.backup") shouldBe false
        val content = read(dir, "test.json")
        storage.saveFlows(KgJson.parse("""[{"type":"tab","id":"bc5672ad.2741d8","label":"Sheet 2"}]""") as KgArray)
        exists(dir, ".test.json.backup") shouldBe true
        read(dir, ".test.json.backup") shouldBe content
        read(dir, "test.json") shouldNotBe content
    }

    @Test
    fun `should handle missing credentials`() = storageTest { dir ->
        val storage = FileFlowStorage(dir, flowFile = "test.json").ready()
        exists(dir, "test_cred.json") shouldBe false
        storage.getCredentials().size shouldBe 0
    }

    @Test
    fun `should handle credentials`() = storageTest { dir ->
        val storage = FileFlowStorage(dir, flowFile = "test.json").ready()
        val credentials = KgJson.parse("""{"abc":{"type":"creds"}}""") as KgObject
        storage.saveCredentials(credentials)
        exists(dir, "test_cred.json") shouldBe true
        storage.getCredentials().deepEquals(credentials) shouldBe true
    }

    @Test
    fun `should backup existing credentials`() = storageTest { dir ->
        write(dir, "test_cred.json", "{}")
        val storage = FileFlowStorage(dir, flowFile = "test.json").ready()
        storage.saveCredentials(KgJson.parse("""{"abc":{"type":"creds"}}""") as KgObject)
        exists(dir, "test_cred.json") shouldBe true
        read(dir, ".test_cred.json.backup") shouldBe "{}"
    }

    @Test
    fun `should format the creds file when flowFilePretty specified`() = storageTest { dir ->
        val storage = FileFlowStorage(dir, flowFile = "test.json", pretty = true).ready()
        val credentials = KgJson.parse("""{"abc":{"type":"creds"}}""") as KgObject
        storage.saveCredentials(credentials)
        assertTrue(read(dir, "test_cred.json").split("\n").size > 1)
        storage.getCredentials().deepEquals(credentials) shouldBe true
    }

    @Test
    fun `returns parsed JSON and ignores BOM character`() = storageTest { dir ->
        write(dir, "flows.json", "\uFEFF" + KgJson.stringify(testFlow))
        FileFlowStorage(dir).ready().getFlows().deepEquals(testFlow) shouldBe true
    }

    @Test
    fun `invalid flow JSON reads as no flows with a warning`() = storageTest { dir ->
        write(dir, "flows.json", "[{")
        write(dir, "flows_cred.json", "nope")
        val logs = mutableListOf<Pair<LogLevel, String>>()
        val storage = FileFlowStorage(dir).ready(logs)
        storage.getFlows().size shouldBe 0
        storage.getCredentials().size shouldBe 0
        logs.filter { it.first == LogLevel.WARN }.map { it.second } shouldBe
            listOf("Existing flow file is not valid json", "Existing credentials file is not valid json")
    }

    @Test
    fun `encrypted credentials are not supported`() = storageTest { dir ->
        write(dir, "flows_cred.json", """{"${'$'}":"abcdef"}""")
        assertFailsWith<UnsupportedFeatureException> { FileFlowStorage(dir).ready().getCredentials() }
            .message!! shouldContain "unsupported: encrypted credentials"
    }

    @Test
    fun `credentials live next to the flow file unless they exist in the user directory`() = storageTest { dir ->
        val sub = FileFlowStorage(dir, flowFile = "sub/my.flows.json").ready()
        sub.flowsPath shouldBe Path(dir, "sub/my.flows.json")
        sub.credentialsPath shouldBe Path(dir, "sub", "my.flows_cred.json")
        sub.saveCredentials(KgObject())
        exists(dir, "sub", "my.flows_cred.json") shouldBe true
        write(dir, "my.flows_cred.json", "{}")
        FileFlowStorage(dir, flowFile = "sub/my.flows.json").credentialsPath shouldBe Path(dir, "my.flows_cred.json")
        FileFlowStorage(dir, flowFile = "noext").credentialsPath shouldBe Path(dir, "noext_cred")
    }

    @Test
    fun `files are byte-identical to Node-RED's localfilesystem storage`() = storageTest { dir ->
        for (pretty in listOf(true, false)) {
            val storage = FileFlowStorage(Path(dir, "$pretty").toString(), pretty = pretty).ready()
            storage.saveFlows(KgJson.parse(StorageFixtures.FLOWS_1) as KgArray)
            storage.saveFlows(KgJson.parse(StorageFixtures.FLOWS_2) as KgArray)
            storage.saveCredentials(KgJson.parse(StorageFixtures.CREDENTIALS) as KgObject)
            val base = Path(dir, "$pretty")
            if (pretty) {
                read(Path(base, ".flows.json.backup")) shouldBe StorageFixtures.PRETTY_BACKUP
                read(Path(base, "flows.json")) shouldBe StorageFixtures.PRETTY_FLOWS
                read(Path(base, "flows_cred.json")) shouldBe StorageFixtures.PRETTY_CREDS
            } else {
                read(Path(base, ".flows.json.backup")) shouldBe StorageFixtures.COMPACT_BACKUP
                read(Path(base, "flows.json")) shouldBe StorageFixtures.COMPACT_FLOWS
                read(Path(base, "flows_cred.json")) shouldBe StorageFixtures.COMPACT_CREDS
            }
        }
    }
}
