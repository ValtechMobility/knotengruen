package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.nodes.network.http.JsUri
import kotlinx.coroutines.delay

/**
 * Kotlin port of `tools/corpus/http-test-server.js` (the server the `requires: http-test-server` conformance cases
 * were recorded against). Byte-identical responses: same JSON key order, no `Date` header, `Connection: close`.
 */
object CorpusHttpServer {
    private val echoHeaders =
        listOf("content-type", "authorization", "accept", "x-custom", "x-msg-header", "cookie", "content-length")

    private val cookies = listOf(
        "valid=1; Expires=Wed, 21 Oct 2099 07:28:00 GMT; Path=/",
        "expired=2; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/",
        "rfc850=3; Expires=Sunday, 06-Nov-94 08:49:37 GMT; Path=/",
        "maxage0=4; Max-Age=0; Path=/",
        "session=5; Path=/",
        "future850=6; Expires=Friday, 31-Dec-99 23:59:59 GMT; Path=/",
        "maxage=7; Max-Age=3600; Path=/"
    )

    /** `/slow` answers after this delay (request timeouts). */
    private const val SLOW_MS = 500L

    suspend fun start(): TestHttpServer = TestHttpServer.start { req ->
        if (req.path == "/slow") delay(SLOW_MS)
        handle(req)
    }

    private fun send(status: Int, type: String, body: ByteArray, extra: List<Pair<String, String>> = emptyList()) =
        TestResponse(
            status,
            listOf("Content-Type" to type, "Content-Length" to body.size.toString(), "Connection" to "close") + extra,
            body
        )

    private fun send(status: Int, type: String, body: String, extra: List<Pair<String, String>> = emptyList()) =
        send(status, type, body.encodeToByteArray(), extra)

    /** `Object.fromEntries(new URLSearchParams(query))`. */
    private fun searchParams(query: String?): KgObject = KgObject().also { o ->
        query?.split('&')?.filter { it.isNotEmpty() }?.forEach { p ->
            fun dec(s: String) = runCatching { JsUri.decodeURIComponent(s.replace('+', ' ')) }.getOrDefault(s)
            o[dec(p.substringBefore('='))] = KgString(dec(p.substringAfter('=', "")))
        }
    }

    /** The multipart body parsed like the JS server: name, filename, content type and body (hex) per part. */
    private fun multipart(req: TestRequest): KgObject {
        val ct = req.header("content-type") ?: ""
        val parts = KgArray()
        Regex("boundary=(?:\"([^\"]+)\"|([^;]+))").find(ct)?.let { m ->
            val boundary = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val body = req.body.map { (it.toInt() and BYTE_MASK).toChar() }.joinToString("")
            for (seg in body.split("--$boundary").drop(1)) {
                if (seg.startsWith("--")) break
                val s = seg.removePrefix("\r\n").removeSuffix("\r\n")
                val i = s.indexOf("\r\n\r\n")
                if (i < 0) continue
                val h = s.substring(0, i).split("\r\n").associate { line ->
                    line.substringBefore(':').lowercase() to line.substringAfter(':').trim()
                }
                val cd = h["content-disposition"] ?: ""
                fun attr(name: String) = Regex("(?:^|;)\\s*$name=\"([^\"]*)\"").find(cd)?.groupValues?.get(1)
                parts.items += KgObject().also { o ->
                    o["name"] = attr("name")?.let(::KgString) ?: KgNull
                    o["filename"] = attr("filename")?.let(::KgString) ?: KgNull
                    o["contentType"] = h["content-type"]?.let(::KgString) ?: KgNull
                    val hex = s.substring(i + 4).map { c -> (c.code and BYTE_MASK).toString(16).padStart(2, '0') }
                    o["body"] = KgString(hex.joinToString(""))
                }
            }
        }
        return KgObject().also {
            it["contentType"] = KgString(ct.substringBefore(';'))
            it["parts"] = parts
        }
    }

    private const val BYTE_MASK = 0xFF

    fun handle(req: TestRequest): TestResponse {
        val auth = req.header("authorization") ?: ""
        val p = req.path
        if (p == "/echo") {
            val headers = KgObject()
            for (h in echoHeaders) {
                val values = req.rawHeaders.filter { it.first.lowercase() == h }.map { it.second }
                if (values.isNotEmpty()) headers[h] = KgString(values.joinToString(if (h == "cookie") "; " else ", "))
            }
            val body = KgObject().also {
                it["method"] = KgString(req.method)
                it["path"] = KgString(p)
                it["query"] = searchParams(req.query)
                it["contentType"] = req.header("content-type")?.let(::KgString) ?: KgNull
                it["body"] = KgString(req.bodyText)
                it["headers"] = headers
            }
            return send(200, "application/json", KgJson.stringify(body))
        }
        if (p == "/multipart") return send(200, "application/json", KgJson.stringify(multipart(req)))
        // the delay is added by start() (handle is also used by the https server, which has no /slow case)
        if (p == "/slow") return send(200, "text/plain", "slow")
        if (p == "/cookies") {
            return send(302, "text/plain", "moved", listOf("Location" to "/echo") + cookies.map { "Set-Cookie" to it })
        }
        if (p == "/text") return send(200, "text/plain; charset=utf-8", "hello world")
        if (p == "/json") return send(200, "application/json", """{"a":1,"b":[true,null,"x"]}""")
        if (p == "/bin") return send(200, "application/octet-stream", byteArrayOf(0, 1, 2, -1))
        Regex("^/status/(\\d{3})$").find(p)?.let { m ->
            return send(m.groupValues[1].toInt(), "text/plain", "status " + m.groupValues[1])
        }
        if (p == "/redirect") return send(302, "text/plain", "moved", listOf("Location" to "/text"))
        if (p == "/cookie") return send(200, "text/plain", "ok", listOf("Set-Cookie" to "session=abc; Path=/"))
        if (p == "/basic") {
            return if (auth == "Basic dTpw") {
                send(200, "text/plain", "basic ok")
            } else {
                send(401, "text/plain", "unauthorised", listOf("WWW-Authenticate" to "Basic realm=\"test\""))
            }
        }
        if (p == "/bearer") {
            return if (auth ==
                "Bearer tok123"
            ) {
                send(200, "text/plain", "bearer ok")
            } else {
                send(401, "text/plain", "unauthorised")
            }
        }
        if (p == "/digest") {
            return if (Regex("^Digest .*username=\"u\"").containsMatchIn(auth)) {
                send(200, "text/plain", "digest ok")
            } else {
                send(
                    401,
                    "text/plain",
                    "unauthorised",
                    listOf(
                        "WWW-Authenticate" to "Digest realm=\"test\", qop=\"auth\", nonce=\"abc123\", opaque=\"xyz\""
                    )
                )
            }
        }
        return send(404, "text/plain", "not found")
    }
}
