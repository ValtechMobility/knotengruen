// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBool
import io.github.valtechmobility.knotengruen.core.model.KgJsonException
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.LogLevel
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.runtime.EN_US
import io.github.valtechmobility.knotengruen.core.runtime.LogEntry
import io.github.valtechmobility.knotengruen.core.runtime.RuntimeLog
import io.github.valtechmobility.knotengruen.core.runtime.json
import io.github.valtechmobility.knotengruen.core.runtime.objOf
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Port of test/unit/@node-red/runtime/lib/nodes/context/localfilesystem_spec.js (43 cases), run against a temp
 * directory. Skipped cases (also in docs/superpowers/specs/context.md, "Skipped spec cases"):
 * - `should throw an error when callback of get()/keys() is not a function/not specified` (4),
 *   `should throw an error when callback of set() is not a function` and `should not throw an error when callback of
 *   set() is not specified`: the Kotlin API is `suspend` only, there are no callbacks.
 * - `should use NODE_RED_HOME` and both `should use HOME_PATH` cases (3): environment fallbacks for the base directory
 *   are not available; the host must supply `dir` or `settings.userDir` (see the `unsupported` case below).
 * 34 cases are ported (the 5 multi-key cases); the remaining tests cover file format compatibility and
 * behaviour the spec does not test.
 */
class LocalFileSystemContextStoreTest {
    private val resourcesDir = Path(SystemTemporaryDirectory, "knotengruen-lfs-${Random.nextLong().toULong()}")
    private val logs = mutableListOf<LogEntry>()
    private val log = RuntimeLog().also { it.addHandler { e -> logs += e } }

    @AfterTest
    fun removeResourcesDir() = removeRecursively(resourcesDir)

    private fun store(config: String, scope: CoroutineScope? = null): LocalFileSystemContextStore {
        val cfg = objOf(config)
        if (!cfg.containsKey("dir") && !cfg.containsKey("settings")) cfg["dir"] = KgString(resourcesDir.toString())
        return LocalFileSystemContextStore(cfg, log, EN_US, scope)
    }

    /** The spec's beforeEach/afterEach: a non-cached store that is cleaned and closed after the test. */
    private fun spec(block: suspend TestScope.(LocalFileSystemContextStore) -> Unit) = runTest {
        val context = store("""{"cache":false}""")
        context.open()
        block(context)
        context.clean(emptyList())
        context.close()
    }

    private fun s(v: String) = KgString(v)
    private fun n(v: Number) = KgNumber(v.toDouble())
    private infix fun KgValue.shouldEql(expected: String) = assertTrue(deepEquals(json(expected)), "$this != $expected")

    private fun file(vararg parts: String) = Path(resourcesDir, *parts)
    private fun outputFile(path: Path, content: String) = writeTextFile(path, content)
    private fun remove(path: Path) = removeRecursively(path)

    // ---- #get/set -------------------------------------------------------------------------------------------------

    @Test
    fun `get-set - should store property`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("test"))
        context.get("nodeX", "foo") shouldBe s("test")
    }

    @Test
    fun `get-set - should store property - creates parent properties`() = spec { context ->
        context.set("nodeX", "foo.bar", s("test"))
        context.get("nodeX", "foo") shouldEql """{"bar":"test"}"""
    }

    @Test
    fun `get-set - should store local scope property`() = spec { context ->
        context.set("abc:def", "foo.bar", s("test"))
        context.get("abc:def", "foo") shouldEql """{"bar":"test"}"""
    }

    @Test
    fun `get-set - should delete property`() = spec { context ->
        context.set("nodeX", "foo.abc.bar1", s("test1"))
        context.set("nodeX", "foo.abc.bar2", s("test2"))
        context.get("nodeX", "foo.abc") shouldEql """{"bar1":"test1","bar2":"test2"}"""
        context.set("nodeX", "foo.abc.bar1", KgUndefined)
        context.get("nodeX", "foo.abc") shouldEql """{"bar2":"test2"}"""
        context.set("nodeX", "foo.abc", KgUndefined)
        context.get("nodeX", "foo.abc") shouldBe KgUndefined
        context.set("nodeX", "foo", KgUndefined)
        context.get("nodeX", "foo") shouldBe KgUndefined
    }

    @Test
    fun `get-set - should not shared context with other scope`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("testX"))
        context.set("nodeY", "foo", s("testY"))
        context.get("nodeX", "foo") shouldBe s("testX")
        context.get("nodeY", "foo") shouldBe s("testY")
    }

    @Test
    fun `get-set - should store string`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("bar"))
        context.get("nodeX", "foo") shouldBe s("bar")
        context.set("nodeX", "foo", s("1"))
        context.get("nodeX", "foo") shouldBe s("1")
    }

    @Test
    fun `get-set - should store number`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", n(1))
        context.get("nodeX", "foo") shouldBe n(1)
    }

    @Test
    fun `get-set - should store null`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", KgNull)
        context.get("nodeX", "foo") shouldBe KgNull
    }

    @Test
    fun `get-set - should store boolean`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", KgBool(true))
        context.get("nodeX", "foo") shouldBe KgBool(true)
        context.set("nodeX", "foo", KgBool(false))
        context.get("nodeX", "foo") shouldBe KgBool(false)
    }

    @Test
    fun `get-set - should store object`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", objOf("""{"obj":"bar"}"""))
        context.get("nodeX", "foo").shouldBeInstanceOf<KgObject>() shouldEql """{"obj":"bar"}"""
    }

    @Test
    fun `get-set - should store array`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", json("""["a","b","c"]"""))
        context.get("nodeX", "foo").shouldBeInstanceOf<KgArray>() shouldEql """["a","b","c"]"""
        context.get("nodeX", "foo[1]") shouldBe s("b")
    }

    @Test
    fun `get-set - should store array of arrays`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", json("""[["a","b","c"],[1,2,3,4],[true,false]]"""))
        val value = context.get("nodeX", "foo").shouldBeInstanceOf<KgArray>()
        value.items.map { (it as KgArray).items.size } shouldContainExactly listOf(3, 4, 2)
        context.get("nodeX", "foo[1]").shouldBeInstanceOf<KgArray>() shouldEql "[1,2,3,4]"
    }

    @Test
    fun `get-set - should store array of objects`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", json("""[{"obj":"bar1"},{"obj":"bar2"},{"obj":"bar3"}]"""))
        val value = context.get("nodeX", "foo").shouldBeInstanceOf<KgArray>()
        value.items.size shouldBe 3
        value.items.forEach { it.shouldBeInstanceOf<KgObject>() }
        context.get("nodeX", "foo[1]") shouldEql """{"obj":"bar2"}"""
    }

    private val three = listOf("one", "two", "three")

    @Test
    fun `get-set - should set-get multiple values`() = spec { context ->
        context.set("nodeX", three, listOf(s("test1"), s("test2"), s("test3")))
        context.get("nodeX", listOf("one", "two")) shouldBe listOf(s("test1"), s("test2"))
    }

    @Test
    fun `get-set - should set-get multiple values - get unknown`() = spec { context ->
        context.set("nodeX", three, listOf(s("test1"), s("test2"), s("test3")))
        context.get("nodeX", listOf("one", "two", "unknown")) shouldBe listOf(s("test1"), s("test2"), KgUndefined)
    }

    @Test
    fun `get-set - should set-get multiple values - single value providd`() = spec { context ->
        context.set("nodeX", three, listOf(s("test1")))
        context.get("nodeX", listOf("one", "two")) shouldBe listOf(s("test1"), KgNull)
    }

    @Test
    fun `get-set - should throw error if bad key included in multiple keys - get`() = spec { context ->
        context.set("nodeX", three, listOf(s("test1"), s("test2"), s("test3")))
        assertFailsWith<InvalidExpressionException> { context.get("nodeX", listOf("one", ".foo", "three")) }
    }

    @Test
    fun `get-set - should throw error if bad key included in multiple keys - set`() = spec { context ->
        assertFailsWith<InvalidExpressionException> {
            context.set("nodeX", listOf("one", ".foo", "three"), listOf(s("test1"), s("test2"), s("test3")))
        }
        // Check 'one' didn't get set as a result
        context.get("nodeX", "one") shouldBe KgUndefined
    }

    @Test
    fun `get-set - multiple values of a missing file are undefined`() = spec { context ->
        context.get("nodeY", listOf("a", "b")) shouldBe listOf(KgUndefined, KgUndefined)
    }

    @Test
    fun `cache - multi-key set is one pending write and flushes all keys`() = runTest {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        context.set("flowA", listOf("a", "b.c"), listOf(n(1)))
        KgArray(context.get("flowA", listOf("a", "b")).toMutableList()) shouldEql """[1,{"c":null}]"""
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe null
        advanceTimeBy(1100)
        flushLogs() shouldBe 1
        json(readTextOrNull(file("context", "flowA", "flow.json"))!!) shouldEql """{"a":1,"b":{"c":null}}"""
        assertFailsWith<InvalidExpressionException> { context.get("flowA", listOf("a", ".x")) }
        context.close()
    }

    @Test
    fun `cache - multi-key set with a bad key persists the keys set before it`() = runTest {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        assertFailsWith<InvalidExpressionException> { context.set("flowA", listOf("a", ".x"), listOf(n(1), n(2))) }
        advanceTimeBy(1100)
        json(readTextOrNull(file("context", "flowA", "flow.json"))!!) shouldEql """{"a":1}"""
        context.close()
    }

    @Test
    fun `get-set - should throw an error when getting a value with invalid key`() = spec { context ->
        context.set("nodeX", "foo", s("bar"))
        assertFailsWith<InvalidExpressionException> { context.get("nodeX", " ") }
    }

    @Test
    fun `get-set - should throw an error when setting a value with invalid key`() = spec { context ->
        assertFailsWith<InvalidExpressionException> { context.set("nodeX", " ", s("bar")) }
    }

    @Test
    fun `get-set - should handle empty context file`() = spec { context ->
        outputFile(file("context", "nodeX", "flow.json"), "")
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("test"))
        context.get("nodeX", "foo") shouldBe s("test")
    }

    @Test
    fun `get-set - should throw an error when reading corrupt context file`() = spec { context ->
        outputFile(file("context", "nodeX", "flow.json"), "{abc")
        assertFailsWith<KgJsonException> { context.get("nodeX", "foo") }
        remove(file("context", "nodeX"))
    }

    // ---- #keys ----------------------------------------------------------------------------------------------------

    @Test
    fun `keys - should enumerate context keys`() = spec { context ->
        context.keys("nodeX").shouldBeEmpty()
        context.set("nodeX", "foo", s("bar"))
        context.keys("nodeX") shouldContainExactly listOf("foo")
        context.set("nodeX", "abc.def", s("bar"))
        context.keys("nodeX") shouldContainExactly listOf("foo", "abc")
    }

    @Test
    fun `keys - should enumerate context keys in each scopes`() = spec { context ->
        context.keys("nodeX").shouldBeEmpty()
        context.keys("nodeY").shouldBeEmpty()
        context.set("nodeX", "foo", s("bar"))
        context.set("nodeY", "hoge", s("piyo"))
        context.keys("nodeX") shouldContainExactly listOf("foo")
        context.keys("nodeY") shouldContainExactly listOf("hoge")
    }

    // ---- #delete --------------------------------------------------------------------------------------------------

    @Test
    fun `delete - should delete context`() = spec { context ->
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("testX"))
        context.set("nodeY", "foo", s("testY"))
        context.get("nodeX", "foo") shouldBe s("testX")
        context.get("nodeY", "foo") shouldBe s("testY")
        context.delete("nodeX")
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldBe s("testY")
    }

    // ---- #clean ---------------------------------------------------------------------------------------------------

    @Test
    fun `clean - should clean unnecessary context`() = spec { context ->
        context.set("global", "foo", s("testGlobal"))
        context.set("nodeX:flow1", "foo", s("testX"))
        context.set("nodeY:flow2", "foo", s("testY"))
        context.get("nodeX:flow1", "foo") shouldBe s("testX")
        context.get("nodeY:flow2", "foo") shouldBe s("testY")
        context.clean(emptyList())
        context.get("nodeX:flow1", "foo") shouldBe KgUndefined
        context.get("nodeY:flow2", "foo") shouldBe KgUndefined
        context.get("global", "foo") shouldBe s("testGlobal")
    }

    @Test
    fun `clean - should not clean active context`() = spec { context ->
        context.set("global", "foo", s("testGlobal"))
        context.set("nodeX:flow1", "foo", s("testX"))
        context.set("nodeY:flow2", "foo", s("testY"))
        context.get("nodeX:flow1", "foo") shouldBe s("testX")
        context.get("nodeY:flow2", "foo") shouldBe s("testY")
        context.clean(listOf("flow1", "nodeX"))
        context.get("nodeX:flow1", "foo") shouldBe s("testX")
        context.get("nodeY:flow2", "foo") shouldBe KgUndefined
        context.get("global", "foo") shouldBe s("testGlobal")
    }

    // ---- #if cache is enabled -------------------------------------------------------------------------------------

    @Test
    fun `if cache is enabled - should load contexts into the cache`() = spec {
        outputFile(file("context", "global", "global.json"), """{"key":"global"}""")
        outputFile(file("context", "flow", "flow.json"), """{"key":"flow"}""")
        outputFile(file("context", "flow", "node.json"), """{"key":"node"}""")
        val context = store("""{"cache":true}""", backgroundScope)
        context.open()
        remove(file("context", "global", "global.json"))
        remove(file("context", "flow", "flow.json"))
        remove(file("context", "flow", "node.json"))
        context.get("global", "key") shouldBe s("global")
        context.get("flow", "key") shouldBe s("flow")
        context.get("node:flow", "key") shouldBe s("node")
        context.clean(emptyList())
        context.close()
    }

    @Test
    fun `if cache is enabled - should store property to the cache`() = spec {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        context.set("global", "foo", s("bar"))
        // File should not exist as flush hasn't happened
        readTextOrNull(file("context", "global", "global.json")) shouldBe null
        advanceTimeBy(1100)
        json(readTextOrNull(file("context", "global", "global.json"))!!) shouldEql """{"foo":"bar"}"""
        remove(file("context", "global", "global.json"))
        context.get("global", "foo") shouldBe s("bar")
        context.clean(emptyList())
        context.close()
    }

    @Test
    fun `if cache is enabled - should enumerate context keys in the cache`() = spec {
        outputFile(file("context", "global", "global.json"), """{"foo":"bar"}""")
        val context = store("""{"cache":true,"flushInterval":2}""", backgroundScope)
        context.open()
        remove(file("context", "global", "global.json"))
        context.keys("global") shouldContainExactly listOf("foo")
        context.set("global", "foo2", s("bar2"))
        remove(file("context", "global", "global.json"))
        context.keys("global") shouldContainExactly listOf("foo", "foo2")
        context.clean(emptyList())
        context.close()
    }

    @Test
    fun `if cache is enabled - should delete context in the cache`() = spec {
        val context = store("""{"cache":true,"flushInterval":2}""", backgroundScope)
        context.open()
        context.set("global", "foo", s("bar"))
        context.get("global", "foo") shouldBe s("bar")
        context.delete("global")
        context.get("global", "foo") shouldBe KgUndefined
        context.clean(emptyList())
        context.close()
    }

    @Test
    fun `if cache is enabled - should clean unnecessary context in the cache`() = spec {
        outputFile(file("context", "flowA", "flow.json"), """{"key":"flowA"}""")
        outputFile(file("context", "flowB", "flow.json"), """{"key":"flowB"}""")
        val context = store("""{"cache":true,"flushInterval":2}""", backgroundScope)
        context.open()
        context.get("flowA", "key") shouldBe s("flowA")
        context.get("flowB", "key") shouldBe s("flowB")
        context.clean(listOf("flowA"))
        context.get("flowA", "key") shouldBe s("flowA")
        context.get("flowB", "key") shouldBe KgUndefined
        context.clean(emptyList())
        context.close()
    }

    // ---- Configuration --------------------------------------------------------------------------------------------

    @Test
    fun `Configuration - should change a base directory`() = spec { context ->
        val differentBaseContext = store("""{"base":"contexts2","cache":false}""")
        differentBaseContext.open()
        differentBaseContext.set("node2", "foo2", s("bar2"))
        differentBaseContext.get("node2", "foo2") shouldBe s("bar2")
        context.get("node2", "foo2") shouldBe KgUndefined
        readTextOrNull(file("contexts2", "node2", "flow.json")) shouldBe "{\n    \"foo2\": \"bar2\"\n}"
    }

    @Test
    fun `Configuration - should use userDir`() = spec { context ->
        val userDirContext = LocalFileSystemContextStore(
            objOf("""{"base":"contexts2","cache":false}""").also {
                it["settings"] = KgObject().apply { this["userDir"] = s(resourcesDir.toString()) }
            },
            log,
            EN_US
        )
        userDirContext.open()
        userDirContext.set("node2", "foo2", s("bar2"))
        userDirContext.get("node2", "foo2") shouldBe s("bar2")
        context.get("node2", "foo2") shouldBe KgUndefined
        readTextOrNull(file("contexts2", "node2", "flow.json")) shouldBe "{\n    \"foo2\": \"bar2\"\n}"
    }

    @Test
    fun `Configuration - without dir and userDir the store is unsupported`() {
        // Replaces `should use NODE_RED_HOME` / `should use HOME_PATH`: no environment fallback in the KMP runtime
        val e = assertFailsWith<UnsupportedFeatureException> {
            LocalFileSystemContextStore(objOf("""{"base":"contexts2","settings":{}}"""), translator = EN_US)
        }
        e.message shouldBe "unsupported: localfilesystem context store without config.dir or settings.userDir"
    }

    @Test
    fun `Configuration - defaults to base context, cache enabled and a 30s flush interval`() = runTest {
        val context = store("{}", backgroundScope)
        context.open()
        context.set("flowA", "x", n(1))
        advanceTimeBy(29_999)
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe null
        advanceTimeBy(2)
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe "{\n    \"x\": 1\n}"
        context.close()
    }

    // ---- File format compatibility with Node-RED 5.0.8 (fixtures from tools/reference/localfilesystem-fixtures.js) --

    private suspend fun writeFixtureOperations(context: LocalFileSystemContextStore) {
        context.set("global", "foo", s("bar"))
        context.set("global", "num", n(42))
        context.set(
            "flow1",
            "obj",
            objOf(
                """{"a":1,"b":[1,2.5,-3,1e21,0.000001,1e-7],"c":{"d":null,"e":true,"f":false},"empty":{},"emptyArr":[]}"""
            )
        )
        context.set("flow1", "str", s("quote\" backslash\\ nl\n tab\t unié€ 😀 ctrl\u0001"))
        context.set("flow1", "nested.deep.value", s("x"))
        context.set("n1:flow1", "date", io.github.valtechmobility.knotengruen.core.model.KgDate(1704164645006.0))
        context.set("n1:flow1", "buf", io.github.valtechmobility.knotengruen.core.model.KgBuffer(byteArrayOf(1, 2, -1)))
        context.set("n1:flow1", "arr", json("""[[1,2],[{"x":"y"}],null,"s"]"""))
        val circ = objOf("""{"name":"c","list":[1]}""")
        circ["self"] = circ
        (circ["list"] as KgArray).items.add(circ)
        context.set("n2:flow2", "circ", circ)
        context.set("n2:flow2", "other", n(1))
        context.set("n2:flow2", "other", KgUndefined)
    }

    @Test
    fun `file format - files written without cache are identical to Node-RED`() = runTest {
        val context = store("""{"cache":false}""")
        context.open()
        writeFixtureOperations(context)
        context.close()
        dump(file("context")) shouldBe ReferenceContextFiles.written
        logs.filter { it.level == LogLevel.WARN }.map { it.msg } shouldContainExactly listOf(
            "Context n2:flow2 contains a circular reference that cannot be persisted"
        )
    }

    @Test
    fun `file format - files flushed from the cache are identical to Node-RED`() = runTest {
        val context = store("""{"cache":true,"flushInterval":30}""", backgroundScope)
        context.open()
        writeFixtureOperations(context)
        dump(file("context")) shouldBe emptyMap()
        context.close()
        dump(file("context")) shouldBe ReferenceContextFiles.written
    }

    @Test
    fun `file format - pending writes of cleaned scopes are flushed as empty objects like Node-RED`() = runTest {
        val context = store("""{"cache":true}""", backgroundScope)
        context.open()
        context.set("n1:flow1", "a", n(1))
        context.set("n2:flow1", "b", n(2))
        context.set("flowX", "c", n(3))
        context.clean(listOf("flow1", "n1"))
        context.close()
        dump(file("context")) shouldBe ReferenceContextFiles.cleanQuirk
    }

    @Test
    fun `file format - context written by Node-RED is read with and without cache`() = runTest {
        ReferenceContextFiles.written.forEach { (rel, content) ->
            outputFile(Path(file("context"), *rel.split('/').toTypedArray()), content)
        }
        val expectFlow1 = """{"obj":{"a":1,"b":[1,2.5,-3,1e21,0.000001,1e-7],"c":{"d":null,"e":true,"f":false},""" +
            """"empty":{},"emptyArr":[]},"str":"quote\" backslash\\ nl\n tab\t unié€ 😀 ctrl\u0001",""" +
            """"nested":{"deep":{"value":"x"}}}"""
        for (cache in listOf(true, false)) {
            val context = store("""{"cache":$cache}""", backgroundScope)
            context.open()
            context.keys("global") shouldContainExactly listOf("foo", "num")
            context.get("global", "num") shouldBe n(42)
            KgObject().also { o -> context.keys("flow1").forEach { o[it] = context.get("flow1", it) } } shouldEql
                expectFlow1
            context.get("n1:flow1", "date") shouldBe s("2024-01-02T03:04:05.006Z")
            context.get("n1:flow1", "buf") shouldEql """{"type":"Buffer","data":[1,2,255]}"""
            context.get("n1:flow1", "arr[1][0].x") shouldBe s("y")
            context.get("n2:flow2", "circ") shouldEql """{"name":"c","list":[1,null]}"""
            context.close()
        }
        // Writing the same data again (KMP -> Node-RED direction) leaves the files byte-identical
        val context = store("""{"cache":true}""", backgroundScope)
        context.open()
        listOf("global", "flow1", "n1:flow1", "n2:flow2").forEach { scope ->
            context.keys(scope).forEach { key -> context.set(scope, key, context.get(scope, key)) }
        }
        context.close()
        dump(file("context")) shouldBe ReferenceContextFiles.written
    }

    // ---- behaviour not covered by the spec ------------------------------------------------------------------------

    @Test
    fun `cache - corrupt context file fails open with the Node-RED message`() = runTest {
        val path = file("context", "flowA", "flow.json")
        outputFile(path, "{abc")
        val e = assertFailsWith<ContextStoreException> { store("""{"cache":true}""").open() }
        e.message shouldBe "Invalid JSON in context file '$path'"
    }

    @Test
    fun `cache - empty context files, hidden dirs, plain files and non-json files are ignored on open`() = runTest {
        outputFile(file("context", "flowA", "flow.json"), "")
        outputFile(file("context", "flowA", "n1.json.123.tmp"), "{abc")
        outputFile(file("context", ".hidden", "flow.json"), "{abc")
        outputFile(file("context", "README"), "x")
        val context = store("""{"cache":true}""", backgroundScope)
        context.open()
        context.keys("flowA").shouldBeEmpty()
        context.close()
    }

    @Test
    fun `cache - close flushes pending writes and later sets are not scheduled`() = runTest {
        val context = store("""{"cache":true,"flushInterval":0}""", backgroundScope)
        context.open()
        context.set("flowA", "a", n(1))
        context.set("flowA", "b", n(2))
        context.close()
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe "{\n    \"a\": 1,\n    \"b\": 2\n}"
        context.set("flowA", "c", n(3))
        advanceTimeBy(60_000)
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe "{\n    \"a\": 1,\n    \"b\": 2\n}"
    }

    @Test
    fun `cache - delete removes the file and drops the pending write`() = runTest {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        context.set("n1:flowA", "a", n(1))
        advanceTimeBy(1001)
        readTextOrNull(file("context", "flowA", "n1.json")) shouldBe "{\n    \"a\": 1\n}"
        context.set("n1:flowA", "a", n(2))
        context.delete("n1:flowA")
        advanceTimeBy(2000)
        readTextOrNull(file("context", "flowA", "n1.json")) shouldBe null
        context.close()
    }

    @Test
    fun `cache - write errors are logged`() = runTest {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        context.set("flowA", "a", n(1))
        // A plain file where the flow directory should be makes the write fail
        outputFile(file("context", "flowA"), "not a dir")
        advanceTimeBy(1001)
        runCurrent()
        logs.filter { it.level == LogLevel.ERROR }.size shouldBe 1
        (logs.first { it.level == LogLevel.ERROR }.msg as String).startsWith("Error writing context: ") shouldBe true
        remove(file("context", "flowA"))
        context.close()
    }

    @Test
    fun `cache - circular reference warning alternates like Node-RED`() = runTest {
        val context = store("""{"cache":true}""", backgroundScope)
        context.open()
        val circ = KgObject().also { it["self"] = it }
        context.set("flowA", "c", circ)
        context.close()
        val context2 = store("""{"cache":false}""")
        context2.open()
        context2.set("flowB", "c", circ)
        context2.set("flowB", "c", circ)
        context2.set("flowB", "c", circ)
        logs.filter { it.level == LogLevel.WARN }.map { it.msg } shouldContainExactly listOf(
            "Context flowA contains a circular reference that cannot be persisted",
            "Context flowB contains a circular reference that cannot be persisted",
            "Context flowB contains a circular reference that cannot be persisted"
        )
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe "{\n    \"c\": {}\n}"
    }

    @Test
    fun `no cache - keys of global are not filtered and missing files give no keys`() = spec { context ->
        context.set("global", "set", n(1))
        context.keys("global") shouldContainExactly listOf("set")
        context.keys("unknown:flow").shouldBeEmpty()
        context.get("unknown:flow", "a.b") shouldBe KgUndefined
    }

    // ---- file helpers ---------------------------------------------------------------------------------------------

    private fun dump(dir: Path): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun walk(d: Path, rel: String) {
            if (!SystemFileSystem.exists(d)) return
            SystemFileSystem.list(d).forEach { p ->
                val r = if (rel.isEmpty()) p.name else "$rel/${p.name}"
                if (SystemFileSystem.metadataOrNull(p)?.isDirectory ==
                    true
                ) {
                    walk(p, r)
                } else {
                    out[r] = readTextOrNull(p)!!
                }
            }
        }
        walk(dir, "")
        return out.entries.sortedBy { it.key }.associate { it.key to it.value }
    }

    // ---- path safety (D41a) ----------------------------------------------------------------------------------------

    @Test
    fun `rejects scope ids that escape the context dir (RT-3)`() = spec { context ->
        for (scope in listOf("../flow", "..", "n1:..", "../../flows:t1", "a/b", "a\\b", "", "n1:", "x\u0000y")) {
            assertFailsWith<IllegalArgumentException>(scope) { context.set(scope, "foo", s("bar")) }.message shouldBe
                "invalid context scope id: " + (scope.split(':').firstOrNull { !isSafeSegment(it) } ?: scope)
            assertFailsWith<IllegalArgumentException>(scope) { context.get(scope, "foo") }
            assertFailsWith<IllegalArgumentException>(scope) { context.keys(scope) }
            context.delete(scope)
        }
        SystemFileSystem.exists(file("flow")) shouldBe false
        SystemFileSystem.exists(file("flows.json")) shouldBe false
        context.set("n1.a:t-1", "foo", s("bar"))
        context.get("n1.a:t-1", "foo") shouldBe s("bar")
    }

    @Test
    fun `with cache an unsafe scope stays in memory and is not written (RT-3)`() = spec {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        context.set("../flow", "foo", s("bar"))
        context.set("t1", "foo", s("ok"))
        context.get("../flow", "foo") shouldBe s("bar")
        advanceTimeBy(1100)
        SystemFileSystem.exists(file("flow")) shouldBe false
        json(readTextOrNull(file("context", "t1", "flow.json"))!!) shouldEql """{"foo":"ok"}"""
        logs.filter { it.level == LogLevel.ERROR }.map { it.msg } shouldBe
            listOf("Error writing context: Error: invalid context scope id: ../flow")
        context.clean(emptyList())
        context.close()
    }

    // ---- flush extension (R-CTX-13) -----------------------------------------------------------------------------

    @Test
    fun `flush - writes pending writes now and a fresh store reads them`() = runTest {
        val context = store("""{"cache":true,"flushInterval":3600}""", backgroundScope)
        context.open()
        context.set("n1:flowA", "started", KgBool(true))
        readTextOrNull(file("context", "flowA", "n1.json")) shouldBe null
        context.flush()
        readTextOrNull(file("context", "flowA", "n1.json")) shouldBe "{\n    \"started\": true\n}"
        val fresh = store("""{"cache":true}""", backgroundScope)
        fresh.open()
        fresh.get("n1:flowA", "started") shouldBe KgBool(true)
        fresh.close()
        context.close()
    }

    @Test
    fun `flush - cancels the pending timer and later sets schedule a new one`() = runTest {
        val context = store("""{"cache":true,"flushInterval":1}""", backgroundScope)
        context.open()
        context.set("flowA", "a", n(1))
        context.flush()
        advanceTimeBy(5000)
        flushLogs() shouldBe 1
        context.set("flowA", "a", n(2))
        advanceTimeBy(1100)
        flushLogs() shouldBe 2
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe "{\n    \"a\": 2\n}"
        context.flush() // nothing pending: no write
        flushLogs() shouldBe 2
        context.close()
        flushLogs() shouldBe 2
    }

    @Test
    fun `flush - without cache and after close it is a no-op`() = runTest {
        val uncached = store("""{"cache":false}""")
        uncached.open()
        uncached.set("flowA", "a", n(1))
        uncached.flush()
        readTextOrNull(file("context", "flowA", "flow.json")) shouldBe "{\n    \"a\": 1\n}"
        uncached.close()
        val cached = store("""{"cache":true,"flushInterval":3600}""", backgroundScope)
        cached.open()
        cached.close()
        cached.set("flowB", "a", n(1))
        cached.flush()
        flushLogs() shouldBe 0
        readTextOrNull(file("context", "flowB", "flow.json")) shouldBe null
    }

    @Test
    fun `flush - write errors are logged like the interval flush`() = runTest {
        val context = store("""{"cache":true,"flushInterval":3600}""", backgroundScope)
        context.open()
        context.set("flowA", "a", n(1))
        outputFile(file("context", "flowA"), "not a dir")
        context.flush()
        (logs.single { it.level == LogLevel.ERROR }.msg as String).startsWith("Error writing context: ") shouldBe true
        remove(file("context", "flowA"))
        context.close()
    }

    @Test
    fun `flush - the memory store does nothing`() = runTest {
        val memory = MemoryContextStore()
        memory.set("flowA", "a", n(1))
        memory.flush()
        memory.get("flowA", "a") shouldBe n(1)
    }

    private fun flushLogs() = logs.count { it.level == LogLevel.DEBUG && (it.msg as String).startsWith("Flushing") }

    private fun isSafeSegment(id: String) =
        id.isNotEmpty() && id != "." && id != ".." && id.none { it == '/' || it == '\\' || it == '\u0000' }
}
