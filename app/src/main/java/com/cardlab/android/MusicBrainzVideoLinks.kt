package com.cardlab.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Public recording metadata only. Never used to acquire audio. */
internal object MusicBrainzVideoLinks {
    private val base = "https://musicbrainz.org/ws/2/isrc/".toHttpUrl()
    private val client = OkHttpClient.Builder()
        .callTimeout(6, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    private val mutex = Mutex()
    private data class RecordingKey(val isrc: String, val title: String, val duration: Long?)
    private data class Entry(val link: String?, val expires: Long)
    private val cache = LinkedHashMap<RecordingKey, Entry>(64, 0.75f, true)
    private var lastRequest: Long? = null

    private fun elapsedMillis(): Long = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

    suspend fun find(track: ImportedTrack): String? {
        val isrc = AudioMatcher.comparableIsrc(track.isrc) ?: return null
        val key = RecordingKey(isrc, AudioMatcher.normalized(track.title), track.durationMs)
        return mutex.withLock {
            val now = elapsedMillis()
            cache[key]?.takeIf { now < it.expires }?.let { return@withLock it.link }
            lastRequest?.let { delay((1_100 - (now - it)).coerceAtLeast(0)) }
            lastRequest = elapsedMillis()
            val url = base.newBuilder().addPathSegment(isrc)
                .addQueryParameter("inc", "url-rels").addQueryParameter("fmt", "json").build()
            val request = Request.Builder().url(url)
                .header("User-Agent", "CardLAB/${BuildConfig.VERSION_NAME} (https://github.com/joshlwilson87/CardLAB)")
                .build()
            val response = withContext(Dispatchers.IO) { read(request) }
            val link = response?.let { uniqueMusicBrainzVideo(track, it) }
            cache[key] = Entry(link, elapsedMillis() + if (response == null) 60_000 else 3_600_000)
            if (cache.size > 256) cache.remove(cache.keys.first())
            link
        }
    }

    private fun read(request: Request): JSONObject? {
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val source = response.body?.source() ?: return null
                if (source.request(256_001)) return null
                JSONObject(source.readUtf8())
            }
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }
}

/** Check the title and duration where available, then offer one distinct public video link. */
internal fun uniqueMusicBrainzVideo(track: ImportedTrack, data: JSONObject): String? {
    val recordings = data.optJSONArray("recordings") ?: return null
    val title = AudioMatcher.normalized(track.title)
    if (title.isEmpty()) return null
    val videoLinks = mutableSetOf<String>()
    val musicLinks = mutableSetOf<String>()
    for (index in 0 until recordings.length()) {
        val recording = recordings.optJSONObject(index) ?: continue
        if (AudioMatcher.normalized(recording.optString("title")) != title) continue
        val duration = recording.optLong("length", -1)
        if (track.durationMs != null && duration >= 0 && abs(track.durationMs - duration) > 5_000) continue
        val relations = recording.optJSONArray("relations") ?: continue
        for (relationIndex in 0 until relations.length()) {
            val relation = relations.optJSONObject(relationIndex) ?: continue
            if (relation.optString("type") !in setOf("video", "streaming", "free streaming")) continue
            val raw = relation.optJSONObject("url")?.optString("resource") ?: continue
            val link = canonicalYoutubeVideo(raw) ?: continue
            if (raw.toHttpUrlOrNull()?.host == "music.youtube.com") musicLinks.add(link)
            else videoLinks.add(link)
        }
    }
    return videoLinks.ifEmpty { musicLinks }.singleOrNull()
}
