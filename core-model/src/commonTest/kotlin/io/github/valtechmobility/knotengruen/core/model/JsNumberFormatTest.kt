// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.core.model

import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertEquals

class JsNumberFormatTest {
    private fun check(expected: String, d: Double) = assertEquals(expected, formatJsNumber(d), "for $d")

    @Test
    fun integers() {
        check("0", 0.0)
        check("0", -0.0)
        check("1", 1.0)
        check("-42", -42.0)
        check("123456789012345680000", 123456789012345678901.0)
    }

    @Test
    fun fractions() {
        check("0.1", 0.1)
        check("0.30000000000000004", 0.1 + 0.2)
        check("1.5", 1.5)
        check("0.000001", 0.000001)
        check("1e-7", 0.0000001)
        check("1.234e-7", 0.0000001234)
    }

    @Test
    fun largeExponents() {
        check("1e+21", 1e21)
        check("1.5e+300", 1.5e300)
        check("100000000000000000000", 1e20)
    }

    @Test
    fun specials() {
        check("NaN", Double.NaN)
        check("Infinity", Double.POSITIVE_INFINITY)
        check("-Infinity", Double.NEGATIVE_INFINITY)
        check("5e-324", Double.MIN_VALUE)
        check("1.7976931348623157e+308", Double.MAX_VALUE)
    }

    /** Node.js String(x) for ~4900 doubles (tools/reference/js-number-corpus.js), positive and negated. */
    @Test
    fun `corpus matches JavaScript String(x)`() {
        val failures = JS_NUMBER_CORPUS.mapNotNull { line ->
            val (bits, js) = line.split(' ')
            val d = Double.fromBits(bits.toULong(16).toLong())
            val actual = formatJsNumber(d)
            val negated = formatJsNumber(-d)
            if (actual == js && negated == "-$js") null else "$bits: expected $js but was $actual / $negated"
        }
        assertEquals(emptyList(), failures.take(20), "${failures.size} of ${JS_NUMBER_CORPUS.size} differ")
    }

    /** The exact path on its own (on JVM/Android it only runs for > 15 digits or subnormals). */
    @Test
    fun `free-format digits match JavaScript for the whole corpus`() {
        val failures = JS_NUMBER_CORPUS.take(if (platformToStringIsShortest) 400 else Int.MAX_VALUE).mapNotNull {
            val (bits, js) = it.split(' ')
            val d = Double.fromBits(bits.toULong(16).toLong())
            val expected = digitsOf(js)
            if (freeFormatDigits(d) == expected) null else "$bits: $js"
        }
        assertEquals(emptyList(), failures.take(20))
    }

    /**
     * Values where Android ART's Double.toString (pre-JDK-19 FloatingDecimal, API 33) is not shortest or not closest
     * (MODEL-1): the digits must not come from the platform.
     */
    @Test
    fun `shortest digits do not depend on the platform Double toString`() {
        freeFormatDigits(1e23) shouldBe ("1" to 24)
        freeFormatDigits(5e22) shouldBe ("5" to 23)
        freeFormatDigits(2.82879384806159E17) shouldBe ("282879384806159" to 18)
        freeFormatDigits(Double.fromBits(0x453357c6b11305b1)) shouldBe ("23384101671562635" to 26)
        freeFormatDigits(Double.MIN_VALUE) shouldBe ("5" to -323)
        freeFormatDigits(Double.MAX_VALUE) shouldBe ("17976931348623157" to 309)
        freeFormatDigits(0.1 + 0.2) shouldBe ("30000000000000004" to 0)
    }
}
