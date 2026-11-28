// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.JsTypeError
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgDate
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KnotengruenClock
import io.github.valtechmobility.knotengruen.nodes.network.HttpRequestNode
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Helper ports; expected values were produced with Node 22 and the reference node_modules. */
class HttpHelpersTest {
    @Test
    fun `hash-sum matches the npm module`() {
        HashSum.sum(KgJson.parse("""{"content-type":"text/plain"}""")) shouldBe "44c4f7bf"
        val o = KgJson.parse("""{"a":[1,"x",null],"b":{"c":true},"e":null,"n":-1.5}""") as KgObject
        o["d"] = KgUndefined
        HashSum.sum(o) shouldBe "457a43c7"
        HashSum.sum(KgJson.parse("[]")) shouldBe "5d844489"
        HashSum.sum(KgString("x")) shouldBe "8daa197c"
        HashSum.sum(KgBuffer("ab".encodeToByteArray())) shouldBe "23c6a63f"
        HashSum.sum(KgDate(0.0)) shouldBe "43729980"
        // golden of conformance/cases/corpus/gaps/http-request/options
        HashSum.sum(
            KgJson.parse("""{"content-type":"text/plain; charset=utf-8","content-length":"11","connection":"close"}""")
        ) shouldBe
            "4a721cb4"
    }

    @Test
    fun `hashes match node crypto`() {
        val long = "x".repeat(200)
        Hashes.md5Hex("abc") shouldBe "900150983cd24fb0d6963f7d28e17f72"
        Hashes.md5Hex(long) shouldBe "30a83621ce5422fbdfdd539777458c78"
        Hashes.sha256Hex("abc") shouldBe "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        Hashes.sha256Hex(long) shouldBe "aa20c23e3201834050679e1d88941b9a6fed0557c9a705cb2c315e2e63fd486d"
        Hashes.sha512Hex("abc") shouldBe
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f"
        Hashes.sha512Hex(long) shouldBe
            "ef978e23dc520404ae16fd17bde9ee5945610d671551d6863a5ffbc99433fc726726e51f989b886191be9325b8f8b03b1a63fe3e5eff23d126c2f41f07d2bf87"
    }

    @Test
    fun `digest header without qop and with opaque`() {
        val h = DigestAuth.buildHeader("u", "p", "GET", "/x", """Digest realm="r", nonce="n", opaque="o"""")
        val ha1 = Hashes.md5Hex("u:r:p")
        val ha2 = Hashes.md5Hex("GET:/x")
        h shouldBe
            """Digest username="u", realm="r", nonce="n", uri="/x", response="${Hashes.md5Hex(
                "$ha1:n:$ha2"
            )}", opaque="o""""
    }

    /** Reference: `crypto.randomUUID().replace(/-/g, '')`, a random (version 4) UUID from a CSPRNG. */
    @Test
    fun `digest cnonce is a random UUID without dashes`() {
        val samples = 32
        val cnonces = List(samples) {
            val h = DigestAuth.buildHeader("u", "p", "GET", "/x", """Digest qop="auth", realm="r", nonce="n"""")
            Regex("cnonce=\"([^\"]*)\"").find(h)!!.groupValues[1]
        }
        cnonces.forEach { it.matches(Regex("[0-9a-f]{12}4[0-9a-f]{3}[89ab][0-9a-f]{15}")) shouldBe true }
        cnonces.toSet().size shouldBe samples
    }

    @Test
    fun `digest header errors`() {
        assertFailsWith<IllegalArgumentException> { DigestAuth.buildHeader("u", "p", "GET", "/", "") }
            .message shouldBe "Invalid or missing WWW-Authenticate header"
        assertFailsWith<IllegalArgumentException> { DigestAuth.buildHeader("u", "p", "GET", "/", "Digest realm=\"r\"") }
            .message shouldBe "Invalid digest challenge: missing nonce"
        assertFailsWith<IllegalArgumentException> { DigestAuth.buildHeader("u", "p", "GET", "/", "Digest nonce=\"n\"") }
            .message shouldBe "Invalid digest challenge: missing realm"
    }

    @Test
    fun `querystring stringify matches node`() {
        val o = KgJson.parse("""{"a":[1,2],"b":"x y","c":true,"d":null,"e":{"f":1},"g":[]}""") as KgObject
        o["k é"] = io.github.valtechmobility.knotengruen.core.model.KgNumber(Double.NaN)
        JsUri.stringifyQuery(o) shouldBe "a=1&a=2&b=x%20y&c=true&d=&e=&k%20%C3%A9="
        JsUri.stringifyQuery(KgString("x")) shouldBe ""
        assertFailsWith<JsUriError> { JsUri.encodeURIComponent(Char(0xD800).toString()) }
    }

    @Test
    fun `decodeURIComponent`() {
        JsUri.decodeURIComponent("a%20%C3%A4%F0%9F%98%80") shouldBe "a ä😀"
        assertFailsWith<JsUriError> { JsUri.decodeURIComponent("%ZZ") }
        assertFailsWith<JsUriError> { JsUri.decodeURIComponent("%C3") }
        assertFailsWith<JsUriError> { JsUri.decodeURIComponent("%C3%41") }
        assertFailsWith<JsUriError> { JsUri.decodeURIComponent("%FF") }
    }

    @Test
    fun `cookie parse and serialize match the cookie module`() {
        CookieCodec.parse("a=1; b=\"q\"; c=%41;d=%ZZ; a=2") shouldBe
            mapOf("a" to "1", "b" to "q", "c" to "A", "d" to "%ZZ")
        CookieCodec.parse("x") shouldBe emptyMap()
        CookieCodec.parse("k;v=1") shouldBe mapOf("v" to "1")
        CookieCodec.serialize("a", "b c") shouldBe "a=b%20c"
        assertFailsWith<JsTypeError> { CookieCodec.serialize("a b", "c") }
        assertFailsWith<JsTypeError> { CookieCodec.serialize("a", "b;c") { it } }
        val c = CookieCodec.extractCookies(listOf("s=abc; Path=/; HttpOnly", "bad", "=x"))
        KgJson.stringify(c) shouldBe """{"s":{"Path":"/","value":"abc"}}"""
    }

    @Test
    fun `cookie jar expires cookies against the runtime clock`() {
        // Expires is compared with Date.now() of the runtime (Red.clock), not the system clock
        val now = 1_710_239_400_000L // 2024-03-12T10:30:00Z
        val jar = CookieJar { now }
        val url = HttpUrl.parse("http://a.example.com/")
        jar.setCookie("past=1; Expires=Tue, 12 Mar 2024 10:29:59 GMT", url)
        jar.setCookie("future=2; Expires=Tue, 12 Mar 2024 10:30:01 GMT", url)
        jar.cookieString(url) shouldBe "future=2"
    }

    @Test
    fun `cookie jar matching`() {
        val jar = CookieJar(KnotengruenClock.System::nowMillis)
        val base = HttpUrl.parse("http://a.example.com/dir/page")
        jar.setCookie("p=1", base) // default path /dir
        jar.setCookie("root=2; Path=/", base)
        jar.setCookie("dom=3; Domain=example.com; Path=/", base)
        jar.setCookie("sec=4; Secure; Path=/", base)
        jar.setCookie("other=5; Domain=other.com", base) // rejected
        jar.setCookie("gone=6; Max-Age=0", base)
        jar.setCookie("old=7; Expires=Thu, 01 Jan 1970 00:00:00 GMT", base)
        jar.setCookie("root=22; Path=/", base) // replaces
        jar.cookieString(HttpUrl.parse("http://a.example.com/dir/x")) shouldBe "p=1; root=22; dom=3"
        jar.cookieString(HttpUrl.parse("https://b.example.com/")) shouldBe "dom=3"
        jar.cookieString(HttpUrl.parse("https://a.example.com/")) shouldBe "root=22; dom=3; sec=4"
        jar.cookieString(HttpUrl.parse("http://example.org/")) shouldBe ""
        CookieJar.parseCookieDate("Wed, 21 Oct 2015 07:28:00 GMT") shouldBe 1445412480000L
        assertNull(CookieJar.parseCookieDate("garbage"))
        CookieJar.parseCookieDate("Wed, 21-Oct-15 07:28:00 GMT") shouldBe 1445412480000L // two-digit year
        assertNull(CookieJar.parseCookieDate("Wed, 21 Oct 1600 07:28:00 GMT"))
        // tough-cookie parseDate: tokens in any order, Date.UTC roll-over, field limits
        CookieJar.parseCookieDate("2015 Oct 21 07:28:00") shouldBe 1445412480000L
        CookieJar.parseCookieDate("Wed, 31 Feb 2021 00:00:00 GMT") shouldBe 1614729600000L
        CookieJar.parseCookieDate("Thu, 01 Jan 1970 00:00:00 GMT") shouldBe 0L
        assertNull(CookieJar.parseCookieDate("Wed, 21 Oct 2015 24:00:00 GMT"))
        assertNull(CookieJar.parseCookieDate("Wed, 32 Oct 2015 07:28:00 GMT"))
        assertNull(CookieJar.parseCookieDate(""))
    }

    @Test
    fun `nodeHref keeps credentials and the encoded fragment like Node's url href`() {
        // Got's response.url (msg.responseUrl) is the full WHATWG href; requests never send the fragment
        HttpUrl.parse("http://u:p@h/a?q#frag ment<\"x\">`ä").let {
            it.nodeHref shouldBe "http://u:p@h/a?q#frag%20ment%3C%22x%22%3E%60%C3%A4"
            it.href shouldBe "http://h/a?q"
        }
        HttpUrl.parse("http://h/a#").nodeHref shouldBe "http://h/a#"
        HttpUrl.parse("http://h/a").nodeHref shouldBe "http://h/a"
        HttpUrl.parse("http://h/a#f").resolve("/b").nodeHref shouldBe "http://h/b"
        HttpUrl.parse("http://h/a").resolve("/b#g").nodeHref shouldBe "http://h/b#g"
        HttpUrl.parse("http://u:p@h/a?q").resolve("#only").nodeHref shouldBe "http://u:p@h/a?q#only"
    }

    @Test
    fun `url parsing follows WHATWG for http`() {
        val u = HttpUrl.parse("http://User:p%40ss@EXAMPLE.com:80/a/./b/../c d?x=ä y#f")
        u.hrefWithCredentials shouldBe "http://User:p%40ss@example.com/a/c%20d?x=%C3%A4%20y"
        u.username shouldBe "User"
        u.password shouldBe "p%40ss"
        HttpUrl.parse("https://h:443").href shouldBe "https://h/"
        HttpUrl.parse("http://h/p?a=%zz").href shouldBe "http://h/p?a=%zz"
        HttpUrl.parse("http://[::1]:8080/x").let {
            it.href shouldBe "http://[::1]:8080/x"
            it.effectivePort shouldBe
                8080
        }
        val base = HttpUrl.parse("http://h/a/b/c")
        base.resolve("../z?q").href shouldBe "http://h/a/z?q"
        base.resolve("//o:1/p").href shouldBe "http://o:1/p"
        HttpUrl.parse("http://h/a?x").resolve("?n").href shouldBe "http://h/a?n"
        base.resolve("https://x/y").href shouldBe "https://x/y"
        base.resolve("").href shouldBe "http://h/a/b/c"
        assertFailsWith<JsTypeError> { HttpUrl.parse("http://") }
        assertFailsWith<JsTypeError> { HttpUrl.parse("http://h:99999/") }
        assertFailsWith<JsTypeError> { HttpUrl.parse("ftp://h/") }
        assertNull(HttpUrl.parseOrNull("/relative"))
    }

    @Test
    fun `node header rules and percent fix-up`() {
        val h = HttpRequestNode.nodeHeaders(
            listOf(
                "set-cookie" to "a=1",
                "x" to "1",
                "x" to "2",
                "content-type" to "a",
                "content-type" to "b",
                "cookie" to "c=1",
                "cookie" to "d=2",
                "set-cookie" to "b=2"
            )
        )
        KgJson.stringify(h) shouldBe
            """{"set-cookie":["a=1","b=2"],"x":"1, 2","content-type":"a","cookie":"c=1; d=2"}"""
        HttpRequestNode.escapeLonePercents("http://h/%zz?a=%41&b=%&c=%%41&d=%4") shouldBe
            "http://h/%zz?a=%41&b=%25&c=%25%41&d=%254"
        HttpRequestNode.escapeLonePercents("http://h/?") shouldBe "http://h/?"
    }

    @Test
    fun `multipart form`() {
        val form = MultipartForm(boundary = "B")
        val payload = KgJson.parse("""{"s":"x","n":1,"o":{"value":"v","options":{"filename":"a/b.png"}},"skip":null}""")
        val built = MultipartForm.of(payload)
        built.contentType.startsWith("multipart/form-data; boundary=--------------------------") shouldBe true
        form.append("f", KgBuffer(byteArrayOf(1)))
        form.append("t", KgString("v"), KgJson.parse("""{"filename":"x.unknown","contentType":"text/x"}"""))
        form.bytes().decodeToString() shouldBe
            "--B\r\nContent-Disposition: form-data; name=\"f\"\r\nContent-Type: application/octet-stream\r\n\r\n" +
            "\u0001\r\n" +
            "--B\r\nContent-Disposition: form-data; name=\"t\"; filename=\"x.unknown\"\r\nContent-Type: text/x\r\n\r\nv\r\n--B--\r\n"
        built.bytes().decodeToString().contains("filename=\"b.png\"\r\nContent-Type: image/png") shouldBe true
    }
}
