// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgOpaque
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.runtime.EN_US
import io.github.valtechmobility.knotengruen.core.runtime.LogEntry
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeLog
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeSettings
import io.github.valtechmobility.knotengruen.core.runtime.json
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Records all calls, like the sinon stubs of index_spec.js. */
private class RecordingStore : ContextStore {
    val calls = mutableListOf<String>()
    override suspend fun open() {
        calls += "open"
    }
    override suspend fun close() {
        calls += "close"
    }
    override suspend fun get(scope: String, key: String): KgValue {
        calls += "get($scope,$key)"
        return KgUndefined
    }
    override suspend fun set(scope: String, key: String, value: KgValue) {
        calls +=
            "set($scope,$key,$value)"
    }
    override suspend fun keys(scope: String): List<String> {
        calls += "keys($scope)"
        return emptyList()
    }
    override suspend fun delete(scope: String) {
        calls += "delete($scope)"
    }
    override suspend fun clean(activeNodes: List<String>) {
        calls += "clean($activeNodes)"
    }
    override suspend fun flush() {
        calls += "flush"
    }
    override suspend fun get(scope: String, keys: List<String>): List<KgValue> {
        calls += "get($scope,$keys)"
        return keys.map { KgUndefined }
    }
    override suspend fun set(scope: String, keys: List<String>, values: List<KgValue>) {
        calls += "set($scope,$keys,$values)"
    }
    fun called(prefix: String) = calls.any { it.startsWith(prefix) }
}

/**
 * A memory store whose single-key `get`/`set` fail for the keys in [failing] with that message (the sinon stubs that
 * call back with an error); multi-key calls use the [ContextStore] defaults.
 */
private class FailingStore(private val failing: Map<String, String>) : ContextStore {
    private val memory = MemoryContextStore()
    override suspend fun get(scope: String, key: String): KgValue {
        failing[key]?.let { error(it) }
        return memory.get(scope, key)
    }
    override suspend fun set(scope: String, key: String, value: KgValue) {
        failing[key]?.let { error(it) }
        memory.set(scope, key, value)
    }
    override suspend fun keys(scope: String): List<String> = memory.keys(scope)
    override suspend fun delete(scope: String) = memory.delete(scope)
    override suspend fun clean(activeNodes: List<String>) = memory.clean(activeNodes)
}

/** Port of test/unit/@node-red/runtime/lib/nodes/context/index_spec.js. */
class ContextManagerTest {
    private val stub = RecordingStore()
    private val stub2 = RecordingStore()
    private val logs = mutableListOf<LogEntry>()
    private val log = RuntimeLog().also { it.addHandler { e -> logs += e } }

    private fun plugin(store: ContextStore) = KgObject().also { it["module"] = KgOpaque(ContextStoreFactory { store }) }
    private fun storage(vararg entries: Pair<String, KgValue>) = KgObject().also { o ->
        entries.forEach { (k, v) ->
            o[k] =
                v
        }
    }
    private val contextStorage get() = storage("test" to plugin(stub))
    private val contextDefaultStorage get() = storage("default" to plugin(stub2), "test" to plugin(stub))
    private val contextAlias get() = storage("default" to KgString("test"), "test" to plugin(stub))
    private val memoryStorage get() = storage("memory" to objOf("""{"module":"memory"}"""))

    private suspend fun context(vararg settings: Pair<String, KgValue>): ContextManager =
        ContextManager(RuntimeSettings(storage(*settings)), log, EN_US).also { it.load() }

    private fun s(v: String) = KgString(v)
    private infix fun KgValue.shouldEql(expected: String) = assertTrue(deepEquals(json(expected)), "$this != $expected")

    // ---- local memory ---------------------------------------------------------------------------------------------

    @Test
    fun `local memory - stores local property`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        context1.get("foo") shouldBe KgUndefined
        context1.set("foo", s("test"))
        context1.get("foo") shouldBe s("test")
    }

    @Test
    fun `local memory - stores local property - creates parent properties`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        context1.set("foo.bar", s("test"))
        context1.get("foo") shouldEql """{"bar":"test"}"""
    }

    @Test
    fun `local memory - deletes local property`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        context1.set("foo.abc.bar1", s("test1"))
        context1.set("foo.abc.bar2", s("test2"))
        context1.get("foo.abc") shouldEql """{"bar1":"test1","bar2":"test2"}"""
        context1.set("foo.abc.bar1", KgUndefined)
        context1.get("foo.abc") shouldEql """{"bar2":"test2"}"""
        context1.set("foo.abc", KgUndefined)
        context1.get("foo.abc") shouldBe KgUndefined
        context1.set("foo", KgUndefined)
        context1.get("foo") shouldBe KgUndefined
    }

    @Test
    fun `local memory - stores flow property`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        context1.flow.get("foo") shouldBe KgUndefined
        context1.flow.set("foo", s("test"))
        context1.flow.get("foo") shouldBe s("test")
    }

    @Test
    fun `local memory - stores global property`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        context1.global.get("foo") shouldBe KgUndefined
        context1.global.set("foo", s("test"))
        context1.global.get("foo") shouldBe s("test")
    }

    @Test
    fun `local memory - keeps local context local`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        val context2 = ctx.nodeContext("2", "flowA")
        context1.set("foo", s("test"))
        context1.get("foo") shouldBe s("test")
        context2.get("foo") shouldBe KgUndefined
    }

    @Test
    fun `local memory - flow context accessible to all flow nodes`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context1 = ctx.nodeContext("1", "flowA")
        val context2 = ctx.nodeContext("2", "flowA")
        context1.flow.get("foo") shouldBe KgUndefined
        context2.flow.get("foo") shouldBe KgUndefined
        context1.flow.set("foo", s("test"))
        context1.flow.get("foo") shouldBe s("test")
        context2.flow.get("foo") shouldBe s("test")
    }

    @Test
    fun `local memory - flow context not shared to nodes on other flows`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", null)
        val context1 = ctx.nodeContext("1", "flowA")
        val context2 = ctx.nodeContext("2", "flowB")
        context1.flow.set("foo", s("test"))
        context1.flow.get("foo") shouldBe s("test")
        context2.flow.get("foo") shouldBe KgUndefined
    }

    @Test
    fun `local memory - global context shared to all nodes`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", null)
        val context1 = ctx.nodeContext("1", "flowA")
        val context2 = ctx.nodeContext("2", "flowB")
        context1.global.get("foo") shouldBe KgUndefined
        context2.global.get("foo") shouldBe KgUndefined
        context1.global.set("foo", s("test"))
        context1.global.get("foo") shouldBe s("test")
        context2.global.get("foo") shouldBe s("test")
    }

    @Test
    fun `local memory - deletes context`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        var context = ctx.nodeContext("1", "flowA")
        context.get("foo") shouldBe KgUndefined
        context.set("foo", s("abc"))
        context.get("foo") shouldBe s("abc")
        ctx.delete("1", "flowA")
        context = ctx.nodeContext("1", "flowA")
        context.get("foo") shouldBe KgUndefined
    }

    @Test
    fun `local memory - deletes global context`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"foo":"bar"}"""))
        val globalContextA = ctx.nodeContext("global", null)
        globalContextA.get("foo") shouldBe s("bar")
        globalContextA.set("another", s("value"))
        ctx.delete("global", null)
        val globalContextB = ctx.nodeContext("global", null)
        globalContextB.get("foo") shouldBe s("bar")
        globalContextB.get("another") shouldBe KgUndefined
    }

    @Test
    fun `local memory - enumerates context keys - sync`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context = ctx.nodeContext("1", "flowA")
        context.keys().shouldBeEmpty()
        context.set("foo", s("bar"))
        context.keys() shouldContainExactly listOf("foo")
        context.set("abc.def", s("bar"))
        context.keys() shouldContainExactly listOf("foo", "abc")
    }

    @Test
    fun `local memory - enumerates context keys - async`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        val context = ctx.nodeContext("1", "flowA")
        context.keys("_").shouldBeEmpty()
        context.set("foo", s("bar"))
        context.keys("_") shouldContainExactly listOf("foo")
        context.set("abc.def", s("bar"))
        context.keys("_")[1] shouldBe "abc"
    }

    @Test
    fun `local memory - should enumerate only context keys when GlobalContext was given - sync`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"foo":"bar"}"""))
        ctx.flowContext("flowA", null)
        val context = ctx.nodeContext("1", "flowA")
        context.global.set("foo2", s("bar2"))
        context.global.keys() shouldContainExactly listOf("foo", "foo2")
    }

    @Test
    fun `local memory - should enumerate only context keys when GlobalContext was given - async`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"foo":"bar"}"""))
        ctx.flowContext("flowA", null)
        val context = ctx.nodeContext("1", "flowA")
        context.global.set("foo2", s("bar2"))
        context.global.keys("_") shouldContainExactly listOf("foo", "foo2")
    }

    @Test
    fun `local memory - returns functionGlobalContext value if store value undefined`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"foo":"bar"}"""))
        ctx.flowContext("flowA", null)
        ctx.nodeContext("1", "flowA").global.get("foo") shouldBe s("bar")
    }

    @Test
    fun `local memory - returns functionGlobalContext sub-value if store value undefined`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"foo":{"bar":123}}"""))
        ctx.flowContext("flowA", null)
        ctx.nodeContext("1", "flowA").global.get("foo.bar") shouldBe KgNumber(123.0)
    }

    @Test
    fun `local memory - parent - should get undefined for $parent without key`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", "flowA")
        ctx.nodeContext("0", "flowA")
        val context1 = ctx.nodeContext("1", "flowB")
        context1.get("\$parent") shouldBe KgUndefined
    }

    @Test
    fun `local memory - parent - should get undefined for $parent of root`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", "flowA")
        val context1 = ctx.nodeContext("1", "flowB")
        context1.flow.get("\$parent.\$parent.K") shouldBe KgUndefined
    }

    @Test
    fun `local memory - parent - should get undefined for $parent of root - callback`() = runTest {
        val ctx = context()
        ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", "flowA")
        val context1 = ctx.nodeContext("1", "flowB")
        context1.flow.get("\$parent.\$parent.K", "_") shouldBe KgUndefined
    }

    @Test
    fun `local memory - parent - should get value in $parent`() = runTest {
        val ctx = context()
        val flowContextA = ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", "flowA")
        val context1 = ctx.nodeContext("1", "flowB")
        flowContextA.set("K", s("v"))
        context1.flow.get("\$parent.K") shouldBe s("v")
    }

    @Test
    fun `local memory - parent - should set value in $parent`() = runTest {
        val ctx = context()
        val flowContextA = ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", "flowA")
        val context1 = ctx.nodeContext("1", "flowB")
        context1.flow.set("\$parent.K", s("v"))
        flowContextA.get("K") shouldBe s("v")
    }

    @Test
    fun `local memory - parent - should not contain $parent in keys`() = runTest {
        val ctx = context()
        val flowContextA = ctx.flowContext("flowA", null)
        ctx.flowContext("flowB", "flowA")
        val context1 = ctx.nodeContext("1", "flowB")
        context1.get("\$parent")
        flowContextA.set("K0", s("v0"))
        context1.set("K1", s("v1"))
        context1.keys() shouldContainExactly listOf("K1")
    }

    @Test
    fun `local memory - clear - clears all context`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"foo":"bar"}"""))
        val globalContextA = ctx.nodeContext("global", null)
        globalContextA.get("foo") shouldBe s("bar")
        globalContextA.set("another", s("value"))
        var flowContextA = ctx.flowContext("flowA", null)
        flowContextA.set("foo", s("abc"))
        flowContextA.get("foo") shouldBe s("abc")
        ctx.clear()
        val globalContextB = ctx.flowContext("global", null)
        globalContextB.get("foo") shouldBe s("bar")
        globalContextB.get("another") shouldBe KgUndefined
        flowContextA = ctx.flowContext("flowA", null)
        flowContextA.get("foo") shouldBe KgUndefined
    }

    // ---- external context storage ---------------------------------------------------------------------------------

    @Test
    fun `load modules - should call open()`() = runTest {
        context("contextStorage" to contextDefaultStorage)
        stub.called("open") shouldBe true
        stub2.called("open") shouldBe true
    }

    @Test
    fun `load modules - should load memory module`() = runTest {
        context("contextStorage" to storage("memory" to objOf("""{"module":"memory"}""")))
        logs.map { it.msg } shouldContainExactly listOf("Context store  : 'memory' [module=memory]")
    }

    @Test
    fun `load modules - should load localfilesystem module`() = runTest {
        val dir = Path(SystemTemporaryDirectory, "knotengruen-ctx-${Random.nextLong().toULong()}")
        try {
            val file = objOf("""{"module":"localfilesystem","config":{}}""")
            (file["config"] as KgObject)["dir"] = KgString(dir.toString())
            val ctx = context("contextStorage" to storage("file" to file))
            logs.map { it.msg } shouldContainExactly listOf("Context store  : 'file' [module=localfilesystem]")
            ctx.close()
        } finally {
            removeRecursively(dir)
        }
    }

    @Test
    fun `localfilesystem flush timer runs in the given scope`() = runTest {
        val dir = Path(SystemTemporaryDirectory, "knotengruen-ctx-${Random.nextLong().toULong()}")
        val timerJob = kotlinx.coroutines.SupervisorJob()
        val timerScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.test.StandardTestDispatcher(testScheduler) + timerJob
        )
        try {
            val settings = RuntimeSettings(
                storage(
                    "userDir" to KgString(dir.toString()),
                    "contextStorage" to
                        storage("file" to objOf("""{"module":"localfilesystem","config":{"flushInterval":1}}"""))
                )
            )
            val ctx = ContextManager(settings, log, EN_US, timerScope).also { it.load() }
            ctx.nodeContext("n1", "f1").set("a", KgNumber(1.0))
            timerJob.children.count() shouldBe 1
            testScheduler.advanceTimeBy(1500)
            testScheduler.runCurrent()
            readTextOrNull(Path(dir, "context", "f1", "n1.json")) shouldBe "{\n    \"a\": 1\n}"
            ctx.close()
        } finally {
            timerJob.cancel()
            removeRecursively(dir)
        }
    }

    @Test
    fun `clear removes all localfilesystem files and drops pending writes`() = runTest {
        val dir = Path(SystemTemporaryDirectory, "knotengruen-ctx-${Random.nextLong().toULong()}")
        val timerJob = kotlinx.coroutines.SupervisorJob()
        val timerScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.test.StandardTestDispatcher(testScheduler) + timerJob
        )
        try {
            val settings = RuntimeSettings(
                storage(
                    "userDir" to KgString(dir.toString()),
                    "functionGlobalContext" to objOf("""{"seed":1}"""),
                    "contextStorage" to storage(
                        "default" to objOf("""{"module":"localfilesystem","config":{"flushInterval":1}}"""),
                        "mem" to objOf("""{"module":"memory"}""")
                    )
                )
            )
            val ctx = ContextManager(settings, log, EN_US, timerScope).also { it.load() }
            val node = ctx.nodeContext("n1", "f1")
            node.set("a", KgNumber(1.0))
            node.flow.set("b", KgNumber(2.0))
            node.global.set("c", KgNumber(3.0))
            node.global.set("seed", KgNumber(4.0))
            node.global.set("m", KgNumber(5.0), "mem")
            testScheduler.advanceTimeBy(1500)
            testScheduler.runCurrent()
            readTextOrNull(Path(dir, "context", "global", "global.json")) shouldBe
                "{\n    \"c\": 3,\n    \"seed\": 4\n}"
            node.set("a", KgNumber(6.0)) // pending write when clear() runs
            ctx.clear()
            testScheduler.advanceTimeBy(5000)
            testScheduler.runCurrent()
            SystemFileSystem.list(Path(dir, "context")).shouldBeEmpty()
            val fresh = ctx.nodeContext("n1", "f1")
            fresh.get("a") shouldBe KgUndefined
            fresh.flow.get("b") shouldBe KgUndefined
            fresh.global.get("c") shouldBe KgUndefined
            fresh.global.get("m", "mem") shouldBe KgUndefined
            fresh.global.get("seed") shouldBe KgNumber(1.0) // reset to functionGlobalContext
            ctx.close()
        } finally {
            timerJob.cancel()
            removeRecursively(dir)
        }
    }

    @Test
    fun `load modules - localfilesystem uses settings userDir and needs a directory`() = runTest {
        val dir = Path(SystemTemporaryDirectory, "knotengruen-ctx-${Random.nextLong().toULong()}")
        try {
            val ctx = context(
                "userDir" to KgString(dir.toString()),
                "contextStorage" to
                    storage("file" to objOf("""{"module":"localfilesystem","config":{"cache":false}}"""))
            )
            ctx.nodeContext("n1", "f1").set("a", KgNumber(1.0))
            readTextOrNull(Path(dir, "context", "f1", "n1.json")) shouldBe "{\n    \"a\": 1\n}"
        } finally {
            removeRecursively(dir)
        }
        val e = assertFailsWith<UnsupportedFeatureException> {
            context("contextStorage" to storage("file" to objOf("""{"module":"localfilesystem"}""")))
        }
        e.message shouldBe "unsupported: localfilesystem context store without config.dir or settings.userDir"
    }

    @Test
    fun `load modules - should ignore reserved storage name _`() = runTest {
        val ctx = context("contextStorage" to storage("_" to plugin(stub)))
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("foo", s("bar"), "_")
        context.get("foo", "_")
        context.keys("_")
        stub.calls.shouldBeEmpty()
    }

    @Test
    fun `load modules - should fail when using invalid store name`() = runTest {
        assertFailsWith<ContextStoreException> { context("contextStorage" to storage("Invalid name" to plugin(stub))) }
            .message shouldBe "Error loading context store: Error: Invalid context store name: 'Invalid name'"
    }

    @Test
    fun `load modules - should fail when using invalid sign character`() = runTest {
        assertFailsWith<ContextStoreException> { context("contextStorage" to storage("abc-123" to plugin(stub))) }
    }

    @Test
    fun `load modules - should fail when using invalid default context`() = runTest {
        assertFailsWith<ContextStoreException> { context("contextStorage" to storage("default" to s("noexist"))) }
            .message shouldBe "Error loading context store: Error: Default context store unknown: 'noexist'"
    }

    @Test
    fun `load modules - should fail for the storage with no module`() = runTest {
        assertFailsWith<ContextStoreException> { context("contextStorage" to storage("test" to KgObject())) }
            .message shouldBe "Error loading context store: Error: Context store 'test' missing 'module' option"
    }

    @Test
    fun `load modules - should fail to load non-existent module`() = runTest {
        assertFailsWith<ContextStoreException> {
            context("contextStorage" to storage("file" to objOf("""{"module":"nonexistent"}""")))
        }.message!! shouldContain "Error loading context store 'nonexistent'"
    }

    @Test
    fun `load modules - should fail to load invalid module`() = runTest {
        val bad = KgObject().also {
            it["module"] = KgOpaque(ContextStoreFactory { error("invalid plugin was loaded.") })
        }
        assertFailsWith<ContextStoreException> { context("contextStorage" to storage("test" to bad)) }
            .message shouldBe
            "Error loading context store: Error: Error loading context store 'test': Error: invalid plugin was loaded."
        val notAFactory = KgObject().also { it["module"] = KgNumber(1.0) }
        assertFailsWith<ContextStoreException> { context("contextStorage" to storage("test" to notAFactory)) }
    }

    @Test
    fun `close modules - should call close()`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.close()
        stub.called("close") shouldBe true
        stub2.called("close") shouldBe true
    }

    // Node-RED's runtime stop() closes the stores, start() runs load() again (context/index.js)

    @Test
    fun `close then load creates and opens the configured stores again`() = runTest {
        val created = mutableListOf<RecordingStore>()
        val factory = KgObject().also {
            it["module"] = KgOpaque(ContextStoreFactory { RecordingStore().also { s -> created += s } })
        }
        val ctx = context("contextStorage" to storage("test" to factory))
        ctx.close()
        ctx.close() // closing closed stores does nothing
        ctx.load()
        ctx.load() // loaded stores are not loaded again
        created.map { it.calls } shouldContainExactly listOf(listOf("open", "close"), listOf("open"))
        ctx.nodeContext("1", "flow").set("foo", s("bar"))
        created[1].called("set(1:flow,foo") shouldBe true
        created[0].called("set") shouldBe false
    }

    @Test
    fun `close closes every store even if one fails`() = runTest {
        val failing = object : ContextStore by MemoryContextStore() {
            override suspend fun close(): Unit = throw IllegalStateException("disk full")
        }
        val ctx = context("contextStorage" to storage("a" to plugin(failing), "b" to plugin(stub)))
        assertFailsWith<IllegalStateException> { ctx.close() }.message shouldBe "disk full"
        stub.called("close") shouldBe true
    }

    @Test
    fun `close then load keeps the default memory store when no store is configured`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"seed":1}"""))
        ctx.global.set("foo", s("bar"))
        ctx.flowContext("flowA", null).set("foo", s("flow"))
        ctx.close()
        ctx.load()
        ctx.global.get("foo") shouldBe s("bar")
        ctx.global.get("seed") shouldBe KgNumber(1.0)
        ctx.flowContext("flowA", null).get("foo") shouldBe s("flow")
    }

    @Test
    fun `close then load reads localfilesystem files again and never writes the previous state back`() = runTest {
        // Files replaced while the stores are closed win, with and without cache
        for (cache in listOf(true, false)) {
            val dir = Path(SystemTemporaryDirectory, "knotengruen-ctx-${Random.nextLong().toULong()}")
            try {
                val config = objOf("""{"module":"localfilesystem","config":{"cache":$cache}}""")
                (config["config"] as KgObject)["dir"] = KgString(dir.toString())
                val ctx = context("contextStorage" to storage("default" to config))
                val node = ctx.nodeContext("n1", "f1")
                val scoped = ctx.nodeContext("n2", null) // a node without z: scope "n2", file n2/flow.json
                listOf(node, node.flow, node.global, scoped).forEach { it.set("k", s("old")) }
                ctx.close()
                val files = listOf(
                    Path(dir, "context", "f1", "n1.json"),
                    Path(dir, "context", "f1", "flow.json"),
                    Path(dir, "context", "global", "global.json"),
                    Path(dir, "context", "n2", "flow.json")
                )
                files.forEach { writeTextFile(it, """{"k":"new"}""") }
                ctx.load()
                listOf(node, node.flow, node.global, scoped).forEach { it.get("k") shouldBe s("new") }
                // the next write of each scope starts from the replaced file, not from the previous load
                listOf(node, node.flow, node.global, scoped).forEach { it.set("k2", s("set")) }
                ctx.close()
                files.forEach { readTextOrNull(it) shouldBe "{\n    \"k\": \"new\",\n    \"k2\": \"set\"\n}" }
            } finally {
                removeRecursively(dir)
            }
        }
    }

    @Test
    fun `close then load drops a configured memory store`() = runTest {
        val ctx = context("contextStorage" to memoryStorage, "functionGlobalContext" to objOf("""{"seed":1}"""))
        ctx.global.set("foo", s("bar"))
        ctx.close()
        ctx.load()
        ctx.global.get("foo") shouldBe KgUndefined
        ctx.global.get("seed") shouldBe KgNumber(1.0)
    }

    @Test
    fun `store context - should store local property to external context storage`() = runTest {
        val ctx = context("contextStorage" to contextStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("foo", s("bar"), "test")
        context.get("foo", "test")
        context.keys("test")
        stub.calls shouldContainExactly
            listOf("open", "set(1:flow,foo,KgString(value=bar))", "get(1:flow,foo)", "keys(1:flow)")
    }

    @Test
    fun `store context - should store flow property to external context storage`() = runTest {
        val ctx = context("contextStorage" to contextStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.flow.set("foo", s("bar"), "test")
        context.flow.get("foo", "test")
        context.flow.keys("test")
        stub.calls shouldContainExactly
            listOf("open", "set(flow,foo,KgString(value=bar))", "get(flow,foo)", "keys(flow)")
    }

    @Test
    fun `store context - should store global property to external context storage`() = runTest {
        val ctx = context("contextStorage" to contextStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.global.set("foo", s("bar"), "test")
        context.global.get("foo", "test")
        context.global.keys("test")
        stub.calls shouldContainExactly
            listOf("open", "set(global,foo,KgString(value=bar))", "get(global,foo)", "keys(global)")
    }

    @Test
    fun `store context - should store data to the default context when non-existent context storage was specified`() =
        runTest {
            val ctx = context("contextStorage" to contextDefaultStorage)
            ctx.flowContext("flow", null)
            val context = ctx.nodeContext("1", "flow")
            context.set("foo", s("bar"), "nonexist")
            context.get("foo", "nonexist")
            context.keys("nonexist")
            stub.calls shouldContainExactly listOf("open")
            stub2.calls shouldContainExactly
                listOf("open", "set(1:flow,foo,KgString(value=bar))", "get(1:flow,foo)", "keys(1:flow)")
            logs.filter { it.level == LogLevel.WARN }.map { it.msg } shouldContainExactly
                listOf("Unknown context store 'nonexist' specified. Using default store.")
        }

    @Test
    fun `store context - should use the default context`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("foo", s("bar"), "default")
        context.get("foo", "default")
        context.keys("default")
        stub.calls shouldContainExactly listOf("open")
        stub2.calls shouldContainExactly
            listOf("open", "set(1:flow,foo,KgString(value=bar))", "get(1:flow,foo)", "keys(1:flow)")
    }

    @Test
    fun `store context - should use the alias of default context`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("foo", s("alias"))
        context.get("foo")
        context.keys()
        stub.calls shouldContainExactly listOf("open")
        stub2.calls shouldContainExactly
            listOf("open", "set(1:flow,foo,KgString(value=alias))", "get(1:flow,foo)", "keys(1:flow)")
    }

    @Test
    fun `store context - should allow the store name to be provide in the key`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("#:(test)::foo", s("bar"))
        context.get("#:(test)::foo")
        stub2.calls shouldContainExactly listOf("open")
        stub.calls shouldContainExactly listOf("open", "set(1:flow,foo,KgString(value=bar))", "get(1:flow,foo)")
    }

    @Test
    fun `store context - should use default as the alias of other context`() = runTest {
        val ctx = context("contextStorage" to contextAlias)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("foo", s("alias"))
        context.get("foo")
        context.keys()
        stub.calls shouldContainExactly
            listOf("open", "set(1:flow,foo,KgString(value=alias))", "get(1:flow,foo)", "keys(1:flow)")
    }

    @Test
    fun `store context - should not throw an error using undefined storage for local context`() = runTest {
        val ctx = context("contextStorage" to contextStorage)
        ctx.flowContext("flow", null)
        ctx.nodeContext("1", "flow").get("local", "nonexist")
    }

    @Test
    fun `store context - should throw an error using undefined storage for flow context`() = runTest {
        val ctx = context("contextStorage" to contextStorage)
        ctx.flowContext("flow", null)
        ctx.nodeContext("1", "flow").flow.get("flow", "nonexist")
    }

    @Test
    fun `store context - should return functionGlobalContext value as a default - synchronous`() = runTest {
        val fGC = objOf("""{"foo":456}""")
        val ctx = context("contextStorage" to memoryStorage, "functionGlobalContext" to fGC)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.global.get("foo") shouldBe KgNumber(456.0)
        context.global.set("foo", s("new value"))
        fGC["foo"] shouldBe KgNumber(456.0)
        context.global.get("foo") shouldBe s("new value")
    }

    @Test
    fun `store context - should return functionGlobalContext value as a default - async`() = runTest {
        val fGC = objOf("""{"foo":456}""")
        val ctx = context("contextStorage" to memoryStorage, "functionGlobalContext" to fGC)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.global.get("foo", "memory") shouldBe KgNumber(456.0)
        context.global.set("foo", s("new value"), "memory")
        fGC["foo"] shouldBe KgNumber(456.0)
        context.global.get("foo", "memory") shouldBe s("new value")
    }

    private val foo123 = listOf("foo1", "foo2", "foo3")

    @Test
    fun `store context - should return multiple values if key is an array`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set("foo1", s("bar1"), "memory")
        context.set("foo2", s("bar2"), "memory")
        context.get(foo123, "memory") shouldBe listOf(s("bar1"), s("bar2"), KgUndefined)
    }

    @Test
    fun `store context - should return multiple functionGlobalContext values if key is an array`() = runTest {
        val fGC = objOf("""{"foo1":456,"foo2":{"bar":789}}""")
        val ctx = context("contextStorage" to memoryStorage, "functionGlobalContext" to fGC)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.global.get(listOf("foo1", "foo2.bar", "foo3"), "memory") shouldBe
            listOf(KgNumber(456.0), KgNumber(789.0), KgUndefined)
    }

    @Test
    fun `store context - should return an error if an error occurs in getting multiple store values`() = runTest {
        val ctx = context("contextStorage" to storage("test" to plugin(FailingStore(mapOf("foo1" to "error2")))))
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        assertFailsWith<IllegalStateException> { context.global.get(foo123, "memory") }.message shouldBe "error2"
    }

    @Test
    fun `store context - should return a first error if some errors occur in getting multiple store values`() =
        runTest {
            val failing = FailingStore(mapOf("foo1" to "error1", "foo3" to "error3"))
            val ctx = context("contextStorage" to storage("test" to plugin(failing)))
            ctx.flowContext("flow", null)
            val context = ctx.nodeContext("1", "flow")
            assertFailsWith<IllegalStateException> { context.get(foo123, "memory") }.message shouldBe "error1"
        }

    @Test
    fun `store context - should store multiple properties if key and value are arrays`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set(foo123, listOf(s("bar1"), s("bar2"), s("bar3")), "memory")
        context.get(foo123, "memory") shouldBe listOf(s("bar1"), s("bar2"), s("bar3"))
    }

    @Test
    fun `store context - should deletes multiple properties`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set(foo123, listOf(s("bar1"), s("bar2"), s("bar3")), "memory")
        context.get(foo123, "memory") shouldBe listOf(s("bar1"), s("bar2"), s("bar3"))
        // JS `new Array(3)`: three undefined values
        context.set(foo123, List(3) { KgUndefined }, "memory")
        context.get(foo123, "memory") shouldBe List(3) { KgUndefined }
    }

    @Test
    fun `store context - should use null for missing values if the value array is shorter than the key array`() =
        runTest {
            val ctx = context("contextStorage" to memoryStorage)
            ctx.flowContext("flow", null)
            val context = ctx.nodeContext("1", "flow")
            context.set(foo123, listOf(s("bar1"), s("bar2")), "memory")
            context.keys() shouldContainExactly foo123
            context.get(foo123, "memory") shouldBe listOf(s("bar1"), s("bar2"), KgNull)
        }

    @Test
    fun `store context - should use null for missing values if the value is not array`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        // Kotlin: a single value is passed as a one-element list (JS wraps a non-array value)
        context.set(foo123, listOf(s("bar1")), "memory")
        context.keys() shouldContainExactly foo123
        context.get(foo123, "memory") shouldBe listOf(s("bar1"), KgNull, KgNull)
    }

    @Test
    fun `store context - should ignore the extra values if the value array is longer than the key array`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set(foo123, listOf(s("bar1"), s("bar2"), s("bar3"), s("ignored")), "memory")
        context.keys() shouldContainExactly foo123
        context.get(foo123, "memory") shouldBe listOf(s("bar1"), s("bar2"), s("bar3"))
    }

    @Test
    fun `store context - should return an error if an error occurs in storing multiple values`() = runTest {
        val ctx = context("contextStorage" to storage("test" to plugin(FailingStore(mapOf("foo1" to "error2")))))
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        assertFailsWith<IllegalStateException> {
            context.set(foo123, listOf(s("bar1"), s("bar2"), s("bar3")), "memory")
        }.message shouldBe "error2"
    }

    @Test
    fun `store context - should throw an error in context get if key array contains an empty string`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        assertFailsWith<InvalidContextKeyException> { ctx.nodeContext("1", "flow").get(listOf("ok1", "", "ok2")) }
    }

    @Test
    fun `store context - should throw an error in context set if key array contains an empty string`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        val context = ctx.nodeContext("1", "flow")
        assertFailsWith<InvalidContextKeyException> { context.set(listOf("ok1", "", "ok2"), listOf(KgNumber(1.0))) }
        context.keys().shouldBeEmpty()
    }

    @Test
    fun `store context - should throw an error in context get if key is empty string`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        assertFailsWith<InvalidContextKeyException> { ctx.nodeContext("1", "flow").get("") }
    }

    @Test
    fun `store context - should throw an error in context set if key is empty string`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        assertFailsWith<InvalidContextKeyException> { ctx.nodeContext("1", "flow").set("", s("value")) }
    }

    @Test
    fun `store context - should have an err set in callback for invalid key in context get`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        assertFailsWith<InvalidContextKeyException> { ctx.nodeContext("1", "flow").get("", "memory") }
            .message shouldBe "Invalid context key"
    }

    @Test
    fun `store context - should have an err set in callback for invalid key in context set`() = runTest {
        val ctx = context("contextStorage" to memoryStorage)
        assertFailsWith<InvalidContextKeyException> { ctx.nodeContext("1", "flow").set("", s("value"), "memory") }
    }

    @Test
    fun `listStores - should list context storages`() = runTest {
        context("contextStorage" to contextDefaultStorage).listStores() shouldBe
            ContextStoreList("default", listOf("default", "test"))
    }

    @Test
    fun `listStores - should list context storages without default storage`() = runTest {
        context("contextStorage" to contextStorage).listStores() shouldBe ContextStoreList("test", listOf("test"))
    }

    @Test
    fun `delete context - should not call delete() when external context storage is used`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.nodeContext("flowA", null)
        ctx.delete("flowA", null)
        stub.called("delete") shouldBe false
        stub2.called("delete") shouldBe false
    }

    @Test
    fun `clean context - should call clean()`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.clean(emptySet())
        stub.calls shouldContainExactly listOf("open", "clean([])")
        stub2.calls shouldContainExactly listOf("open", "clean([])")
    }

    // ---- additional cases -----------------------------------------------------------------------------------------

    @Test
    fun `default memory store is listed and an unknown store warns only once`() = runTest {
        val ctx = context()
        ctx.listStores() shouldBe ContextStoreList("memory", listOf("memory"))
        val c = ctx.nodeContext("1", "f")
        c.set("a", s("x"), "memory")
        c.get("a", "other") shouldBe s("x")
        c.get("a", "other") shouldBe s("x")
        c.keys("other") shouldContainExactly listOf("a")
        logs.count { it.level == LogLevel.WARN } shouldBe 1
        ctx.load()
    }

    @Test
    fun `node context without flow, cached contexts and exportGlobalContextKeys false`() = runTest {
        val ctx =
            context("functionGlobalContext" to objOf("""{"seed":1}"""), "exportGlobalContextKeys" to json("false"))
        val n = ctx.nodeContext("cfg", null)
        assertSame(n, ctx.nodeContext("cfg", null))
        n.flow.set("x", s("ignored"))
        n.flow.get("x") shouldBe KgUndefined
        n.flow.keys().shouldBeEmpty()
        n.get("\$parent.x") shouldBe KgUndefined
        n.set("\$parent.x", s("ignored"))
        n.set("\$parent", s("ignored"))
        n.global.keys().shouldBeEmpty()
        n.global.get("seed") shouldBe KgNumber(1.0)
        n.global.get("seed.a.b") shouldBe KgUndefined
        assertFailsWith<io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException> {
            n.global.get("seed..a")
        }
        ctx.global.get("seed") shouldBe KgNumber(1.0)
    }

    @Test
    fun `clean removes contexts of unknown nodes and flows and delete is skipped for configured stores`() = runTest {
        val ctx = context()
        val f = ctx.flowContext("flowA", "global")
        f.set("k", s("v"))
        f.get("\$parent.k") shouldBe KgUndefined
        ctx.global.set("k", s("g"))
        f.get("\$parent.k") shouldBe s("g")
        ctx.nodeContext("n1", "flowA").set("a", s("1"))
        ctx.nodeContext("n2", "flowA").set("a", s("2"))
        ctx.clean(setOf("flowA", "n1"))
        ctx.nodeContext("n1", "flowA").get("a") shouldBe s("1")
        ctx.nodeContext("n2", "flowA").get("a") shouldBe KgUndefined
        ctx.flowContext("flowA", "global").get("k") shouldBe s("v")
        ctx.clean(emptySet())
        ctx.flowContext("flowA", "global").get("k") shouldBe KgUndefined
        ctx.global.get("k") shouldBe s("g")
    }

    // ---- multi-key get/set (R-CTX-14) ---------------------------------------------------------------------------

    @Test
    fun `multi-key - an empty key list is an invalid context key`() = runTest {
        val context = context().nodeContext("1", "flow")
        assertFailsWith<InvalidContextKeyException> { context.get(emptyList()) }
        assertFailsWith<InvalidContextKeyException> { context.set(emptyList(), emptyList()) }
    }

    @Test
    fun `multi-key - keys go to the store unchanged in one call, without store prefix or parent handling`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        ctx.flowContext("flow", null)
        val context = ctx.nodeContext("1", "flow")
        context.set(listOf("#:(test)::a", "\$parent.b"), listOf(s("x")))
        context.get(listOf("#:(test)::a", "\$parent.b")) shouldBe listOf(KgUndefined, KgUndefined)
        context.flow.get(listOf("a"), "test")
        context.global.set(listOf("g"), listOf(s("y")), "nonexist")
        stub2.calls shouldContainExactly listOf(
            "open",
            "set(1:flow,[#:(test)::a, \$parent.b],[KgString(value=x)])",
            "get(1:flow,[#:(test)::a, \$parent.b])",
            "set(global,[g],[KgString(value=y)])"
        )
        stub.calls shouldContainExactly listOf("open", "get(flow,[a])")
        logs.filter { it.level == LogLevel.WARN }.map { it.msg } shouldContainExactly
            listOf("Unknown context store 'nonexist' specified. Using default store.")
    }

    @Test
    fun `multi-key - prefixed and parent keys are plain property names like in Node-RED`() = runTest {
        val ctx = context()
        val flow = ctx.flowContext("flow", "global")
        flow.set(listOf("\$parent.x", "#:(other)::p", "n.b[0]"), listOf(KgNumber(1.0), KgNumber(2.0), s("z")))
        flow.keys() shouldContainExactly listOf("\$parent", "#:(other)::p", "n")
        flow.get(listOf("\$parent.x", "#:(other)::p", "n.b")).map { it.toString() } shouldContainExactly
            listOf("1", "2", "KgArray([\"z\"])")
        ctx.global.get(listOf("x")) shouldBe listOf(KgUndefined)
    }

    @Test
    fun `multi-key - functionGlobalContext fills only undefined values and bad keys fail`() = runTest {
        val ctx = context("functionGlobalContext" to objOf("""{"g":{"h":1},"n":2}"""))
        val global = ctx.global
        global.set(listOf("n", "m"), listOf(KgNull, s("own")))
        global.get(listOf("g.h", "n", "m", "zz", "g.h.i")) shouldBe
            listOf(KgNumber(1.0), KgNull, s("own"), KgUndefined, KgUndefined)
        assertFailsWith<io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException> {
            global.get(listOf("zz", ".x"))
        }
    }

    // ---- flush extension (R-CTX-13) -----------------------------------------------------------------------------

    @Test
    fun `flush - flushes the default or an explicit store and warns once for an unknown one`() = runTest {
        val ctx = context("contextStorage" to contextDefaultStorage)
        val node = ctx.nodeContext("1", "flow")
        node.flush()
        stub2.calls.count { it == "flush" } shouldBe 1
        node.flush("test")
        stub.calls.count { it == "flush" } shouldBe 1
        node.flow.flush("test")
        node.global.flush()
        stub.calls.count { it == "flush" } shouldBe 2
        stub2.calls.count { it == "flush" } shouldBe 2
        node.flush("nope")
        node.flush("nope")
        stub2.calls.count { it == "flush" } shouldBe 4
        logs.count { it.level == LogLevel.WARN } shouldBe 1
        ctx.nodeContext("cfg", null).flow.flush() // root parent context: nothing to flush
        stub.calls.count { it == "flush" } shouldBe 2
        stub2.calls.count { it == "flush" } shouldBe 4
    }

    @Test
    fun `flush - the default memory store ignores it`() = runTest {
        val ctx = context()
        val node = ctx.nodeContext("1", "flow")
        node.set("a", s("x"))
        node.flush()
        node.flush("memory")
        node.get("a") shouldBe s("x")
    }

    @Test
    fun `flush - a cached localfilesystem store is written before its flush interval`() = runTest {
        val dir = Path(SystemTemporaryDirectory, "knotengruen-ctx-${Random.nextLong().toULong()}")
        val timerJob = SupervisorJob()
        val timerScope = CoroutineScope(
            StandardTestDispatcher(testScheduler) + timerJob
        )
        try {
            val settings = RuntimeSettings(
                storage(
                    "userDir" to KgString(dir.toString()),
                    "contextStorage" to
                        storage("file" to objOf("""{"module":"localfilesystem","config":{"flushInterval":3600}}"""))
                )
            )
            val ctx = ContextManager(settings, log, EN_US, timerScope).also { it.load() }
            val node = ctx.nodeContext("n1", "f1")
            node.set("started", KgBool(true))
            node.flush()
            val fresh = ContextManager(settings, log, EN_US, timerScope).also { it.load() }
            fresh.nodeContext("n1", "f1").get("started") shouldBe KgBool(true)
            fresh.close()
            ctx.close()
        } finally {
            timerJob.cancel()
            removeRecursively(dir)
        }
    }
}
