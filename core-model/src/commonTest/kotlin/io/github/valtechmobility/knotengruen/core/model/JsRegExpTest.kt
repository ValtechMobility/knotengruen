// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertFailsWith

/** Expected values were produced with Node.js 22 (`new RegExp(p, f)`, `String.prototype.replace`). */
class JsRegExpTest {
    private fun test(pattern: String, input: String, flags: String = "") = JsRegExp.compile(pattern, flags).test(input)
    private fun replace(pattern: String, input: String, replacement: String, flags: String = "g") =
        JsRegExp.compile(pattern, flags).replace(input, replacement)
    private fun syntaxError(pattern: String, flags: String = "") =
        assertFailsWith<JsSyntaxError> { JsRegExp.compile(pattern, flags) }.message

    @Test
    fun `basic matching and ignore case`() {
        test("[abc]+", "abbabac") shouldBe true
        test("\\d+", "This is not a digit") shouldBe false
        test("onetwothree", "oneTWOthree") shouldBe false
        test("onetwothree", "oneTWOthree", "i") shouldBe true
        test("", "anything") shouldBe true
        test("^a.c$", "a\nc") shouldBe false
        test("^a.c$", "abc") shouldBe true
        test("^abc$", "abc\n") shouldBe false
        test("a\\sb", "a\u00A0b") shouldBe true
        test("a\\Sb", "a\u00A0b") shouldBe false
        test("[\\s]", "\uFEFF") shouldBe true
        test("\\bfoo\\b", "a foo b") shouldBe true
        test("\\Boo\\B", "foo") shouldBe false
        test("\\Bo\\B", "foo") shouldBe true
        test("\\Bo", "foo") shouldBe true
    }

    @Test
    fun `annex B literal forms`() {
        test("a{", "a{") shouldBe true
        test("{a}", "{a}") shouldBe true
        test("a}", "a}") shouldBe true
        test("]", "]") shouldBe true
        test("x{2}", "xx") shouldBe true
        test("x{2,}", "x") shouldBe false
        test("x{1,3}?", "x") shouldBe true
        test("[[]", "[") shouldBe true
        test("[a&&b]", "&") shouldBe true
        test("[]", "a") shouldBe false
        test("[^]", "\n") shouldBe true
        test("[\\d-z]", "-") shouldBe true
        test("[a-]", "-") shouldBe true
        test("[\\b]", "\b") shouldBe true
        test("[\\B]", "B") shouldBe true
        test("\\/\\-\\'\\a\\e", "/-'ae") shouldBe true
        test("\\p{L}", "p{L}") shouldBe true
        test("\\k", "k") shouldBe true
        test("\\x4", "x4") shouldBe true
        test("\\x41\\u0042", "AB") shouldBe true
        test("\\u00", "u00") shouldBe true
        test("\\cJ", "\n") shouldBe true
        test("\\c1", "\\c1") shouldBe true
        test("[\\c1]", "\u0011") shouldBe true
        test("\\0", "\u0000") shouldBe true
        test("\\101", "A") shouldBe true
        test("\\8", "8") shouldBe true
        test("[\\101]", "A") shouldBe true
        test("\\v\\f\\t", "\u000B\u000C\t") shouldBe true
        test("(?:a)|b", "b") shouldBe true
        test("(?=a)*a", "a") shouldBe true
        test("(?<=a)b", "ab") shouldBe true
        test("(?<!a)b", "ab") shouldBe false
        test("a.", "a\u0085") shouldBe true
    }

    @Test
    fun `backreferences and named groups`() {
        test("(a)\\1", "aa") shouldBe true
        test("(a)\\10", "aa0") shouldBe false
        test("(a)\\10", "a\u0008") shouldBe true
        test("(?<x_1>a)\\k<x_1>", "aa") shouldBe true
        test("\\2(a)", "\u0002a") shouldBe true
        replace("(?<first>\\w+) (?<last>\\w+)", "John Smith", "$<last>, $<first>$<none>") shouldBe "Smith, John"
    }

    @Test
    fun `replacement patterns`() {
        replace("(Hello)", "Hello World", "$1-$1-$1") shouldBe "Hello-Hello-Hello World"
        replace("\\d+", "Replace all numbers 12 and 14", "NUMBER") shouldBe "Replace all numbers NUMBER and NUMBER"
        replace("\\d+", "a1b2", "N", flags = "") shouldBe "aNb2"
        replace("b", "abc", "[$&|$`|$'|$$|$0|$2|$<x>]") shouldBe "a[b|a|c|$|$0|$2|$<x>]c"
        replace("(a)(b)?", "ab a", "<$2$1$01$10>") shouldBe "<baaa0> <aaa0>"
        replace("(?:)", "abc", "-") shouldBe "-a-b-c-"
        replace("x", "abc", "\$") shouldBe "abc"
        replace("c", "abc", "\$") shouldBe "ab\$"
        replace("(?<n>c)", "abc", "$<n") shouldBe "ab$<n"
    }

    @Test
    fun `escapeLiteral matches the text literally`() {
        val text = "a.b*c[d]-e{f}(g)+h?i,j\\k^l\$m|n#o p"
        JsRegExp.compile(JsRegExp.escapeLiteral(text), "g").replace("x${text}y", "-") shouldBe "x-y"
    }

    @Test
    fun `syntax errors use V8 messages`() {
        syntaxError("(", "g") shouldBe "Invalid regular expression: /(/g: Unterminated group"
        syntaxError("\\+**+", "g") shouldBe "Invalid regular expression: /\\+**+/g: Nothing to repeat"
        syntaxError("[b-a]") shouldBe "Invalid regular expression: /[b-a]/: Range out of order in character class"
        syntaxError("a{2,1}") shouldBe "Invalid regular expression: /a{2,1}/: numbers out of order in {} quantifier"
        syntaxError(")") shouldBe "Invalid regular expression: /)/: Unmatched ')'"
        syntaxError("[") shouldBe "Invalid regular expression: /[/: Unterminated character class"
        syntaxError("\\") shouldBe "Invalid regular expression: /\\/: \\ at end of pattern"
        syntaxError("(?<a") shouldBe "Invalid regular expression: /(?<a/: Invalid capture group name"
        syntaxError("{1}") shouldBe "Invalid regular expression: /{1}/: Nothing to repeat"
        syntaxError("x{1}{2}") shouldBe "Invalid regular expression: /x{1}{2}/: Nothing to repeat"
        syntaxError("^*") shouldBe "Invalid regular expression: /^*/: Nothing to repeat"
        syntaxError("(?x)") shouldBe "Invalid regular expression: /(?x)/: Invalid group"
        syntaxError("(?<a>.)(?<a>.)") shouldBe
            "Invalid regular expression: /(?<a>.)(?<a>.)/: Duplicate capture group name"
        syntaxError("(?<a>.)\\k<b>") shouldBe
            "Invalid regular expression: /(?<a>.)\\k<b>/: Invalid named capture referenced"
        syntaxError("a", "x") shouldBe "Invalid flags supplied to RegExp constructor 'x'"
    }

    @Test
    fun `String(re) gives the JS literal form`() {
        // expected values: Node.js 22 `String(new RegExp(p, f))`
        JsRegExp.compile("a/b", "gi").toString() shouldBe "/a\\/b/gi"
        JsRegExp.compile("a\\/[/]\n").toString() shouldBe "/a\\/[/]\\n/"
        JsRegExp.compile("").toString() shouldBe "/(?:)/"
        KgOpaque(JsRegExp.compile("^x", "i")).toJsString() shouldBe "/^x/i"
        KgOpaque(Any()).toJsString() shouldBe "[object Object]"
    }
}
