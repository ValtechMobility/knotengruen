package io.github.valtechmobility.knotengruen.nodes.network.http

import io.github.valtechmobility.knotengruen.core.model.KgBuffer
import io.github.valtechmobility.knotengruen.core.model.KgJson
import io.github.valtechmobility.knotengruen.core.model.KgNull
import io.github.valtechmobility.knotengruen.core.model.KgObject
import io.github.valtechmobility.knotengruen.core.model.KgString
import io.github.valtechmobility.knotengruen.core.model.KgUndefined
import io.github.valtechmobility.knotengruen.core.model.KgValue
import io.github.valtechmobility.knotengruen.core.model.toJsString
import kotlin.random.Random

/**
 * `multipart/form-data` body as built by the `form-data` npm module (4.0.x) for the http request node:
 * string/Buffer fields as is, `{value, options:{filename, contentType}}` objects as file parts, anything else JSON.
 */
internal class MultipartForm(
    val boundary: String = "--------------------------" +
        buildString { repeat(BOUNDARY_DIGITS) { append(Random.nextInt(DECIMAL_RADIX)) } },
) {
    private val out = mutableListOf<ByteArray>()

    val contentType: String get() = "multipart/form-data; boundary=$boundary"

    fun append(name: String, value: KgValue, options: KgValue = KgUndefined) {
        val filename = (options as? KgObject)?.get("filename")?.takeIf {
            it != KgUndefined && it != KgNull
        }?.toJsString()
            ?.substringAfterLast('/')?.substringAfterLast('\\')
        val explicitType = (options as? KgObject)?.get("contentType")?.takeIf { it is KgString }?.toJsString()
        val type =
            explicitType ?: filename?.let { mimeType(it) }
                ?: if (value is KgBuffer) "application/octet-stream" else null
        val header = StringBuilder()
        header.append("--").append(boundary).append("\r\n")
        header.append("Content-Disposition: form-data; name=\"").append(name).append('"')
        if (filename != null) header.append("; filename=\"").append(filename).append('"')
        header.append("\r\n")
        if (type != null) header.append("Content-Type: ").append(type).append("\r\n")
        header.append("\r\n")
        out += header.toString().encodeToByteArray()
        out += when (value) {
            is KgBuffer -> value.bytes
            else -> value.toJsString().encodeToByteArray()
        }
        out += "\r\n".encodeToByteArray()
    }

    fun bytes(): ByteArray {
        val end = "--$boundary--\r\n".encodeToByteArray()
        val all = out + listOf(end)
        val result = ByteArray(all.sumOf { it.size })
        var p = 0
        all.forEach {
            it.copyInto(result, p)
            p += it.size
        }
        return result
    }

    companion object {
        /** Builds the form from `msg.payload` like 21-httprequest.js. */
        fun of(payload: KgValue): MultipartForm {
            val form = MultipartForm()
            if (payload !is KgObject) return form
            for ((opt, v) in payload.entries()) {
                if (v == KgUndefined || v == KgNull) continue
                when {
                    v is KgString || v is KgBuffer -> form.append(opt, v)
                    v is KgObject && v.containsKey("value") -> form.append(opt, v["value"], v["options"])
                    else -> form.append(opt, KgString(KgJson.stringify(v)))
                }
            }
            return form
        }

        private val types = mapOf(
            "txt" to "text/plain", "text" to "text/plain", "html" to "text/html", "htm" to "text/html",
            "css" to "text/css", "csv" to "text/csv", "js" to "application/javascript", "json" to "application/json",
            "xml" to "application/xml", "pdf" to "application/pdf", "zip" to "application/zip",
            "gz" to "application/gzip", "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg",
            "gif" to "image/gif", "svg" to "image/svg+xml", "webp" to "image/webp", "bmp" to "image/bmp",
            "ico" to "image/vnd.microsoft.icon", "mp3" to "audio/mpeg", "wav" to "audio/wav", "mp4" to "video/mp4",
            "bin" to "application/octet-stream"
        )

        /** `mime-types.lookup(filename)` for common extensions. */
        fun mimeType(filename: String): String? =
            filename.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }?.let { types[it] }
    }
}

private const val BOUNDARY_DIGITS = 24
private const val DECIMAL_RADIX = 10
