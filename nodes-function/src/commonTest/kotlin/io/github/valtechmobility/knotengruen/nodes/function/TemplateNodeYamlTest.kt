// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS")

package io.github.valtechmobility.knotengruen.nodes.function

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.UnsupportedFeatureException
import io.github.valtechmobility.knotengruen.core.model.formatIsoDate
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test

/** [YamlSubset] against js-yaml 4 `yaml.load` (expectations generated with node). */
class TemplateNodeYamlTest {
    private val supported = listOf(
        "" to "undefined",
        "\n" to "undefined",
        " " to "undefined",
        "#" to "null",
        "  \n  " to "null",
        "\ufeff" to "undefined",
        "\ufeffa: 1" to "{\"a\":1}",
        "# only a comment\n\n" to "null",
        "key: message\nvalue: Hello, World!" to "{\"key\":\"message\",\"value\":\"Hello, World!\"}",
        "a: 1\nb: -2\nc: +3\nd: 0x1F\ne: 0o17\nf: 0b101\ng: 012\nh: 0\ni: -0\nj: +0x10\nk: -0b11\nl: 0o8\nm: 0xAbC" to
            "{\"a\":1,\"b\":-2,\"c\":3,\"d\":31,\"e\":15,\"f\":5,\"g\":12,\"h\":0,\"i\":0,\"j\":16,\"k\":-3,\"l\":\"0" +
            "o8\",\"m\":2748}",
        "a: 1.5\nb: -.5\nc: 1e3\nd: 2.5E-2\ne: .inf\nf: -.Inf\ng: .NaN\nh: 1.\ni: 6.02e+23\nj: +1.5\nk: +.inf\nl: .5" +
            "\nm: 0.\nn: +.5\no: -0.0" to
            "{\"a\":1.5,\"b\":\"-.5\",\"c\":1000,\"d\":0.025,\"e\":\"<Infinity>\",\"f\":\"<-Infinity>\",\"g\":\"<NaN>" +
            "\",\"h\":1,\"i\":6.02e+23,\"j\":1.5,\"k\":\"<Infinity>\",\"l\":0.5,\"m\":0,\"n\":\"+.5\",\"o\":0}",
        "a: true\nb: True\nc: TRUE\nd: false\ne: False\nf: FALSE\ng: yes\nh: no\ni: on\nj: tRUE" to
            "{\"a\":true,\"b\":true,\"c\":true,\"d\":false,\"e\":false,\"f\":false,\"g\":\"yes\",\"h\":\"no\",\"i\":" +
            "\"on\",\"j\":\"tRUE\"}",
        "a: null\nb: Null\nc: NULL\nd: ~\ne:\nf: nULL\ng: #c" to
            "{\"a\":null,\"b\":null,\"c\":null,\"d\":null,\"e\":null,\"f\":\"nULL\",\"g\":null}",
        "a: 2001-12-14\nb: 2001-12-14t21:59:43.10-05:00\nc: 2001-12-14 21:59:43.10 -5\nd: 2001-12-15T02:59:43.1Z\ne: " +
            "2002-12-14 21:59:43\nf: 2001-1-1 1:02:03\ng: 2001-12-14 21:59:43.1234 +05:30\nh: 0050-01-01\ni: 2001-13" +
            "-40" to
            "{\"a\":\"2001-12-14T00:00:00.000Z\",\"b\":\"2001-12-15T02:59:43.100Z\",\"c\":\"2001-12-15T02:59:43.100Z" +
            "\",\"d\":\"2001-12-15T02:59:43.100Z\",\"e\":\"2002-12-14T21:59:43.000Z\",\"f\":\"2001-01-01T01:02:0" +
            "3.000Z\",\"g\":\"2001-12-14T16:29:43.123Z\",\"h\":\"1950-01-01T00:00:00.000Z\",\"i\":\"2002-02-09T0" +
            "0:00:00.000Z\"}",
        "a: hello   # comment\nb: a#b\nc: x # y # z\n# full line comment\n   # indented comment\nd: '#not comment'\ne" +
            ": b #c: d\nf:  x  y  \ng: 1 #\nh: x#\ni: \u00a0x" to
            "{\"a\":\"hello\",\"b\":\"a#b\",\"c\":\"x\",\"d\":\"#not comment\",\"e\":\"b\",\"f\":\"x  y\",\"g\":1,\"h" +
            "\":\"x#\",\"i\":\"\u00a0x\"}",
        "s1: 'it''s'\ns2: \"tab\\there\\n\\\"q\\\" \\\\ \\/ \\x41 \\u00e9 \\U0001F600 \\0 \\a \\b \\v \\f \\r \\e \\N" +
            " \\_ \\L \\P \\ \"\ns3: ''\ns4: \"\"  # c\ns5: 'x'#c\ns6: \"x\" # c\ns7: 'x'  " to
            "{\"s1\":\"it's\",\"s2\":\"tab\\there\\n\\\"q\\\" \\\\ / A \u00e9 \ud83d\ude00 \\u0000 \\u0007 \\b \\u000" +
            "b \\f \\r \\u001b \u0085 \u00a0 \u2028 \u2029  \",\"s3\":\"\",\"s4\":\"\",\"s5\":\"x\",\"s6\":\"x\"" +
            ",\"s7\":\"x\"}",
        "1: one\n-1: minus\n1.5: f\ntrue: t\nnull: n\n.inf: inf\n0x10: hex\nkey with spaces  : v\na:b: c\n-x: d\n?q: " +
            "e\n:c: f\n-0: z\n1e3: k\nFalse: F" to
            "{\"0\":\"z\",\"1\":\"one\",\"16\":\"hex\",\"1000\":\"k\",\"-1\":\"minus\",\"1.5\":\"f\",\"true\":\"t\"," +
            "\"null\":\"n\",\"Infinity\":\"inf\",\"key with spaces\":\"v\",\"a:b\":\"c\",\"-x\":\"d\",\"?q\":\"e" +
            "\",\":c\":\"f\",\"false\":\"F\"}",
        "hello" to "\"hello\"",
        "a #c: d" to "\"a\"",
        "42" to "42",
        "-3.5" to "-3.5",
        "true" to "true",
        "~" to "null",
        "'quoted'" to "\"quoted\"",
        "\"dq\"" to "\"dq\"",
        "\"top\" # c" to "\"top\"",
        "a:b" to "\"a:b\"",
        "hello # comment" to "\"hello\"",
        "abc  " to "\"abc\"",
        "a: 1\r\nb: 2\r\n" to "{\"a\":1,\"b\":2}",
        "a: 1\rb: 2" to "{\"a\":1,\"b\":2}",
        "url: http://example.com:8080/path?x=1" to "{\"url\":\"http://example.com:8080/path?x=1\"}",
        "a: x, y, z" to "{\"a\":\"x, y, z\"}",
        "__proto__: 1" to "{\"__proto__\":1}",
        "a: :x" to "{\"a\":\":x\"}",
        "a: -x" to "{\"a\":\"-x\"}",
        "a: ?x" to "{\"a\":\"?x\"}",
        "a: 1\n\n\nb: 2\n" to "{\"a\":1,\"b\":2}",
        "a: 1 # c\n" to "{\"a\":1}",
        "a: 1_000" to "{\"a\":\"1_000\"}",
        "a: 0b" to "{\"a\":\"0b\"}",
        "a: 0x" to "{\"a\":\"0x\"}",
        "a: 0o" to "{\"a\":\"0o\"}",
        "a: 1e400" to "{\"a\":\"1e400\"}",
        "a: 123456789012345678901234567890" to "{\"a\":1.2345678901234568e+29}",
        "a: \"\"\nb: ''" to "{\"a\":\"\",\"b\":\"\"}",
        "a: 'x: y'" to "{\"a\":\"x: y\"}",
        "a: \"x # y\"" to "{\"a\":\"x # y\"}"
    )

    /** JSON.stringify with Dates as ISO strings and non-finite numbers as `<Infinity>` etc. */
    private fun render(v: KgValue): String {
        fun map(v: KgValue): KgValue = when (v) {
            is KgDate -> KgString(formatIsoDate(v.epochMillis))

            is KgNumber -> if (v.value.isFinite()) {
                v
            } else {
                KgString(
                    "<${if (v.value.isNaN()) {
                        "NaN"
                    } else if (v.value > 0) {
                        "Infinity"
                    } else {
                        "-Infinity"
                    }}>"
                )
            }

            is KgObject -> KgObject().also { o -> v.entries().forEach { (k, x) -> o[k] = map(x) } }

            is KgArray -> KgArray(v.items.mapTo(mutableListOf()) { map(it) })

            else -> v
        }
        return if (v == KgUndefined) "undefined" else KgJson.stringify(map(v))
    }

    @Test
    fun `loads the supported subset like js-yaml`() {
        supported.forEach { (input, expected) -> withClue(input) { render(YamlSubset.load(input)) shouldBe expected } }
    }

    @Test
    fun `reports everything outside the subset as unsupported`() {
        listOf(
            "a: [1, 2\nb: 2", "a:\n  b: 1", "- a\n- b", "a: [1, 2]", "a: {b: 1}", "a: |\n  text", "a: >\n  text",
            "a: &x 1\nb: *x", "a: !!str 1", "---\na: 1", "a: 1\n---\nb: 2", "%YAML 1.2\n---\na: 1", "a: 'unclosed",
            "a: \"unclosed", "\"k\": 1", "'k': 1", "a: \"\\q\"", "a: \"\\x4\"", "a: \"\\U00110000\"", "a: \"\\\"",
            "<<: {a: 1}",
            "a:\tb", "hello\nworld", "  a: 1", "? a\n: b", "a: @x", "a: `x", "a: %x", "a: ,x", "a: }", "a: 'x'y",
            "a: \"x\"y", ": x", "a: b:", "a: 1\nb: c: d", "a: 1\nb", "2001-12-14: x", "a: \u0085", "a: -", "a: ?",
            "a: - x"
        ).forEach { input ->
            withClue(input) {
                shouldThrow<UnsupportedFeatureException> { YamlSubset.load(input) }.message!! shouldStartWith
                    "unsupported: yaml "
            }
        }
    }

    @Test
    fun `duplicated keys fail like js-yaml`() {
        shouldThrow<YamlException> { YamlSubset.load("a: 1\na: 2") }.message shouldBe "duplicated mapping key (2:1)"
        shouldThrow<YamlException> { YamlSubset.load("x: 1\n\nab: 2\n# c\nab: 3") }.message shouldBe
            "duplicated mapping key (5:1)"
        shouldThrow<YamlException> { YamlSubset.load("null: 1\n~: 2") }.message shouldBe "duplicated mapping key (2:1)"
    }
}
