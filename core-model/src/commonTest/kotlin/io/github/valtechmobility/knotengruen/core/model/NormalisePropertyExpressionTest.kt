// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Port of util_spec.js `describe('normalisePropertyExpression')`.
 * Test names keep the original `it(...)` text; characters illegal in JVM method names are mapped
 * `.` -> `_`, `[` -> `(`, `]` -> `)`, `<blank>` -> `(blank)`. Duplicate JS names get a ` dupN` suffix.
 */
class NormalisePropertyExpressionTest {
    private fun s(v: String) = KgString(v)
    private fun n(v: Int) = KgNumber(v.toDouble())
    private fun a(vararg v: KgValue) = KgArray(v.toMutableList())

    private fun testABC(input: String, vararg expected: KgValue) {
        assertEql(KgArray(expected.toMutableList()), KgArray(KgUtil.normalisePropertyExpression(input).toMutableList()))
    }

    private fun testABCWithMessage(input: String, msg: KgValue, vararg expected: KgValue) {
        assertEql(
            KgArray(expected.toMutableList()),
            KgArray(KgUtil.normalisePropertyExpression(input, msg).toMutableList())
        )
    }

    private fun testInvalid(input: String, msg: KgValue? = null): InvalidExpressionException {
        val e = assertFailsWith<InvalidExpressionException> { KgUtil.normalisePropertyExpression(input, msg) }
        assertEquals("INVALID_EXPR", e.code)
        return e
    }

    private fun testToString(input: String, msg: KgValue?, expected: String) {
        assertEquals(expected, KgUtil.normalisePropertyExpressionToString(input, msg))
    }

    @Test fun `pass a_b_c`() = testABC("a.b.c", s("a"), s("b"), s("c"))

    @Test fun `pass a("b")("c")`() = testABC("a[\"b\"][\"c\"]", s("a"), s("b"), s("c"))

    @Test fun `pass a("b")_c`() = testABC("a[\"b\"].c", s("a"), s("b"), s("c"))

    @Test fun `pass a('b')_c`() = testABC("a['b'].c", s("a"), s("b"), s("c"))

    @Test fun `pass a(0)_c`() = testABC("a[0].c", s("a"), n(0), s("c"))

    @Test fun `pass a_0_c`() = testABC("a.0.c", s("a"), n(0), s("c"))

    @Test fun `pass a('a_b(0)')_c`() = testABC("a['a.b[0]'].c", s("a"), s("a.b[0]"), s("c"))

    @Test fun `pass a(0)(0)(0)`() = testABC("a[0][0][0]", s("a"), n(0), n(0), n(0))

    @Test fun `pass '1_2_3_4'`() = testABC("'1.2.3.4'", s("1.2.3.4"))

    @Test fun `pass 'a_b'(1)`() = testABC("'a.b'[1]", s("a.b"), n(1))

    @Test fun `pass 'a_b'_c`() = testABC("'a.b'.c", s("a.b"), s("c"))

    @Test fun `pass a(msg_b)`() = testABC("a[msg.b]", s("a"), a(s("msg"), s("b")))

    @Test fun `pass a(msg(msg_b))`() = testABC("a[msg[msg.b]]", s("a"), a(s("msg"), a(s("msg"), s("b"))))

    @Test fun `pass a(msg_b) dup2`() = testABC("a[msg.b]", s("a"), a(s("msg"), s("b")))

    @Test fun `pass a(msg_b) dup3`() = testABC("a[msg.b]", s("a"), a(s("msg"), s("b")))

    @Test fun `pass a(msg('b)"('))`() = testABC("a[msg['b]\"[']]", s("a"), a(s("msg"), s("b]\"[")))

    @Test fun `pass a(msg('b)('))`() = testABC("a[msg['b][']]", s("a"), a(s("msg"), s("b][")))

    @Test fun `pass b(msg_a)(2)`() = testABC("b[msg.a][2]", s("b"), a(s("msg"), s("a")), n(2))

    @Test fun `pass b(msg_a)(2) (with message)`() =
        testABCWithMessage("b[msg.a][2]", kg("""{"a":"foo"}"""), s("b"), s("foo"), n(2))

    @Test fun `pass a_$b_c`() = testABC("a.\$b.c", s("a"), s("\$b"), s("c"))

    @Test fun `pass a("$b")_c`() = testABC("a[\"\$b\"].c", s("a"), s("\$b"), s("c"))

    @Test fun `pass a__b_c`() = testABC("a._b.c", s("a"), s("_b"), s("c"))

    @Test fun `pass a("_b")_c`() = testABC("a[\"_b\"].c", s("a"), s("_b"), s("c"))

    @Test fun `pass a('a_b(0)')_c dup2`() = testToString("a['a.b[0]'].c", null, "a[\"a.b[0]\"][\"c\"]")

    @Test fun `pass a_b_c dup2`() = testToString("a.b.c", null, "a[\"b\"][\"c\"]")

    @Test fun `pass a(msg_c)(0)("fred")`() =
        testToString("a[msg.c][0][\"fred\"]", kg("""{"c":"123"}"""), "a[\"123\"][0][\"fred\"]")

    @Test fun `fail a'b'_c`() {
        testInvalid("a'b'.c")
    }

    @Test fun `fail a('b'_c`() {
        testInvalid("a['b'.c")
    }

    @Test fun `fail a()`() {
        testInvalid("a[]")
    }

    @Test fun `fail a)`() {
        testInvalid("a]")
    }

    @Test fun `fail a(`() {
        testInvalid("a[")
    }

    @Test fun `fail a(0d)`() {
        testInvalid("a[0d]")
    }

    @Test fun `fail a('`() {
        testInvalid("a['")
    }

    @Test fun `fail a(')`() {
        testInvalid("a[']")
    }

    @Test fun `fail a(0')`() {
        testInvalid("a[0']")
    }

    @Test fun `fail a_(0)`() {
        testInvalid("a.[0]")
    }

    @Test fun `fail (0)`() {
        testInvalid("[0]")
    }

    @Test fun `fail a(0`() {
        testInvalid("a[0")
    }

    @Test fun `fail a_`() {
        testInvalid("a.")
    }

    @Test fun `fail _a`() {
        testInvalid(".a")
    }

    @Test fun `fail a_ b`() {
        testInvalid("a. b")
    }

    @Test fun `fail  a_b`() {
        testInvalid(" a.b")
    }

    @Test fun `fail a(0)_(1)`() {
        testInvalid("a[0].[1]")
    }

    @Test fun `fail a('')`() {
        testInvalid("a['']")
    }

    @Test fun `fail 'a_b'c`() {
        testInvalid("'a.b'c")
    }

    @Test fun `fail (blank)`() {
        testInvalid("")
    }

    @Test fun `fail a(b)`() {
        testInvalid("a[b]")
    }

    @Test fun `fail a(msg_)`() {
        testInvalid("a[msg.]")
    }

    @Test fun `fail a(msg(()`() {
        testInvalid("a[msg[]")
    }

    @Test fun `fail a(msg_(())`() {
        testInvalid("a[msg.[]]")
    }

    @Test fun `fail a(msg('af))`() {
        testInvalid("a[msg['af]]")
    }

    @Test fun `fail b(msg_undefined)(2) (with message)`() {
        testInvalid("b[msg.undefined][2]", KgObject())
    }

    // ---- Additional golden cases (outputs captured from Node-RED 5.0.8 util.js) ----

    @Test
    fun errorMessagesMatchReference() {
        val cases = mapOf(
            "a'b'.c" to "Invalid property expression: unexpected ' at position 1",
            "a['b'.c" to "Invalid property expression: unexpected array expression at position 3",
            "a[]" to "Invalid property expression: unexpected ] at position 2",
            "a]" to "Invalid property expression: unexpected ] at position 1",
            "a[" to "Invalid property expression: unterminated expression",
            "a[0d]" to "Invalid property expression: unexpected array expression at position 2",
            "a['" to "Invalid property expression: unterminated expression",
            "a[0']" to "Invalid property expression: unexpected ' at position 3",
            "a.[0]" to "Invalid property expression: unexpected [ at position 2",
            "[0]" to "Invalid property expression: unexpected [ at position 0",
            "a." to "Invalid property expression: unterminated expression",
            ".a" to "Invalid property expression: unexpected . at position 0",
            "a. b" to "Invalid property expression: unexpected   at position 2",
            " a.b" to "Invalid property expression: unexpected ' ' at position 0",
            "a[0].[1]" to "Invalid property expression: unexpected [ at position 5",
            "a['']" to "Invalid property expression: zero-length string at position 3",
            "'a.b'c" to "Invalid property expression: unexpected c expression at position 5",
            "" to "Invalid property expression: zero-length",
            "a[b]" to "Invalid property expression: unexpected b at position 2",
            "a[msg.]" to "Invalid expression started at position 2",
            "a[msg[]" to "Invalid property expression: unmatched '[' at position 1",
            "a[msg.[]]" to "Invalid expression started at position 2",
            "a[\"b\"c]" to "Invalid property expression: unexpected array expression at position 3"
        )
        cases.forEach { (input, message) -> assertEquals(message, testInvalid(input).message, input) }
        assertEquals(
            "Invalid expression started at position 2",
            testInvalid("b[msg.undefined][2]", KgObject()).message
        )
    }

    @Test
    fun trailingNumericDotSegmentStaysAString() {
        testABC("a.0", s("a"), s("0"))
        testABC("a.0[1]", s("a"), s("0"), n(1))
        testABC("a[01]", s("a"), n(1))
        testABC("a[msg.b]c", s("a"), a(s("msg"), s("b")), s("c"))
    }

    @Test
    fun crossReferencesKeepTheirValueType() {
        testABCWithMessage("a[msg.b]", kg("""{"b":3}"""), s("a"), n(3))
        testABCWithMessage("a[msg.b]", kg("""{"b":null}"""), s("a"), KgNull)
        testABCWithMessage("a[msg.x.y]", kg("""{"x":{"y":"z"}}"""), s("a"), s("z"))
        testInvalid("a[msg.x.y.z]", kg("""{"x":"y"}"""))
    }

    @Test
    fun toStringFormsMatchReference() {
        testToString("a", null, "a")
        testToString("a[msg.b]", null, "a[msg,b]")
        testToString("a[msg.b]", kg("""{"b":1.5}"""), "a[1.5]")
        testToString("a['b\"c']", null, "a['b\"c']")
        testToString("a[msg.b]", kg("""{"b":{"x":1}}"""), "a[[object Object]]")
    }
}
