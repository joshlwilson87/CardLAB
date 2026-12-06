package com.cardlab.android

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

internal const val PREVIEW_BYTES = 768 * 1024

internal fun readPreviewBytes(input: InputStream, limit: Int = PREVIEW_BYTES): ByteArray {
    require(limit in 1..PREVIEW_BYTES)
    val buffer = ByteArray(limit)
    var size = 0
    while (size < limit) {
        val read = input.read(buffer, size, limit - size)
        if (read <= 0) break
        size += read
    }
    if (size == 0) throw IOException("Empty preview")
    return buffer.copyOf(size)
}

/** A bounded prefix, never a full-file fallback. Android may reject containers whose headers are at the end. */
internal class RemoteRecordingPreview(
    private val http: OkHttpClient = publicDownloadClient().newBuilder()
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
) {
    suspend fun fetch(original: HttpUrl, provenance: RecordingProvenance? = null): ByteArray {
        var current = original
        repeat(6) {
            val url = current
            require(recordingDownloadAllowed(provenance, url))
            val request = Request.Builder().url(url).header("Range", "bytes=0-${PREVIEW_BYTES - 1}")
                .header("Accept-Encoding", "identity").build()
            val outcome = http.readAudioResponse(request) { response ->
                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    val redirect = response.header("Location")?.let(url::resolve) ?: throw IOException("Invalid preview redirect")
                    redirect to null
                } else {
                    if (response.code != 200 && response.code != 206) throw IOException("Preview is unavailable")
                    if (response.code == 206 && response.header("Content-Range")?.startsWith("bytes 0-") != true)
                        throw IOException("Preview did not start at the beginning of the audio")
                    val body = requireNotNull(response.body)
                    val type = body.contentType()
                    require(type == null || type.type == "audio" || type.type == "application" &&
                        type.subtype in setOf("octet-stream", "ogg", "mp4"))
                    null to body.byteStream().use(::readPrefix)
                }
            }
            outcome.second?.let { return it }
            current = requireNotNull(outcome.first)
        }
        throw IOException("Too many preview redirects")
    }

    private fun readPrefix(input: InputStream) = readPreviewBytes(input)
}
