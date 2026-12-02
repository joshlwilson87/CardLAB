package com.cardlab.android

import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Token supplier must enforce the original account on every invocation. */
internal class YotoAudioTransport(
    private val token: suspend () -> String,
    private val mimeFor: suspend (File) -> String
) {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.MINUTES).build()
    private val base = "https://api.yotoplay.com/".toHttpUrl()

    private suspend fun execute(request: Request): Pair<Int, String> =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(IOException("Yoto network request failed"))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            val source = it.body?.source()
                            val body = if (source == null) "" else {
                                check(!source.request(4L * 1024 * 1024 + 1)) { "Response too large" }
                                source.readUtf8()
                            }
                            it.code to body
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(IOException("Yoto response could not be read"))
                    }
                }
            })
        }

    private suspend fun get(url: HttpUrl): Pair<Int, String> {
        check(url.scheme == "https" && url.host == base.host)
        return execute(Request.Builder().url(url)
            .header("Authorization", "Bearer ${token()}")
            .header("Accept", "application/json").build())
    }

    suspend fun upload(file: File, progress: (Long, Long?) -> Unit): CloudAudioReceipt {
        require(file.isFile && file.length() > 0)
        val mime = mimeFor(file)
        require(mime.startsWith("audio/"))
        val checksum = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            android.util.Base64.encodeToString(digest.digest(),
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        }
        val (status, body) = get(base.newBuilder().addPathSegments("media/transcode/audio/uploadUrl")
            .addQueryParameter("sha256", checksum).build())
        check(status in 200..299) { "Upload allocation failed (HTTP $status)" }
        val allocation = JSONObject(body).getJSONObject("upload")
        val id = allocation.getString("uploadId")
        require(id.isNotBlank())
        check(allocation.has("uploadUrl"))
        if (allocation.isNull("uploadUrl")) {
            progress(file.length(), file.length())
            return CloudAudioReceipt(id)
        }
        val url = allocation.getString("uploadUrl").toHttpUrl()
        require(url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty())
        val total = file.length()
        val payload = object : RequestBody() {
            override fun contentType() = mime.toMediaType()
            override fun contentLength() = total
            override fun writeTo(sink: BufferedSink) {
                file.inputStream().use { input ->
                    val buffer = ByteArray(65536)
                    var sent = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        sink.write(buffer, 0, count)
                        sent += count
                        progress(sent, total)
                    }
                    check(sent == total)
                }
            }
        }
        val (code, _) = execute(Request.Builder().url(url).put(payload).build())
        check(code in 200..299) { "Audio upload failed (HTTP $code)" }
        return CloudAudioReceipt(id)
    }

    suspend fun awaitReady(receipt: CloudAudioReceipt): CloudAudioReceipt {
        val url = base.newBuilder().addPathSegments("media/upload")
            .addPathSegment(receipt.reference).addPathSegment("transcoded")
            .addQueryParameter("loudnorm", "false").build()
        repeat(120) {
            val (status, body) = get(url)
            if (status in 200..299) {
                val transcode = JSONObject(body).optJSONObject("transcode")
                if (transcode != null && transcode.optString("transcodedSha256").isNotBlank()
                    && !transcode.isNull("transcodedSha256")) {
                    return YotoTranscodedAudio.fromResponse(transcode).receipt()
                }
            } else {
                check(status == 404 || status == 429 || status in 500..599) {
                    "Transcoding status failed (HTTP $status)"
                }
            }
            delay(5000)
        }
        error("Transcoding timed out; retry to resume monitoring.")
    }
}
