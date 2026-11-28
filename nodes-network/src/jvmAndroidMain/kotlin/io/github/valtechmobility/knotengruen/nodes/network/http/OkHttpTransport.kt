package io.github.valtechmobility.knotengruen.nodes.network.http

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The http request transport on OkHttp 4.x (4.9.3–4.12.x; Android/JVM): `base.newBuilder()` +
 * [httpRequestSemantics].
 *
 * Requests are built as Ktor's OkHttp engine built them (header merging, body rules), so the wire
 * format did not change when Ktor was removed; see [toOkHttpRequest]. No `User-Agent` is added: the
 * host client's interceptors or OkHttp (`okhttp/<version>`) decide.
 * Calls are enqueued on the derived client's own dispatcher (the [HttpRequestLimits] caps) and cancelled when the
 * calling coroutine is cancelled (the node's request timeout); the response body is read on the dispatcher thread,
 * so the caps cover the whole exchange including the body.
 */
internal class OkHttpTransport(base: OkHttpClient, limits: HttpRequestLimits) : BuiltInTransport {
    private val client: OkHttpClient =
        base.newBuilder().httpRequestSemantics(base.dispatcher.executorService, limits).build()

    override suspend fun exchange(request: HttpTransportRequest): HttpTransportResponse {
        val call = try {
            client.newCall(toOkHttpRequest(request))
        } catch (e: IllegalArgumentException) { // invalid URL or header name/value
            throw failure(e, request.url)
        }
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() } // also unblocks a body read in onResponse
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resumeWithException(failure(e, request.url))
                    }

                    // The body is read here, on the dispatcher thread: the call holds its HttpRequestLimits slot
                    // until the whole response is read (D27/047). Nothing may escape to OkHttp (it would rethrow
                    // on the host's executor thread), so every failure resumes the caller.
                    @Suppress("TooGenericExceptionCaught") // see above
                    override fun onResponse(call: Call, response: Response) {
                        val result = try {
                            response.use { readResponse(it) }
                        } catch (e: Throwable) {
                            continuation.resumeWithException(failure(e, request.url))
                            return
                        }
                        continuation.resume(result)
                    }
                }
            )
        }
    }

    /**
     * Header names in OkHttp's order (`Headers.names()`: case-insensitively sorted, as Ktor's engine exposed them;
     * the node lower-cases them), each with its values in received order; the body as received (read to the end, no
     * length check).
     */
    private fun readResponse(response: Response): HttpTransportResponse {
        val headers = mutableListOf<Pair<String, String>>()
        response.headers.names().forEach { name ->
            response.headers.values(name).forEach { headers += name to it }
        }
        val body = response.body?.source()?.readByteArray() ?: ByteArray(0)
        return HttpTransportResponse(response.code, headers, body)
    }

    /** The exception of a failed [exchange]: Node's error code and message ([platformErrorInfo]). */
    private fun failure(e: Throwable, url: String): HttpTransportException {
        val parsed = HttpUrl.parseOrNull(url) ?: return HttpTransportException(null, e.message ?: e.toString(), e)
        return platformErrorInfo(e, parsed).asTransportException()
    }

    internal companion object {
        /**
         * The OkHttp request Ktor 3.6's OkHttp engine built for the node's request (`convertToOkHttpRequest`), kept
         * so removing Ktor changed nothing on the wire (except the `User-Agent`):
         * - the headers of [ktorMergedHeaders] (no `User-Agent: ktor-client`: OkHttp's default or the
         *   host client's interceptors apply);
         * - GET/HEAD never carry a body; other methods without one get an empty body (dropped again by `NoEmptyBody`).
         */
        fun toOkHttpRequest(request: HttpTransportRequest): Request {
            val builder = Request.Builder().url(request.url)
            ktorMergedHeaders(request).forEach { (name, value) -> builder.addHeader(name, value) }
            val body = if (request.method == "GET" || request.method == "HEAD") {
                null
            } else {
                (request.body ?: ByteArray(0)).toRequestBody(null)
            }
            return builder.method(request.method, body).build()
        }
    }
}
