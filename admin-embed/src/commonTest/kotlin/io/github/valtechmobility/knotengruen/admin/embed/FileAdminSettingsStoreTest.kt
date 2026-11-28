package io.github.valtechmobility.knotengruen.admin.embed

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.runTest
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlinx.io.readString
import kotlinx.io.writeString
import kotlin.random.Random
import kotlin.test.Test

/**
 * [FileAdminSettingsStore] against Node-RED's `localfilesystem` settings files (`storage/localfilesystem/settings.js`):
 * the anonymous user's settings under `"_"` in `.config.users.json`, `telemetryEnabled` in `.config.runtime.json`,
 * `JSON.stringify(section, null, 4)`, backups `<file>.backup`.
 */
class FileAdminSettingsStoreTest {
    private fun storeTest(block: suspend (dir: String) -> Unit): TestResult = runTest {
        val dir = Path(SystemTemporaryDirectory, "kg-admin-" + Random.nextLong().toULong().toString(16)).toString()
        try {
            block(dir)
        } finally {
            deleteRecursively(Path(dir))
        }
    }

    @Test
    fun aMissingUserDirReadsAsNoSettings() = storeTest { dir ->
        val store = FileAdminSettingsStore(dir)
        KgJson.stringify(store.getUserSettings()) shouldBe "{}"
        store.getTelemetryEnabled() shouldBe null
        SystemFileSystem.exists(Path(dir)) shouldBe false
    }

    @Test
    fun userSettingsAreWrittenLikeReferenceAndSurviveANewStore() = storeTest { dir ->
        FileAdminSettingsStore(dir).saveUserSettings(
            KgJson.parse("""{"editor":{"view":{"view-show-grid":true}}}""") as KgObject
        )
        read(dir, ".config.users.json") shouldBe
            "{\n    \"_\": {\n        \"editor\": {\n            \"view\": {\n" +
            "                \"view-show-grid\": true\n            }\n        }\n    }\n}"
        SystemFileSystem.exists(Path(dir, ".config.users.json.backup")) shouldBe false
        SystemFileSystem.exists(Path(dir, ".config.runtime.json")) shouldBe false
        KgJson.stringify(FileAdminSettingsStore(dir).getUserSettings()) shouldBe
            """{"editor":{"view":{"view-show-grid":true}}}"""
    }

    @Test
    fun otherUsersAndRuntimeSettingsAreKept() = storeTest { dir ->
        write(dir, ".config.users.json", """{"alice":{"a":1},"_":{"old":true}}""")
        write(dir, ".config.runtime.json", """{"_credentialSecret":"x","telemetryEnabled":false}""")
        val store = FileAdminSettingsStore(dir)
        KgJson.stringify(store.getUserSettings()) shouldBe """{"old":true}"""
        store.getTelemetryEnabled() shouldBe false
        store.saveUserSettings(KgJson.parse("""{"new":1}""") as KgObject)
        store.setTelemetryEnabled(true)
        KgJson.stringify(KgJson.parse(read(dir, ".config.users.json"))) shouldBe """{"alice":{"a":1},"_":{"new":1}}"""
        read(dir, ".config.runtime.json") shouldBe
            "{\n    \"_credentialSecret\": \"x\",\n    \"telemetryEnabled\": true\n}"
        read(dir, ".config.users.json.backup") shouldBe """{"alice":{"a":1},"_":{"old":true}}"""
        read(dir, ".config.runtime.json.backup") shouldBe """{"_credentialSecret":"x","telemetryEnabled":false}"""
        FileAdminSettingsStore(dir).getTelemetryEnabled() shouldBe true
    }

    @Test
    fun anEmptyFileIsRestoredFromItsBackupAndInvalidJsonReadsAsEmpty() = storeTest { dir ->
        write(dir, ".config.users.json", "")
        write(dir, ".config.users.json.backup", "\uFEFF{\"_\":{\"b\":2}}")
        KgJson.stringify(FileAdminSettingsStore(dir).getUserSettings()) shouldBe """{"b":2}"""
        read(dir, ".config.users.json") shouldBe "\uFEFF{\"_\":{\"b\":2}}"
        write(dir, ".config.users.json", "{nope")
        val store = FileAdminSettingsStore(dir)
        KgJson.stringify(store.getUserSettings()) shouldBe "{}"
        write(dir, ".config.users.json", "")
        write(dir, ".config.users.json.backup", "")
        KgJson.stringify(store.getUserSettings()) shouldBe "{}"
    }

    @Test
    fun theEditorsSettingsSurviveAnAdminRestart(): TestResult {
        val dir = Path(SystemTemporaryDirectory, "kg-admin-" + Random.nextLong().toULong().toString(16)).toString()
        return adminTest({}, testAdminConfig.copy(settingsStore = FileAdminSettingsStore(dir))) {
            try {
                client.post("$base/settings/user") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"telemetryEnabled":true,"editor":{"view":{"grid":true}}}""")
                }.status shouldBe HttpStatusCode.NoContent
                admin.stop()
                val restarted =
                    KnotengruenAdmin(knotengruen, testAdminConfig.copy(settingsStore = FileAdminSettingsStore(dir)))
                val port = restarted.start(port = 0, host = "127.0.0.1")
                try {
                    client.get("http://127.0.0.1:$port/settings/user").bodyAsText() shouldBe
                        """{"editor":{"view":{"grid":true}}}"""
                    val settings = json(client.get("http://127.0.0.1:$port/settings").bodyAsText()) as KgObject
                    settings["telemetryEnabled"] shouldBe KgBool(true)
                } finally {
                    restarted.stop()
                }
            } finally {
                deleteRecursively(Path(dir))
            }
        }
    }

    private fun read(dir: String, name: String) =
        SystemFileSystem.source(Path(dir, name)).buffered().use { it.readString() }

    private fun write(dir: String, name: String, text: String) {
        SystemFileSystem.createDirectories(Path(dir))
        SystemFileSystem.sink(Path(dir, name)).buffered().use { it.writeString(text) }
    }

    private fun deleteRecursively(p: Path) {
        if (SystemFileSystem.metadataOrNull(p)?.isDirectory == true) {
            SystemFileSystem.list(p).forEach { deleteRecursively(it) }
        }
        SystemFileSystem.delete(p, mustExist = false)
    }
}
