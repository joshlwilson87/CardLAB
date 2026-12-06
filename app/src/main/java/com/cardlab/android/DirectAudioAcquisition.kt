package com.cardlab.android

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Approval of a recording is not proof of permission to download it.
 * The caller must supply a policy for sources it has independently authorised.
 */
fun interface AudioDownloadPolicy {
    fun permits(url: HttpUrl): Boolean
}

class DirectAudioAcquisition(
    private val policy: AudioDownloadPolicy,
    private val maxBytes: Long = 512L * 1024 * 1024,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.MINUTES)
        .build()
) : AudioAcquisitionProvider {
    private fun allowed(url: HttpUrl): Boolean =
        url.isHttps && url.username.isEmpty() && url.password.isEmpty() && policy.permits(url)

    override fun supports(source: AudioCandidate): Boolean =
        source.origin == AudioOrigin.AUTHORIZED_DOWNLOAD &&
            source.reference.toHttpUrlOrNull()?.let(::allowed) == true

    override suspend fun acquire(source: AudioCandidate, destination: File, progress: (Long, Long?) -> Unit) {
        require(supports(source)) { "Audio source is not authorised." }
        var current = requireNotNull(source.reference.toHttpUrlOrNull())
        repeat(6) {
            val url = current
            check(allowed(url)) { "Audio redirect is not authorised." }
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
            val redirect = http.readAudioResponse(request) { response ->
                if (response.code in listOf(301, 302, 303, 307, 308)) {
                    response.header("Location")?.let(url::resolve) ?: error("Invalid audio redirect.")
                } else {
                    if (response.code in listOf(401, 403, 404, 410)) throw RecordingUnavailable()
                    check(response.code == 200) { "Audio download failed (HTTP ${response.code})." }
                    val body = requireNotNull(response.body)
                    val mime = body.contentType()
                    check(mime == null || mime.type == "audio" ||
                        (mime.type == "application" && mime.subtype in listOf("octet-stream", "ogg", "mp4"))) {
                        "Download is not an audio file."
                    }
                    body.byteStream().use { stream ->
                        copyBoundedTransfer(stream, destination, maxBytes,
                            body.contentLength().takeIf { it >= 0 }, progress)
                    }
                    null
                }
            }
            if (redirect == null) return
            current = redirect
        }
        error("Too many audio redirects.")
    }
}

internal class RecordingUnavailable : java.io.IOException("The selected recording is unavailable")
internal class RecordingDownloadFailed : java.io.IOException("The selected recording could not be downloaded")

internal fun recordingDownloadAllowed(provenance: RecordingProvenance?, url: HttpUrl): Boolean =
    publicDownloadUrl(url) && when (provenance?.source) {
        "Wikimedia Commons" -> url.host == "upload.wikimedia.org"
        "Internet Archive" -> url.host == "archive.org" || url.host.endsWith(".archive.org")
        else -> true
    }
