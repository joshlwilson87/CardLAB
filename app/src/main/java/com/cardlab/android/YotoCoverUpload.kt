package com.cardlab.android

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal class YotoCoverUpload(private val token: suspend () -> String) {
    private val client = OkHttpClient.Builder().followRedirects(false)
        .followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(90, TimeUnit.SECONDS).build()

    suspend fun upload(file: File, mime: String): String {
        require(file.isFile && file.length() in 1..(10L * 1024 * 1024))
        require(mime in setOf("image/jpeg", "image/png"))
        val url = "https://api.yotoplay.com/media/coverImage/user/me/upload".toHttpUrl()
            .newBuilder().addQueryParameter("autoconvert", "true")
            .addQueryParameter("coverType", "myo").build()
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer ${token()}")
            .post(file.asRequestBody(mime.toMediaType())).build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Cover upload failed"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            requireYotoSuccess(it.code)
                            val source = requireNotNull(it.body).source()
                            check(!source.request(1024L * 1024 + 1))
                            val media = JSONObject(source.readUtf8()).getJSONObject("coverImage")
                                .getString("mediaUrl").toHttpUrl()
                            require(media.scheme == "https" && media.username.isEmpty() && media.password.isEmpty())
                            media.toString()
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(if (e is YotoHttpFailure) e else IOException("Cover upload response invalid or unsuccessful"))
                    }
                }
            })
        }
    }
}

internal suspend fun uploadSelectedCover(context: android.content.Context, reference: String,
                                        token: suspend () -> String): String =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val uri = android.net.Uri.parse(reference)
        if (!AudioPicker.hasReadGrant(context, uri)) throw MissingAudioGrant()
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "yoto-cover-").toFile()
        try {
            val image = directory.resolve("image")
            // A selected audio document can also supply its embedded cover.
            val mime = context.contentResolver.getType(uri).orEmpty()
            if (mime.startsWith("audio/")) {
                val retriever = android.media.MediaMetadataRetriever()
                val bytes = try {
                    retriever.setDataSource(context, uri)
                    requireNotNull(retriever.embeddedPicture) { "The selected recording has no embedded artwork." }
                } finally { retriever.release() }
                require(bytes.size in 1..(5 * 1024 * 1024))
                image.writeBytes(bytes)
            } else {
            requireNotNull(context.contentResolver.openInputStream(uri)).use {
                copyBounded(it, image, 10L * 1024 * 1024, null) { _, _ -> }
            }
            }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(image.absolutePath, bounds)
            require(bounds.outWidth in 1..8_000 && bounds.outHeight in 1..8_000 &&
                bounds.outWidth.toLong() * bounds.outHeight <= 25_000_000)
            YotoCoverUpload(token).upload(image, requireNotNull(bounds.outMimeType))
        } finally {
            directory.deleteRecursively()
        }
    }
