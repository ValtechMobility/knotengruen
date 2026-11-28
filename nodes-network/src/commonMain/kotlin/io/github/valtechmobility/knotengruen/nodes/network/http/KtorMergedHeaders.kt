package io.github.valtechmobility.knotengruen.nodes.network.http

/**
 * The request headers as Ktor 3.6 sent them (`mergeHeaders`, `forEachHeader`), kept by both transports so removing Ktor
 * (Android/JVM and Node.js) changed nothing on the wire:
 * - header names grouped case-insensitively in first-seen order (first spelling kept); several values are joined with
 *   `,` (`; ` for `Cookie`), date headers stay separate entries;
 * - then `Content-Type` (the last user value) and `Content-Length` (the body size, only with a body);
 * - Ktor's header name check and its engine-controlled headers (`Transfer-Encoding`, `Upgrade`) fail the request
 *   (IllegalArgumentException, reported like other client errors).
 */
internal fun ktorMergedHeaders(request: HttpTransportRequest): List<Pair<String, String>> {
    val grouped = LinkedHashMap<String, Pair<String, MutableList<String>>>()
    var contentType: String? = null
    for ((name, value) in request.headers) {
        when {
            name.equals(CONTENT_LENGTH, ignoreCase = true) -> Unit

            name.equals(CONTENT_TYPE, ignoreCase = true) -> contentType = value

            else -> {
                checkHeaderName(name)
                grouped.getOrPut(name.lowercase()) { name to mutableListOf() }.second += value
            }
        }
    }
    val unsafe = grouped.values.map { it.first }.filter { it in UNSAFE_HEADERS }
    require(unsafe.isEmpty()) { "Header(s) $unsafe are controlled by the engine and cannot be set explicitly" }
    val out = mutableListOf<Pair<String, String>>()
    for ((name, values) in grouped.values) {
        if (name in DATE_HEADERS) {
            values.forEach { out += name to it }
        } else {
            out += name to values.joinToString(if (name == "Cookie") "; " else ",")
        }
    }
    contentType?.let { out += CONTENT_TYPE to it }
    // Ktor omitted the length only for `NoContent` (no body), never for a byte array body
    request.body?.let { out += CONTENT_LENGTH to it.size.toString() }
    return out
}

/** Ktor's `HttpHeaders.checkHeaderName`: control chars, space and RFC 7230 delimiters. */
private fun checkHeaderName(name: String) {
    name.forEachIndexed { index, ch ->
        require(ch > ' ' && ch !in ILLEGAL_NAME_CHARS) {
            "Header name '$name' contains illegal character '${name[index]}' (code ${ch.code and BYTE_MASK})"
        }
    }
}

private const val CONTENT_LENGTH = "Content-Length"
private const val CONTENT_TYPE = "Content-Type"
private const val ILLEGAL_NAME_CHARS = "\"(),/:;<=>?@[\\]{}"
private const val BYTE_MASK = 0xFF
private val UNSAFE_HEADERS = setOf("Transfer-Encoding", "Upgrade")
private val DATE_HEADERS = setOf("Date", "Expires", "Last-Modified", "If-Modified-Since", "If-Unmodified-Since")
