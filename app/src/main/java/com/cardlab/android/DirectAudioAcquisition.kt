package com.cardlab.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
        withContext(Dispatchers.IO) {
            var url = requireNotNull(source.reference.toHttpUrlOrNull())
            repeat(6) {
                check(allowed(url)) { "Audio redirect is not authorised." }
                val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
                http.newCall(request).execute().use { response ->
                    if (response.code in listOf(301, 302, 303, 307, 308)) {
                        url = response.header("Location")?.let { url.resolve(it) }
                            ?: error("Invalid audio redirect.")
                    } else {
                        check(response.code == 200) { "Audio download failed (HTTP ${response.code})." }
                        val body = requireNotNull(response.body)
                        val mime = body.contentType()
                        check(mime == null || mime.type == "audio" ||
                            (mime.type == "application" && mime.subtype in listOf("octet-stream", "ogg", "mp4"))) {
                            "Download is not an audio file."
                        }
                        body.byteStream().use { stream ->
                            copyBounded(stream, destination, maxBytes,
                                body.contentLength().takeIf { it >= 0 }, progress)
                        }
                        return@withContext
                    }
                }
            }
            error("Too many audio redirects.")
        }
    }
}
