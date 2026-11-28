package io.github.valtechmobility.knotengruen.nodes.network

import io.github.valtechmobility.knotengruen.core.model.KgArray
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNumber
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.nodes.network.http.DigestAuth
import io.github.valtechmobility.knotengruen.nodes.network.http.HashSum
import io.github.valtechmobility.knotengruen.nodes.network.http.JsUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64

/**
 * Kotlin stand-in for the express app of `21-httprequest_spec.js`: same routes and the response details the spec
 * asserts (express' `text/html; charset=utf-8` for `res.send(string)`, `ETag`, cookies, `req.headers` lower-cased).
 */
class SpecServer private constructor(val server: TestHttpServer) {
    /** `receivedCookies[host + url]` of the redirect-cookie tests. */
    val receivedCookies = mutableMapOf<String, Map<String, String>>()

    /** Concurrent `/gate` requests: answered with 200 once [GATE_SIZE] are open at the same time. */
    private val gateLock = Mutex()
    private var gateOpen = 0
    private val gateFull = CompletableDeferred<Unit>()

    val port: Int get() = server.port
    fun url(path: String) = "http://localhost:$port$path"
    fun differentUrl(path: String) = "http://127.0.0.1:$port$path"

    suspend fun close() = server.close()

    companion object {
        const val GATE_SIZE = 8
        private const val GATE_WAIT_MS = 3_000L

        suspend fun start(): SpecServer {
            var self: SpecServer? = null
            val server = TestHttpServer.start { req -> self!!.handle(req) }
            return SpecServer(server).also { self = it }
        }

        fun send(body: String, status: Int = 200, extra: List<Pair<String, String>> = emptyList()) = TestResponse(
            status,
            listOf("X-Powered-By" to "Express") + extra + listOf(
                "Content-Type" to "text/html; charset=utf-8",
                "ETag" to etag(body)
            ),
            body.encodeToByteArray()
        )

        fun json(value: KgValue, status: Int = 200, extra: List<Pair<String, String>> = emptyList()): TestResponse {
            val body = KgJson.stringify(value)
            return TestResponse(
                status,
                listOf("X-Powered-By" to "Express") + extra + listOf(
                    "Content-Type" to "application/json; charset=utf-8",
                    "ETag" to etag(body)
                ),
                body.encodeToByteArray()
            )
        }

        private fun etag(body: String) =
            "W/\"${body.encodeToByteArray().size.toString(16)}-${HashSum.sum(KgString(body))}\""

        fun headersObject(req: TestRequest): KgObject = KgObject().also { o ->
            req.rawHeaders.forEach { (n, v) -> if (!o.containsKey(n.lowercase())) o[n.lowercase()] = KgString(v) }
        }
    }

    private fun redirect(to: String, cookie: String) = TestResponse(
        302,
        listOf(
            "X-Powered-By" to "Express",
            "Set-Cookie" to "$cookie; Path=/",
            "Location" to to,
            "Content-Type" to "text/plain; charset=utf-8"
        ),
        "Found. Redirecting to $to".encodeToByteArray()
    )

    private fun inspect(req: TestRequest): TestResponse = json(
        KgObject().also {
            it["body"] = KgString(if (req.body.isEmpty()) "[object Object]" else req.bodyText)
            it["headers"] = headersObject(req)
        }
    )

    private fun queryObject(query: String?): KgObject = KgObject().also { o ->
        query?.split('&')?.filter { it.isNotEmpty() }?.forEach { p ->
            val k = p.substringBefore('=')
            val v = p.substringAfter('=', "")
            o[JsUri.decodeURIComponent(k)] = KgString(JsUri.decodeURIComponent(v))
        }
    }

    private suspend fun handle(req: TestRequest): TestResponse {
        val key = (req.header("host") ?: "") + req.target
        return when {
            req.method == "POST" && req.path == "/file-upload" -> fileUpload(req)

            req.method == "OPTIONS" -> TestResponse(200, listOf("X-Powered-By" to "Express"))

            req.method == "POST" && req.path == "/postInspect" -> inspect(req)

            req.method == "PUT" && req.path == "/putInspect" -> inspect(req)

            req.method == "PATCH" && req.path == "/patchInspect" -> inspect(req)

            req.method == "TRACE" && req.path == "/traceInspect" -> inspect(req)

            req.method == "DELETE" && req.path == "/deleteInspect" -> TestResponse(204)

            req.method == "HEAD" && req.path == "/headInspect" -> TestResponse(204)

            req.method != "GET" -> send("Cannot ${req.method} ${req.path}", 404)

            req.path == "/statusCode204" -> TestResponse(204)

            req.path == "/text" -> send("hello")

            req.path == "/redirectToText" -> TestResponse(302, listOf("Location" to url("/text")))

            // Knotengruen additions
            req.path == "/gate" -> gate()

            req.path == "/umlaut" -> TestResponse(302, listOf("Location" to "/caf\u00e9", "X-Utf" to "caf\u00e9"))

            req.path == "/redirectToDigest" ->
                TestResponse(302, listOf("Location" to "/authenticate-digest-sha-256"))

            req.path == "/json-valid" -> json(KgJson.parse("""{"a":1}"""))

            req.path == "/json-invalid" -> TestResponse(
                200,
                listOf("Content-Type" to "application/json; charset=utf-8"),
                "{a:1".encodeToByteArray()
            )

            req.path == "/headersInspect" -> send("a", extra = listOf("x-test-header" to "bar"))

            req.path == "/timeout" -> send("hello").let {
                TestResponse(it.status, it.headers, it.body, delayMs = 10_000)
            }

            req.path == "/timeout50ms" -> send("hello").let {
                TestResponse(it.status, it.headers, it.body, delayMs = 50)
            }

            req.path == "/checkCookie" -> json(
                KgObject().also { o ->
                    req.cookies.forEach { (k, v) -> o[k] = KgString(v) }
                }
            )

            req.path == "/setCookie" -> send("", extra = listOf("Set-Cookie" to "data=hello; Path=/"))

            req.path == "/authenticate" -> authenticate(req)

            req.path == "/authenticate-digest-md5" -> digest(req, "MD5", false, null)

            req.path == "/authenticate-digest-md5-sess" -> digest(req, "MD5", true, "auth")

            req.path == "/authenticate-digest-md5-qop" -> digest(req, "MD5", false, "auth")

            req.path == "/authenticate-digest-sha-256" -> digest(req, "SHA-256", false, "auth")

            req.path == "/authenticate-digest-sha-512-256" -> digest(req, "SHA-512-256", false, "auth")

            req.path == "/redirectToSameDomain" -> {
                receivedCookies[key] = req.cookies
                redirect(url("/redirectReturn"), "redirectToSameDomainCookie=same1")
            }

            req.path == "/redirectToDifferentDomain" -> {
                receivedCookies[key] = req.cookies
                redirect(differentUrl("/redirectReturn"), "redirectToDifferentDomain=different1")
            }

            req.path == "/redirectMultipleTimes" -> {
                receivedCookies[key] = req.cookies
                redirect(url("/redirectToDifferentDomain"), "redirectMultipleTimes=multiple1")
            }

            req.path == "/redirectReturn" -> {
                receivedCookies[key] = req.cookies
                TestResponse(200, listOf("Set-Cookie" to "redirectReturn=return1; Path=/"))
            }

            req.path == "/getQueryParams" -> json(
                KgObject().also {
                    it["query"] = queryObject(req.query)
                    it["url"] = KgString(req.target)
                }
            )

            req.path.startsWith("/returnError/") -> {
                val code = req.path.removePrefix("/returnError/")
                json(KgObject().also { it["gotError"] = KgString(code) }, code.toInt())
            }

            req.path == "/rawHeaders" -> json(
                KgObject().also { o ->
                    o["headers"] =
                        KgObject().also { h -> req.rawHeaders.forEach { (n, v) -> h[n] = KgString(v) } }
                }
            )

            else -> send("Cannot GET ${req.path}", 404)
        }
    }

    private suspend fun gate(): TestResponse {
        gateLock.withLock {
            gateOpen++
            if (gateOpen >= GATE_SIZE) gateFull.complete(Unit)
        }
        val full = withTimeoutOrNull(GATE_WAIT_MS) { gateFull.await() } != null
        return if (full) send("open") else send("only ${gateLock.withLock { gateOpen }} concurrent requests", 503)
    }

    private fun authenticate(req: TestRequest): TestResponse {
        val auth = req.header("authorization") ?: ""
        return when {
            auth.startsWith("Basic") -> {
                val decoded = base64Decode(auth.substringAfter(' ')).decodeToString()
                json(
                    KgObject().also {
                        it["name"] = KgString(decoded.substringBefore(':'))
                        it["pass"] = KgString(decoded.substringAfter(':'))
                        it["user"] = KgString(decoded.substringBefore(':'))
                    }
                )
            }

            auth.startsWith("Bearer") -> json(KgObject().also { it["token"] = KgString(auth.substring(7)) })

            else -> TestResponse(200, listOf("Content-Type" to "application/json; charset=utf-8"))
        }
    }

    /** `handleDigestResponse` of the spec. */
    private fun digest(req: TestRequest, algorithm: String, sess: Boolean, qop: String?): TestResponse {
        val realm = "node-red"
        val nonce = "123456"
        val nc = "00000001"
        val algorithmValue = if (sess) "$algorithm-sess" else algorithm
        val authHeader = req.header("authorization")
            ?: return TestResponse(
                401,
                listOf(
                    "WWW-Authenticate" to
                        "Digest ${qop?.let {
                            "qop=\"$it\", "
                        } ?: ""}realm=\"$realm\", nonce=\"$nonce\", algorithm=\"$algorithmValue\""
                )
            )
        val fields = Regex("([a-z0-9_-]+)=(?:\"([^\"]+)\"|([a-z0-9_-]+))", RegexOption.IGNORE_CASE).findAll(authHeader)
            .associate { m -> m.groupValues[1] to (m.groups[2]?.value ?: m.groupValues[3]) }
        if (qop != null && fields["qop"] != qop) return TestResponse(401)
        if (fields["username"] == null || fields["response"] == null || fields["realm"] != realm ||
            fields["nonce"] != nonce || fields["algorithm"] != algorithmValue
        ) {
            return TestResponse(401)
        }
        val cnonce = fields["cnonce"] ?: ""
        var ha1 = DigestAuth.digest(algorithm, "${fields["username"]}:$realm:digest-test-password")
        if (sess) ha1 = DigestAuth.digest(algorithm, "$ha1:$nonce:$cnonce")
        val ha2 = DigestAuth.digest(algorithm, "${req.method}:${req.path}")
        val expected = if (qop != null) {
            DigestAuth.digest(algorithm, "$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
        } else {
            DigestAuth.digest(algorithm, "$ha1:$nonce:$ha2")
        }
        return if (expected.equals(fields["response"], ignoreCase = true)) TestResponse(201) else TestResponse(401)
    }

    /** multer `.any()` + `res.json({body, files})`. */
    private fun fileUpload(req: TestRequest): TestResponse {
        val boundary = req.header("content-type")?.substringAfter("boundary=", "") ?: ""
        val body = KgObject()
        val files = KgArray()
        val text = req.body.decodeToString() // test payloads are ASCII
        text.split("--$boundary").drop(1).filter { !it.startsWith("--") }.forEach { part ->
            val head = part.substringBefore("\r\n\r\n").trim()
            val content = part.substringAfter("\r\n\r\n").removeSuffix("\r\n")
            val name = Regex("name=\"([^\"]*)\"").find(head)?.groupValues?.get(1) ?: return@forEach
            val filename = Regex("filename=\"([^\"]*)\"").find(head)?.groupValues?.get(1)
            if (filename == null) {
                body[name] = KgString(content)
            } else {
                files.items += KgObject().also { f ->
                    f["fieldname"] = KgString(name)
                    f["originalname"] = KgString(filename)
                    f["mimetype"] = KgString(Regex("Content-Type: (.*)").find(head)?.groupValues?.get(1)?.trim() ?: "")
                    f["buffer"] = KgObject().also { b ->
                        b["type"] = KgString("Buffer")
                        b["data"] =
                            KgArray(
                                content.encodeToByteArray().mapTo(mutableListOf()) {
                                    KgNumber((it.toInt() and 0xff).toDouble())
                                }
                            )
                    }
                    f["size"] = KgNumber(content.encodeToByteArray().size.toDouble())
                }
            }
        }
        return json(
            KgObject().also {
                it["body"] = body
                it["files"] = files
            }
        )
    }
}

/** Decodes a Basic auth token like Node's `Buffer.from(s, "base64")` for well-formed input (padding optional). */
internal fun base64Decode(s: String): ByteArray =
    Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(s.trim())
