// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.runtime.context

import io.github.valtechmobility.knotengruen.core.model.InvalidExpressionException
import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.core.runtime.json
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Port of test/unit/@node-red/runtime/lib/nodes/context/memory_spec.js (sync and callback variants are the same here). */
class MemoryContextStoreTest {
    private val context = MemoryContextStore()

    private fun s(v: String) = KgString(v)
    private infix fun KgValue.shouldEql(expected: String) = assertTrue(deepEquals(json(expected)), "$this != $expected")

    @Test
    fun `get-set sync - should store property`() = runTest {
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("test"))
        context.get("nodeX", "foo") shouldBe s("test")
    }

    @Test
    fun `get-set sync - should store property - creates parent properties`() = runTest {
        context.set("nodeX", "foo.bar", s("test"))
        context.get("nodeX", "foo") shouldEql """{"bar":"test"}"""
    }

    @Test
    fun `get-set sync - should delete property`() = runTest {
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
    fun `get-set sync - should not shared context with other scope`() = runTest {
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("testX"))
        context.set("nodeY", "foo", s("testY"))
        context.get("nodeX", "foo") shouldBe s("testX")
        context.get("nodeY", "foo") shouldBe s("testY")
    }

    @Test
    fun `get-set sync - should throw the error if the error occurs`() = runTest {
        assertFailsWith<InvalidExpressionException> { context.set("nodeX", ".foo", s("test")) }
        assertFailsWith<InvalidExpressionException> { context.get("nodeX", ".foo") }
    }

    @Test
    fun `get-set async - should store property`() = runTest {
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("test"))
        context.get("nodeX", "foo") shouldBe s("test")
    }

    @Test
    fun `get-set async - should pass the error to callback if the error occurs`() = runTest {
        assertFailsWith<InvalidExpressionException> { context.set("nodeX", ".foo", s("test")) }
        assertFailsWith<InvalidExpressionException> { context.get("nodeX", ".foo") }
    }

    private suspend fun setFour() {
        context.set("nodeX", "one", s("test1"))
        context.set("nodeX", "two", s("test2"))
        context.set("nodeX", "three", s("test3"))
        context.set("nodeX", "four", s("test4"))
    }

    @Test
    fun `get-set sync - should get multiple values - all known`() = runTest {
        setFour()
        context.get("nodeX", listOf("one", "two", "four")) shouldBe listOf(s("test1"), s("test2"), s("test4"))
    }

    @Test
    fun `get-set sync - should get multiple values - include unknown`() = runTest {
        setFour()
        context.get("nodeX", listOf("one", "unknown.with.multiple.levels")) shouldBe listOf(s("test1"), KgUndefined)
    }

    @Test
    fun `get-set sync - should throw error if bad key included in multiple keys`() = runTest {
        setFour()
        assertFailsWith<InvalidExpressionException> { context.get("nodeX", listOf("one", ".foo", "three")) }
    }

    @Test
    fun `get-set async - should get multiple values - all known`() = runTest {
        setFour()
        context.get("nodeX", listOf("one", "two", "four")) shouldBe listOf(s("test1"), s("test2"), s("test4"))
    }

    @Test
    fun `get-set async - should get multiple values - include unknown`() = runTest {
        setFour()
        context.get("nodeX", listOf("one", "unknown")) shouldBe listOf(s("test1"), KgUndefined)
    }

    @Test
    fun `get-set async - should throw error if bad key included in multiple keys`() = runTest {
        setFour()
        assertFailsWith<InvalidExpressionException> { context.get("nodeX", listOf("one", ".foo", "three")) }
    }

    @Test
    fun `multi-key set - missing values are null, extra values ignored, undefined deletes`() = runTest {
        context.set("nodeX", listOf("a", "b.c", "d[0]"), listOf(s("x"), s("y")))
        KgArray(context.get("nodeX", listOf("a", "b", "d")).toMutableList()) shouldEql """["x",{"c":"y"},[null]]"""
        context.set("nodeX", listOf("a"), listOf(KgUndefined, s("ignored")))
        context.keys("nodeX") shouldContainExactly listOf("b", "d")
    }

    @Test
    fun `multi-key set - stops at a bad key and keeps the values set before it, like Node-RED`() = runTest {
        assertFailsWith<InvalidExpressionException> {
            context.set("nodeX", listOf("k1", ".foo", "k3"), listOf(s("1"), s("2"), s("3")))
        }
        context.get("nodeX", listOf("k1", "k3")) shouldBe listOf(s("1"), KgUndefined)
    }

    @Test
    fun `get on a missing parent gives undefined`() = runTest {
        context.set("nodeX", "foo", s("x"))
        context.get("nodeX", "bar.baz") shouldBe KgUndefined
    }

    @Test
    fun `keys sync - should enumerate context keys`() = runTest {
        context.keys("nodeX").shouldBeEmpty()
        context.set("nodeX", "foo", s("bar"))
        context.keys("nodeX") shouldContainExactly listOf("foo")
        context.set("nodeX", "abc.def", s("bar"))
        val keys = context.keys("nodeX")
        keys.size shouldBe 2
        keys[1] shouldBe "abc"
    }

    @Test
    fun `keys sync - should enumerate context keys in each scopes`() = runTest {
        context.keys("nodeX").shouldBeEmpty()
        context.keys("nodeY").shouldBeEmpty()
        context.set("nodeX", "foo", s("bar"))
        context.set("nodeY", "hoge", s("piyo"))
        context.keys("nodeX") shouldContainExactly listOf("foo")
        context.keys("nodeY") shouldContainExactly listOf("hoge")
    }

    @Test
    fun `keys sync - should enumerate global context keys`() = runTest {
        context.keys("global").shouldBeEmpty()
        context.set("global", "foo", s("bar"))
        context.keys("global") shouldContainExactly listOf("foo")
        context.set("global", "abc.def", s("bar"))
        context.keys("global") shouldContainExactly listOf("foo", "abc")
    }

    @Test
    fun `keys sync - should not return specific keys as global context keys`() = runTest {
        context.set("global", "set", s("bar"))
        context.set("global", "get", s("bar"))
        context.set("global", "keys", s("bar"))
        context.keys("global").shouldBeEmpty()
    }

    @Test
    fun `keys async - should enumerate context keys`() = runTest {
        context.keys("nodeX").shouldBeEmpty()
        context.set("nodeX", "foo", s("bar"))
        context.keys("nodeX") shouldContainExactly listOf("foo")
        context.set("nodeX", "abc.def", s("bar"))
        context.keys("nodeX")[1] shouldBe "abc"
    }

    @Test
    fun `delete - should delete context`() = runTest {
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldBe KgUndefined
        context.set("nodeX", "foo", s("abc"))
        context.set("nodeY", "foo", s("abc"))
        context.get("nodeX", "foo") shouldBe s("abc")
        context.get("nodeY", "foo") shouldBe s("abc")
        context.delete("nodeX")
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldNotBe KgUndefined
    }

    @Test
    fun `clean - should clean unnecessary context`() = runTest {
        context.set("nodeX", "foo", s("abc"))
        context.set("nodeY", "foo", s("abc"))
        context.get("nodeX", "foo") shouldBe s("abc")
        context.get("nodeY", "foo") shouldBe s("abc")
        context.clean(emptyList())
        context.get("nodeX", "foo") shouldBe KgUndefined
        context.get("nodeY", "foo") shouldBe KgUndefined
    }

    @Test
    fun `clean - should not clean active context`() = runTest {
        context.set("nodeX", "foo", s("abc"))
        context.set("nodeY", "foo", s("abc"))
        context.clean(listOf("nodeX"))
        context.get("nodeX", "foo") shouldNotBe KgUndefined
        context.get("nodeY", "foo") shouldBe KgUndefined
    }

    @Test
    fun `clean - should not clean global context`() = runTest {
        context.set("global", "foo", s("abc"))
        context.get("global", "foo") shouldBe s("abc")
        context.clean(listOf("global"))
        context.get("global", "foo") shouldNotBe KgUndefined
        context.clean(emptyList())
        context.get("global", "foo") shouldBe s("abc")
    }

    @Test
    fun `clean keeps node contexts whose node id prefix is active`() = runTest {
        context.set("n1:flowA", "foo", s("abc"))
        context.set("n2:flowA", "foo", s("abc"))
        context.open()
        context.clean(listOf("n1"))
        context.get("n1:flowA", "foo") shouldBe s("abc")
        context.get("n2:flowA", "foo") shouldBe KgUndefined
        context.close()
    }
}
