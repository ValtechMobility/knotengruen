// Kotlin/JS 2.0 rejects names with spaces; the test names are ported 1:1 (test code only)
// ktlint 1.1.1 has no max-line-length exemption for lines of long byte-exact string fixtures
@file:Suppress("NAME_CONTAINS_ILLEGAL_CHARS", "ktlint:standard:max-line-length")

package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.deepEquals
import io.github.valtechmobility.knotengruen.nodes.network.http.HashSum
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Port of `test/nodes/core/network/21-httprequest_spec.js` (Node-RED 5.0.8). Test names keep the original
 * wording; `.` and `:` are replaced (not allowed in JVM method names), e.g. `msg.url` → `msg_url`.
 * Skipped cases are listed in docs/superpowers/specs/nodes-network.md ("Skipped spec cases").
 */
class HttpRequestNodeTest {
    private fun HttpSpec.flow(attrs: String, n1: String = "n1") =
        """[{"id":"$n1","type":"http request","wires":[["n2"]],$attrs},{"id":"n2","type":"helper"}]"""

    private fun KgObject.headers() = this["headers"] as KgObject
    private fun KgObject.str(key: String) = (this[key] as KgString).value
    private fun KgObject.obj(key: String) = this[key] as KgObject

    // ---- request ---------------------------------------------------------------------------------------------

    @Test
    fun `request - should get plain text content`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/text")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.headers()["content-length"] shouldBe KgString("5")
        msg.headers().str("content-type") shouldStartWith "text/html"
        (msg["redirectList"] as KgArray).size shouldBe 0
    }

    /**
     * Like Node-RED 5.0.8 (got's `response.url`, conformance golden
     * `gaps/http-request/url-credentials-and-encoding`), credentials written into the URL appear in
     * `msg.responseUrl` and so reach downstream nodes; the node's auth credentials do not. Pinned on purpose.
     */
    @Test
    fun `responseUrl keeps user and password of the URL like Node-RED`() = httpSpec {
        val withUser = url("/text").replaceFirst("://", "://u:secret@")
        load(flow(""""method":"GET","ret":"txt","url":"$withUser#part""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg["responseUrl"] shouldBe KgString("$withUser#part")
    }

    @Test
    fun `request - should get JSON content`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/json-valid")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        assertTrue(msg["payload"].deepEquals(obj("""{"a":1}""")))
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.headers().str("content-type") shouldStartWith "application/json"
    }

    @Test
    fun `request - should send the payload as the body of a POST as application_json`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive("""{"payload":{"foo":"abcde"}}""")
        val msg = next()
        msg.obj("payload")["body"] shouldBe KgString("""{"foo":"abcde"}""")
        msg.obj("payload").obj("headers").str("content-type") shouldStartWith "application/json"
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.headers().str("content-type") shouldStartWith "application/json"
    }

    @Test
    fun `request - should send a payload of 0 as the body of a POST as text_plain`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive("""{"payload":0,"headers":{"content-type":"text/plain"}}""")
        val msg = next()
        msg.obj("payload")["body"] shouldBe KgString("0")
        msg.obj("payload").obj("headers")["content-length"] shouldBe KgString("1")
        msg.obj("payload").obj("headers").str("content-type") shouldStartWith "text/plain"
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should send an Object payload as the body of a POST`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive("""{"payload":{"foo":"abcde"},"headers":{"content-type":"text/plain"}}""")
        val msg = next()
        msg.obj("payload")["body"] shouldBe KgString("""{"foo":"abcde"}""")
        msg.obj("payload").obj("headers").str("content-type") shouldStartWith "text/plain"
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.headers().str("content-type") shouldStartWith "application/json"
    }

    @Test
    fun `request - should send a Buffer as the body of a POST`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive(
            obj("""{"headers":{"content-type":"text/plain"}}""").also {
                it["payload"] =
                    KgBuffer("hello".encodeToByteArray())
            }
        )
        val msg = next()
        msg.obj("payload")["body"] shouldBe KgString("hello")
        msg.obj("payload").obj("headers").str("content-type") shouldStartWith "text/plain"
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should send form-based request`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive(
            """{"payload":{"foo":"1 2 3","bar":""},"headers":{"content-type":"application/x-www-form-urlencoded"}}"""
        )
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.obj("payload")["body"] shouldBe KgString("foo=1%202%203&bar=")
        msg.obj("payload").obj("headers")["content-type"] shouldBe KgString("application/x-www-form-urlencoded")
    }

    @Test
    fun `request - should send PUT request`() = httpSpec {
        load(flow(""""method":"PUT","ret":"obj","url":"${url("/putInspect")}""""))
        receive("""{"payload":"foo","headers":{"content-type":"text/plain"}}""")
        val msg = next()
        msg.obj("payload")["body"] shouldBe KgString("foo")
        msg.obj("payload").obj("headers").str("content-type") shouldStartWith "text/plain"
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should send DELETE request`() = httpSpec {
        load(flow(""""method":"DELETE","ret":"obj","url":"${url("/deleteInspect")}""""))
        receive("""{"payload":{"foo":"abcde"}}""")
        val msg = next()
        assertTrue(msg["payload"].deepEquals(KgObject()))
        msg["statusCode"] shouldBe KgNumber(204.0)
    }

    @Test
    fun `request - should send HEAD request`() = httpSpec {
        load(flow(""""method":"use","ret":"txt","url":"${url("/headInspect")}""""))
        receive("""{"payload":"foo","method":"head"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("")
        msg["statusCode"] shouldBe KgNumber(204.0)
    }

    @Test
    fun `request - should send PATCH request`() = httpSpec {
        load(flow(""""method":"PATCH","ret":"obj","url":"${url("/patchInspect")}""""))
        receive("""{"payload":"foo","headers":{"content-type":"text/plain"}}""")
        val msg = next()
        msg.obj("payload")["body"] shouldBe KgString("foo")
        msg["statusCode"] shouldBe KgNumber(200.0)
        assertTrue(msg.headers().containsKey("etag"))
    }

    @Test
    fun `request - should send OPTIONS request`() = httpSpec {
        load(flow(""""method":"use","ret":"obj","url":"${url("/*")}""""))
        receive("""{"payload":"foo","method":"options"}""")
        next()["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should send TRACE request`() = httpSpec {
        load(flow(""""method":"use","ret":"obj","url":"${url("/traceInspect")}""""))
        receive("""{"payload":"foo","method":"trace","headers":{"content-type":"text/plain"}}""")
        next().obj("payload")["body"] shouldBe KgString("foo")
    }

    @Test
    fun `request - should get Buffer content`() = httpSpec {
        load(flow(""""method":"GET","ret":"bin","url":"${url("/text")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        assertTrue(msg["payload"] is KgBuffer)
        msg["statusCode"] shouldBe KgNumber(200.0)
        assertTrue(msg.headers().containsKey("content-type"))
    }

    @Test
    fun `request - should return plain text when JSON fails to parse`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/json-invalid")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("{a:1")
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.headers().str("content-type") shouldStartWith "application/json"
    }

    @Test
    fun `request - should return the status code`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/statusCode204")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("")
        msg["statusCode"] shouldBe KgNumber(204.0)
    }

    @Test
    fun `request - should use msg_url`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/text")}""""))
        receive("""{"payload":"foo","url":"/foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should output an error when URL is not provided`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"""""))
        receive("""{"payload":"foo"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
        calls().errors.single().message shouldBe "httpin.errors.no-url"
    }

    @Test
    fun `request - should allow the message to provide the url`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt""""))
        receive("""{"payload":"foo","url":"${url("/text")}"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg.headers()["content-length"] shouldBe KgString("5")
        msg.headers().str("content-type") shouldStartWith "text/html"
    }

    @Test
    fun `request - should allow the url to contain mustache placeholders`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/te{{placeholder}}")}""""))
        receive("""{"payload":"foo","placeholder":"xt"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should allow the url to be missing the http prefix`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/text").removePrefix("http://")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg.headers()["content-length"] shouldBe KgString("5")
    }

    @Test
    fun `request - should reject non http schemes - node config`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"ftp://foo""""))
        receive("""{"payload":"foo"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
        calls().warnings shouldBe listOf("httpin.errors.invalid-transport")
    }

    @Test
    fun `request - should reject non http schemes - msg_url`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt""""))
        receive("""{"payload":"foo","url":"ftp://foo"}""")
        settle(50)
        helper.helperNode("n2").messages.size shouldBe 0
    }

    @Test
    fun `request - should use msg_method`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/text")}""""))
        receive("""{"payload":"foo","method":"POST"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg["statusCode"] shouldBe KgNumber(200.0)
        calls().warnings.first() shouldBe "common.errors.nooverride"
    }

    @Test
    fun `request - should allow the message to provide the method`() = httpSpec {
        load(flow(""""method":"use","ret":"txt","url":"${url("/text")}""""))
        receive("""{"payload":"foo","method":"get"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg.headers()["content-length"] shouldBe KgString("5")
    }

    @Test
    fun `request - should receive msg_responseUrl`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/text")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg["responseUrl"] shouldBe KgString(url("/text"))
    }

    @Test
    fun `request - should receive msg_responseUrl when redirected`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/redirectToText")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["payload"] shouldBe KgString("hello")
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg["responseUrl"] shouldBe KgString(url("/text"))
    }

    @Test
    fun `request - should prevent following redirect when msg_followRedirects is false`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/redirectToText")}""""))
        receive("""{"payload":"foo","followRedirects":false}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(302.0)
        msg["responseUrl"] shouldBe KgString(url("/redirectToText"))
    }

    @Test
    fun `request - should output an error when request timeout occurred`() =
        httpSpec(settings = obj("""{"httpRequestTimeout":50}""")) {
            load(flow(""""method":"GET","ret":"obj","url":"${url("/timeout")}""""))
            receive("""{"payload":"foo"}""")
            val msg = next()
            assertTrue(Regex("TIMEDOUT").containsMatchIn(msg["statusCode"].toString()))
            calls().errors.map { it.message } shouldBe listOf("common.notification.errors.no-response")
        }

    @Test
    fun `request - should output an error when request timeout occurred when set via msg_requestTimeout`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/timeout")}""""))
        receive("""{"payload":"foo","requestTimeout":50}""")
        val msg = next()
        assertTrue(Regex("TIMEDOUT").containsMatchIn(msg["statusCode"].toString()))
        msg["payload"].toString().contains("TimeoutError: Timeout awaiting 'request' for 50ms") shouldBe true
        calls().errors.map { it.message } shouldBe listOf("common.notification.errors.no-response")
    }

    @Test
    fun `request - should show a warning if msg_requestTimeout is not a number`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/text")}""""))
        receive("""{"payload":"foo","requestTimeout":"foo"}""")
        next()["statusCode"] shouldBe KgNumber(200.0)
        calls().warnings shouldBe listOf("httpin.errors.timeout-isnan", "httpin.errors.json-error")
    }

    @Test
    fun `request - should show a warning if msg_requestTimeout is negative`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/text")}""""))
        receive("""{"payload":"foo","requestTimeout":-4}""")
        next()["statusCode"] shouldBe KgNumber(200.0)
        calls().warnings shouldBe listOf("httpin.errors.timeout-isnegative", "httpin.errors.json-error")
    }

    @Test
    fun `request - should show a warning if msg_requestTimeout is set to 0`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/text")}""""))
        receive("""{"payload":"foo","requestTimeout":0}""")
        next()["statusCode"] shouldBe KgNumber(200.0)
        calls().warnings shouldBe listOf("httpin.errors.timeout-isnegative", "httpin.errors.json-error")
    }

    @Test
    fun `request - should pass if response time is faster than timeout set via msg_requestTimeout`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/timeout50ms")}""""))
        receive("""{"payload":"foo","requestTimeout":1000}""")
        next()["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should append query params to url - obj`() = httpSpec {
        load(flow(""""method":"GET","paytoqs":true,"ret":"obj","url":"${url("/getQueryParams")}""""))
        receive("""{"payload":{"a":1,"b":2,"c":3}}""")
        val msg = next()
        assertTrue(
            msg["payload"].deepEquals(
                obj("""{"query":{"a":"1","b":"2","c":"3"},"url":"/getQueryParams?a=1&b=2&c=3"}""")
            )
        )
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `request - should send a msg for non-2xx response status - 400`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/returnError/400")}""""))
        receive("{}")
        val msg = next()
        assertTrue(msg["payload"].deepEquals(obj("""{"gotError":"400"}""")))
        msg["statusCode"] shouldBe KgNumber(400.0)
    }

    @Test
    fun `request - should send a msg for non-2xx response status - 404`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/returnError/404")}""""))
        receive("{}")
        val msg = next()
        assertTrue(msg["payload"].deepEquals(obj("""{"gotError":"404"}""")))
        msg["statusCode"] shouldBe KgNumber(404.0)
    }

    @Test
    fun `request - should send a msg for non-2xx response status - 500`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/returnError/500")}""""))
        receive("{}")
        val msg = next()
        assertTrue(msg["payload"].deepEquals(obj("""{"gotError":"500"}""")))
        msg["statusCode"] shouldBe KgNumber(500.0)
    }

    @Test
    fun `request - should encode the url to handle special characters`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj""""))
        receive(
            obj("{}").also {
                it["url"] = KgString(url("/getQueryParams") + "?a=b&c[0].Text=T24,0°|H80%|W%20S8,3m/s")
            }
        )
        val msg = next()
        // the spec server has no `qs` bracket parsing; the request target is what matters
        msg.obj("payload")["url"] shouldBe KgString("/getQueryParams?a=b&c[0].Text=T24,0%C2%B0|H80%25|W%20S8,3m/s")
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    // ---- HTTP header -------------------------------------------------------------------------------------------

    @Test
    fun `HTTP header - should receive cookie`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/setCookie")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg.obj("responseCookies").obj("data")["value"] shouldBe KgString("hello")
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    private fun cookieTest(msgJson: String, expected: Map<String, String>) = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/checkCookie")}""""))
        receive(msgJson)
        val msg = next()
        expected.forEach { (k, v) -> msg.obj("payload")[k] shouldBe KgString(v) }
        msg["statusCode"] shouldBe KgNumber(200.0)
    }

    @Test
    fun `HTTP header - should send cookie with string`() =
        cookieTest("""{"payload":"foo","cookies":{"data":"abc"}}""", mapOf("data" to "abc"))

    @Test
    fun `HTTP header - should send multiple cookies with string`() =
        cookieTest("""{"payload":"foo","cookies":{"data":"abc","foo":"bar"}}""", mapOf("data" to "abc", "foo" to "bar"))

    @Test
    fun `HTTP header - should send cookie with object data`() =
        cookieTest("""{"payload":"foo","cookies":{"data":{"value":"abc"}}}""", mapOf("data" to "abc"))

    @Test
    fun `HTTP header - should send multiple cookies with object data`() = cookieTest(
        """{"payload":"foo","cookies":{"data":{"value":"abc"},"foo":{"value":"bar"}}}""",
        mapOf("data" to "abc", "foo" to "bar")
    )

    @Test
    fun `HTTP header - should encode cookie value`() = cookieTest(
        """{"payload":"foo","cookies":{"data":";,/?:@ &=+$#"}}""",
        mapOf("data" to "%3B%2C%2F%3F%3A%40%20%26%3D%2B%24%23")
    )

    @Test
    fun `HTTP header - should encode cookie object`() = cookieTest(
        """{"payload":"foo","cookies":{"data":{"value":";,/?:@ &=+$#","encode":true}}}""",
        mapOf("data" to "%3B%2C%2F%3F%3A%40%20%26%3D%2B%24%23")
    )

    @Test
    fun `HTTP header - should not encode cookie when encode option is false`() = cookieTest(
        """{"payload":"foo","cookies":{"data":{"value":"!#$%&'()*+-./:<>?@[]^_`{|}~","encode":false}}}""",
        mapOf("data" to "!#$%&'()*+-./:<>?@[]^_`{|}~")
    )

    @Test
    fun `HTTP header - should send cookie by msg_headers`() = cookieTest(
        """{"payload":"foo","cookies":{"boo":"123"},"headers":{"cookie":"data=abc"}}""",
        mapOf("data" to "abc")
    )

    @Test
    fun `HTTP header - should send multiple cookies by msg_headers`() = cookieTest(
        """{"payload":"foo","cookies":{"boo":"123"},"headers":{"cookie":"data=abc; foo=bar;"}}""",
        mapOf("data" to "abc", "foo" to "bar")
    )

    @Test
    fun `HTTP header - should convert all HTTP headers into lower case`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive(
            """{"payload":"foo","headers":{"Content-Type":"text/plain","Content-Length":"3","If-Modified-Since":"Sun, 01 Jun 2000 00:00:00 GMT"}}"""
        )
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        val h = msg.obj("payload").obj("headers")
        h.str("content-type") shouldStartWith "text/plain"
        h["content-length"] shouldBe KgString("3")
        h["if-modified-since"] shouldBe KgString("Sun, 01 Jun 2000 00:00:00 GMT")
    }

    @Test
    fun `HTTP header - should keep HTTP header case as provided by the user`() = httpSpec {
        load(flow(""""method":"GET","ret":"obj","url":"${url("/rawHeaders")}""""))
        receive("""{"payload":"foo","headers":{"Content-Type":"text/plain","X-Test-HEAD":"foo"}}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        val h = msg.obj("payload").obj("headers")
        h.str("Content-Type") shouldStartWith "text/plain"
        h["X-Test-HEAD"] shouldBe KgString("foo")
    }

    @Test
    fun `HTTP header - should receive HTTP header`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/headersInspect")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.headers()["x-test-header"] shouldBe KgString("bar")
    }

    @Test
    fun `HTTP header - should ignore unmodified x-node-red-request-node header`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        val headers = obj("""{"content-type":"text/plain"}""")
        headers["x-node-red-request-node"] = KgString(HashSum.sum(headers))
        receive(obj("""{"payload":{"foo":"bar"}}""").also { it["headers"] = headers })
        val h = next().obj("payload").obj("headers")
        h.str("content-type") shouldStartWith "application/json"
        h["x-node-red-request-node"] shouldBe KgUndefined
    }

    @Test
    fun `HTTP header - should use modified msg_headers property`() = httpSpec {
        load(flow(""""method":"POST","ret":"obj","url":"${url("/postInspect")}""""))
        receive(
            """{"payload":{"foo":"bar"},"headers":{"content-type":"text/plain","x-node-red-request-node":"INVALID_SUM"}}"""
        )
        val h = next().obj("payload").obj("headers")
        h.str("content-type") shouldStartWith "text/plain"
        h["x-node-red-request-node"] shouldBe KgUndefined
    }

    @Test
    fun `HTTP header - should use ui headers`() = httpSpec {
        load(
            flow(
                """"method":"GET","ret":"obj","url":"${url("/rawHeaders")}","headers":[
                {"keyType":"Accept","keyValue":"","valueType":"application/json","valueValue":""},
                {"keyType":"Content-Type","keyValue":"","valueType":"application/json","valueValue":""},
                {"keyType":"msg","keyValue":"dynamicHeaderName","valueType":"msg","valueValue":"dynamicHeaderValue"},
                {"keyType":"other","keyValue":"static-header-name","valueType":"other","valueValue":"static-header-value"},
                {"keyType":"Location","keyValue":"","valueType":"other","valueValue":""}]"""
            )
        )
        receive(
            """{"payload":{"foo":"bar"},"dynamicHeaderName":"dyn-header-name","dynamicHeaderValue":"dyn-header-value",
            "headers":{"content-type":"text/plain","location":"london"}}"""
        )
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        val h = msg.obj("payload").obj("headers")
        h.str("Accept") shouldStartWith "application/json"
        h.str("Content-Type") shouldStartWith "application/json"
        h.str("dyn-header-name") shouldStartWith "dyn-header-value"
        h.str("static-header-name") shouldStartWith "static-header-value"
        h["location"] shouldBe KgUndefined
        h["Location"] shouldBe KgUndefined
    }

    // ---- protocol (tls-config / proxy are deferred, D12) ------------------------------------------------------

    @Test
    fun `protocol - should use msg_rejectUnauthorized - false is unsupported`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"https://localhost:1/text""""))
        receive("""{"payload":"foo","rejectUnauthorized":false}""")
        settle(100)
        calls().errors.single().message shouldBe "Error: unsupported: rejectUnauthorized=false"
        helper.helperNode("n2").messages.size shouldBe 0
    }

    @Test
    fun `protocol - should use tls-config - unsupported`() = httpSpec {
        load(
            """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"txt","url":"${url(
                "/text"
            )}","tls":"n3"},
            {"id":"n2","type":"helper"}]"""
        )
        receive("""{"payload":"foo"}""")
        settle(100)
        calls().errors.single().message shouldBe "Error: unsupported: tls-config"
    }

    @Test
    fun `protocol - should use http-proxy-config - unsupported`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/text")}","proxy":"n3""""))
        receive("""{"payload":"foo"}""")
        settle(100)
        calls().errors.single().message shouldBe "Error: unsupported: proxy"
    }

    // ---- authentication --------------------------------------------------------------------------------------

    @Test
    fun `authentication - should authenticate on server - basic`() = httpSpec {
        load(
            flow(""""method":"GET","ret":"obj","url":"${url("/authenticate")}""""),
            """{"n1":{"user":"userfoo","password":"passwordfoo"}}"""
        )
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.obj("payload")["user"] shouldBe KgString("userfoo")
        msg.obj("payload")["pass"] shouldBe KgString("passwordfoo")
    }

    @Test
    fun `authentication - should authenticate on server - basic (email user)`() = httpSpec {
        load(
            flow(""""method":"GET","ret":"obj","url":"${url("/authenticate")}""""),
            """{"n1":{"user":"foo@example.com","password":"passwordfoo"}}"""
        )
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg.obj("payload")["user"] shouldBe KgString("foo@example.com")
        msg.obj("payload")["pass"] shouldBe KgString("passwordfoo")
    }

    @Test
    fun `authentication - should authenticate on server - bearer`() = httpSpec {
        load(
            flow(""""method":"GET","ret":"obj","authType":"bearer","url":"${url("/authenticate")}""""),
            """{"n1":{"password":"passwordfoo"}}"""
        )
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["statusCode"] shouldBe KgNumber(200.0)
        msg.obj("payload")["token"] shouldBe KgString("passwordfoo")
    }

    private fun digestTest(path: String) = httpSpec {
        load(
            flow(""""method":"GET","ret":"obj","authType":"digest","url":"${url(path)}""""),
            """{"n1":{"user":"xxxuser","password":"digest-test-password"}}"""
        )
        receive("""{"payload":"foo"}""")
        next()["statusCode"] shouldBe KgNumber(201.0)
    }

    @Test
    fun `authentication - should authenticate on server - digest MD5`() = digestTest("/authenticate-digest-md5")

    @Test
    fun `authentication - should authenticate on server - digest MD5 sess`() =
        digestTest("/authenticate-digest-md5-sess")

    @Test
    fun `authentication - should authenticate on server - digest MD5 qop`() = digestTest("/authenticate-digest-md5-qop")

    @Test
    fun `authentication - should authenticate on server - digest SHA-256`() = digestTest("/authenticate-digest-sha-256")

    @Test
    fun `authentication - should authenticate on server - digest SHA-512-256`() =
        digestTest("/authenticate-digest-sha-512-256")

    // ---- file-upload -----------------------------------------------------------------------------------------

    @Test
    fun `file-upload - should upload a file`() = httpSpec {
        load(
            flow(
                """"method":"POST","ret":"obj","url":"${url("/file-upload")}","headers":[
                {"keyType":"Content-Type","keyValue":"","valueType":"multipart/form-data","valueValue":""}]"""
            )
        )
        val file = obj("""{"options":{"filename":"file.txt"}}""").also {
            it["value"] =
                KgBuffer("Hello World".encodeToByteArray())
        }
        receive(
            obj("{}").also {
                it["payload"] = KgObject().also { p ->
                    p["file"] = file
                    p["other"] = KgNumber(123.0)
                }
            }
        )
        val payload = next().obj("payload")
        assertTrue(payload["body"].deepEquals(obj("""{"other":"123"}""")))
        val files = payload["files"] as KgArray
        files.size shouldBe 1
        val f = files[0] as KgObject
        f["fieldname"] shouldBe KgString("file")
        f["originalname"] shouldBe KgString("file.txt")
        assertTrue(
            f["buffer"].deepEquals(obj("""{"type":"Buffer","data":[72,101,108,108,111,32,87,111,114,108,100]}"""))
        )
    }

    // ---- redirect-cookie -------------------------------------------------------------------------------------

    private fun redirectFlow(spec: HttpSpec, path: String) =
        """[{"id":"n1","type":"http request","wires":[["n2"]],"method":"GET","ret":"obj","url":"${spec.url(path)}"},
        {"id":"n2","type":"helper"}]"""

    private fun HttpSpec.local(path: String) = "localhost:${server.port}$path"
    private fun HttpSpec.ip(path: String) = "127.0.0.1:${server.port}$path"
    private fun KgObject.redirect(i: Int) = (this["redirectList"] as KgArray)[i] as KgObject

    @Test
    fun `redirect-cookie - should send cookies to the same domain when redirected(no cookies)`() = httpSpec {
        load(redirectFlow(this, "/redirectToSameDomain"))
        receive("{}")
        val msg = next()
        server.receivedCookies[local("/redirectToSameDomain")] shouldBe emptyMap()
        server.receivedCookies[local("/redirectReturn")] shouldBe mapOf("redirectToSameDomainCookie" to "same1")
        val r = msg.redirect(0)
        r["location"] shouldBe KgString(url("/redirectReturn"))
        r.obj("cookies").obj("redirectToSameDomainCookie")["Path"] shouldBe KgString("/")
        r.obj("cookies").obj("redirectToSameDomainCookie")["value"] shouldBe KgString("same1")
    }

    @Test
    fun `redirect-cookie - should not send cookies to the different domain when redirected(no cookies)`() = httpSpec {
        load(redirectFlow(this, "/redirectToDifferentDomain"))
        receive("{}")
        val msg = next()
        server.receivedCookies[ip("/redirectReturn")] shouldBe emptyMap()
        val r = msg.redirect(0)
        r["location"] shouldBe KgString(server.differentUrl("/redirectReturn"))
        r.obj("cookies").obj("redirectToDifferentDomain")["Path"] shouldBe KgString("/")
        r.obj("cookies").obj("redirectToDifferentDomain")["value"] shouldBe KgString("different1")
    }

    @Test
    fun `redirect-cookie - should send cookies to the same domain when redirected(msg_cookies)`() = httpSpec {
        load(redirectFlow(this, "/redirectToSameDomain"))
        receive("""{"cookies":{"requestCookie":"request1"}}""")
        val msg = next()
        server.receivedCookies[local("/redirectToSameDomain")] shouldBe mapOf("requestCookie" to "request1")
        server.receivedCookies[local("/redirectReturn")] shouldBe
            mapOf("requestCookie" to "request1", "redirectToSameDomainCookie" to "same1")
        msg.redirect(0)["location"] shouldBe KgString(url("/redirectReturn"))
    }

    @Test
    fun `redirect-cookie - should not send cookies to the different domain when redirected(msg_cookies)`() = httpSpec {
        load(redirectFlow(this, "/redirectToDifferentDomain"))
        receive("""{"cookies":{"requestCookie":"request1"}}""")
        val msg = next()
        server.receivedCookies[local("/redirectToDifferentDomain")] shouldBe mapOf("requestCookie" to "request1")
        server.receivedCookies[ip("/redirectReturn")] shouldBe emptyMap()
        msg.redirect(0).obj("cookies").obj("redirectToDifferentDomain")["value"] shouldBe KgString("different1")
    }

    @Test
    fun `redirect-cookie - should send cookies to the same domain when redirected(msg_headers_cookie)`() = httpSpec {
        load(redirectFlow(this, "/redirectToSameDomain"))
        receive("""{"headers":{"cookie":"requestCookie=request1"}}""")
        val msg = next()
        server.receivedCookies[local("/redirectToSameDomain")] shouldBe mapOf("requestCookie" to "request1")
        server.receivedCookies[local("/redirectReturn")] shouldBe
            mapOf("requestCookie" to "request1", "redirectToSameDomainCookie" to "same1")
        msg.redirect(0).obj("cookies").obj("redirectToSameDomainCookie")["value"] shouldBe KgString("same1")
    }

    @Test
    fun `redirect-cookie - should not send cookies to the different domain when redirected(msg_headers_cookie)`() =
        httpSpec {
            load(redirectFlow(this, "/redirectToDifferentDomain"))
            receive("""{"headers":{"cookie":"requestCookie=request1"}}""")
            val msg = next()
            server.receivedCookies[local("/redirectToDifferentDomain")] shouldBe mapOf("requestCookie" to "request1")
            server.receivedCookies[ip("/redirectReturn")] shouldBe emptyMap()
            msg.redirect(0)["location"] shouldBe KgString(server.differentUrl("/redirectReturn"))
        }

    @Test
    fun `redirect-cookie - should return all redirect information when redirected multiple times`() = httpSpec {
        load(redirectFlow(this, "/redirectMultipleTimes"))
        receive("""{"headers":{"cookie":"requestCookie=request1"}}""")
        val msg = next()
        val r1 = msg.redirect(0)
        r1["location"] shouldBe KgString(url("/redirectToDifferentDomain"))
        r1.obj("cookies").obj("redirectMultipleTimes")["Path"] shouldBe KgString("/")
        r1.obj("cookies").obj("redirectMultipleTimes")["value"] shouldBe KgString("multiple1")
        val r2 = msg.redirect(1)
        r2["location"] shouldBe KgString(server.differentUrl("/redirectReturn"))
        r2.obj("cookies").obj("redirectToDifferentDomain")["value"] shouldBe KgString("different1")
    }

    // ---- should parse broken headers ---------------------------------------------------------------------------

    /** OkHttp (JVM/Android) always parses leniently; Node.js has no `insecureHTTPParser`. */
    @Test
    fun `should parse broken headers - should accept broken headers`() = httpSpec {
        val broken = TestHttpServer.start {
            TestResponse(raw = "HTTP/1.0 200\nContent-Type: text/plain\n\nHelloWorld".encodeToByteArray())
        }
        try {
            load(
                flow(
                    """"method":"GET","ret":"obj","url":"http://localhost:${broken.port}/","insecureHTTPParser":true"""
                )
            )
            receive("""{"payload":"foo"}""")
            if (Platform.strictResponseParser) {
                settle(100)
                calls().errors.single().message shouldBe "Error: unsupported: insecureHTTPParser"
            } else {
                next()["payload"] shouldBe KgString("HelloWorld")
            }
        } finally {
            broken.close()
        }
    }

    @Test
    fun `should parse broken headers - should reject broken headers`() = httpSpec {
        // OkHttp (JVM/Android) always parses this response leniently; only Node.js can reject it
        if (!Platform.strictResponseParser) return@httpSpec
        val broken = TestHttpServer.start {
            TestResponse(raw = "HTTP/1.0 200\nContent-Type: text/plain\n\nHelloWorld".encodeToByteArray())
        }
        try {
            load(flow(""""method":"GET","ret":"obj","url":"http://localhost:${broken.port}/""""))
            receive("""{"payload":"foo"}""")
            assertTrue(Regex("RequestError: Parse Error").containsMatchIn((next()["payload"] as KgString).value))
        } finally {
            broken.close()
        }
    }

    // ---- Knotengruen additions ----------------------------------------------

    /** OkHttp and Node's fetch() cannot send GET/HEAD bodies (got's `allowGetBody`). */
    @Test
    fun `GET with a body is unsupported`() = httpSpec {
        load(flow(""""method":"GET","paytoqs":"body","ret":"txt","url":"${url("/text")}""""))
        receive("""{"payload":{"a":1}}""")
        settle(100)
        calls().errors.single().message shouldBe "Error: unsupported: request body with GET (paytoqs: body)"
        helper.helperNode("n2").messages.size shouldBe 0
    }

    /** Node's global agent has no socket limit; OkHttp's default Dispatcher queues the 6th request to one host. */
    @Test
    fun `concurrency - should not queue concurrent requests to one host`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/gate")}""""))
        repeat(SpecServer.GATE_SIZE) { receive("""{"payload":"$it"}""") }
        val statuses = List(SpecServer.GATE_SIZE) { next()["statusCode"] }
        statuses shouldBe List(SpecServer.GATE_SIZE) { KgNumber(200.0) }
    }

    /** Reference: got decodes the Latin-1 `Location` as UTF-8; header values stay in Latin-1 form. */
    @Test
    fun `redirect - should follow a non-ASCII location`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/umlaut")}""""))
        receive("""{"payload":"foo"}""")
        val msg = next()
        msg["responseUrl"] shouldBe KgString(url("/caf%C3%A9"))
        msg.redirect(0)["location"] shouldBe KgString("/caf\u00c3\u00a9")
        msg["statusCode"] shouldBe KgNumber(404.0)
    }

    @Test
    fun `redirect - should present response header values as Latin-1 text`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/umlaut")}""""))
        receive("""{"payload":"foo","followRedirects":false}""")
        val msg = next()
        msg.headers()["x-utf"] shouldBe KgString("caf\u00c3\u00a9")
        msg.headers()["location"] shouldBe KgString("/caf\u00c3\u00a9")
    }

    @Test
    fun `authentication - should authenticate on server - digest after redirect`() = digestTest("/redirectToDigest")

    /** Reference: Node rejects characters outside `\t`, 0x20-0x7E, 0x80-0xFF in header values (`ERR_INVALID_CHAR`). */
    @Test
    fun `HTTP header - should reject invalid characters in header values`() = httpSpec {
        load(flow(""""method":"GET","ret":"txt","url":"${url("/text")}""""))
        receive("""{"payload":"","headers":{"X-Name":"\u0100x"}}""")
        val msg = next()
        msg["statusCode"] shouldBe KgString("ERR_INVALID_CHAR")
        msg["payload"] shouldBe
            KgString("RequestError: Invalid character in header content [\"X-Name\"] : ${url("/text")}")
        calls().errors.single().message shouldBe "RequestError: Invalid character in header content [\"X-Name\"]"
    }
}
