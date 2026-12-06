package com.cardlab.android

import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class RecordingPreviewTest {
    @Test fun previewUsesBoundedPrefixEvenIfRangeIsIgnored() = runBlocking {
        val payload = ByteArray(PREVIEW_BYTES + 100_000) { 42 }
        assertEquals(PREVIEW_BYTES, readPreviewBytes(ByteArrayInputStream(payload)).size)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("bytes=0-${PREVIEW_BYTES - 1}", request.header("Range"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(payload.toResponseBody("audio/mpeg".toMediaType())).build()
        }.build()
        assertEquals(PREVIEW_BYTES, RemoteRecordingPreview(client).fetch("https://example.com/file.mp3".toHttpUrl()).size)
    }

    @Test fun cancellationCancelsTheHttpCall() = runBlocking {
        val entered = CountDownLatch(1)
        val stop = CountDownLatch(1)
        val active = AtomicReference<Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            active.set(chain.call())
            entered.countDown()
            stop.await(5, TimeUnit.SECONDS)
            throw java.io.IOException("Test stopped")
        }.build()
        val job = launch(Dispatchers.Default) { RemoteRecordingPreview(client).fetch("https://example.com/file.mp3".toHttpUrl()) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(active.get().isCanceled())
        } finally {
            stop.countDown()
        }
    }
}
