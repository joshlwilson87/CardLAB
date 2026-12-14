package com.cardlab.android

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/** MusicBrainz public metadata and curated URL relationships. No media requests. */
internal object MusicBrainzVideoLinks {
    private val base = "https://musicbrainz.org/ws/2/".toHttpUrl()
    private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val mutex = Mutex()
    private data class Entry(val result: PublicVideoLookup, val expires: Long)
    private val cache = LinkedHashMap<VideoTrackKey, Entry>(64, 0.75f, true)
    private var nextRequest = now()
    private var blockedUntil = now()
    private fun now() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())

    suspend fun find(track: ImportedTrack, retry: Boolean): PublicVideoLookup = mutex.withLock {
        val key = track.videoKey()
        cache[key]?.takeIf { now() < it.expires && (!retry || it.result.matchedLink != null) }
            ?.let { return@withLock it.result }
        val result = try {
            if (now() < blockedUntil) return@withLock PublicVideoLookup(failed = true)
            val isrc = key.isrc
            val exact = isrc?.let {
                lookup(base.newBuilder().addPathSegment("isrc").addPathSegment(it)
                    .addEncodedQueryParameter("inc", "url-rels+artist-credits").addQueryParameter("fmt", "json").build())
            }
            val exactResult = exact?.let { videoLinksForRecordings(track, recordings(it), byIsrc = true) }
            if (exactResult != null && exactResult.suggestions.isNotEmpty()) exactResult
            else search(track)
        } catch (_: IOException) {
            blockedUntil = maxOf(blockedUntil, now() + 15_000)
            PublicVideoLookup(failed = true)
        } catch (_: org.json.JSONException) {
            PublicVideoLookup(failed = true)
        }
        cache[key] = Entry(result, now() + if (result.failed) 60_000 else 3_600_000)
        if (cache.size > 256) cache.remove(cache.keys.first())
        result
    }

    private suspend fun search(track: ImportedTrack): PublicVideoLookup {
        val artist = track.artists.firstOrNull { it.isNotBlank() } ?: return PublicVideoLookup()
        fun quoted(value: String) = "\"" + value.take(160).replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val query = "recording:" + quoted(stripPresentationLabels(track.title)) + " AND artist:" + quoted(artist)
        val matches = lookup(base.newBuilder().addPathSegment("recording").addQueryParameter("query", query)
            .addQueryParameter("limit", "6").addQueryParameter("fmt", "json").build()) ?: return PublicVideoLookup()
        val ranked = recordings(matches).mapNotNull { recording ->
            val score = musicBrainzConfidence(track, recording, byIsrc = false)
            val id = recording.optString("id")
            if (score <= 0 || !id.matches(Regex("[0-9a-fA-F-]{36}"))) null else recording to score
        }.sortedByDescending { it.second }
        val candidates = ranked.distinctBy { it.first.optString("id") }
        val details = mutableListOf<JSONObject>()
        for ((recording, _) in candidates.take(3)) {
            lookup(base.newBuilder().addPathSegment("recording").addPathSegment(recording.optString("id"))
                .addEncodedQueryParameter("inc", "url-rels+artist-credits").addQueryParameter("fmt", "json").build())
                ?.let(details::add)
        }
        val ambiguous = candidates.count { it.second >= 90 } > 1 || candidates.size > details.size
        return videoLinksForRecordings(track, details, byIsrc = false, allowAutomatic = !ambiguous)
    }

    private suspend fun lookup(url: HttpUrl): JSONObject? {
        if (now() < blockedUntil) throw IOException("MusicBrainz rate limited")
        delay((nextRequest - now()).coerceAtLeast(0))
        nextRequest = now() + 1_100
        val request = Request.Builder().url(url)
            .header("User-Agent", "CardLAB/${BuildConfig.VERSION_NAME} (https://github.com/joshlwilson87/CardLAB)")
            .build()
        val reply = suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            val content = if (it.isSuccessful) {
                                val source = it.body?.source() ?: throw IOException("Empty MusicBrainz response")
                                if (source.request(256_001)) throw IOException("Large MusicBrainz response")
                                JSONObject(source.readUtf8())
                            } else null
                            Triple(it.code, it.header("Retry-After"), content)
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }
        if (reply.first == 404) return null
        if (reply.first in setOf(429, 503)) blockedUntil = now() + (reply.second?.toLongOrNull() ?: 60)
            .coerceIn(60, 3600) * 1000
        return reply.third ?: throw IOException("MusicBrainz lookup failed")
    }
}

private fun recordings(data: JSONObject): List<JSONObject> {
    val array = data.optJSONArray("recordings") ?: return emptyList()
    return (0 until minOf(array.length(), 25)).mapNotNull(array::optJSONObject)
}

private fun recordingArtists(recording: JSONObject): List<String> {
    val credits = recording.optJSONArray("artist-credit") ?: return emptyList()
    return (0 until minOf(credits.length(), 20)).mapNotNull { index ->
        credits.optJSONObject(index)?.let { it.optString("name").ifBlank { it.optJSONObject("artist")?.optString("name").orEmpty() } }
            ?.takeIf(String::isNotBlank)
    }
}

internal fun musicBrainzConfidence(track: ImportedTrack, recording: JSONObject, byIsrc: Boolean): Int {
    val title = recording.optString("title")
    if (title.isBlank()) return 0
    val titleVersion = AudioMatcher.tags(track.title)
    val catalogueVersion = AudioMatcher.tags("$title (${recording.optString("disambiguation")})")
    if (AudioMatcher.songTitle(track.title) != AudioMatcher.songTitle(title)) return 0
    val artistKeys = recordingArtists(recording).map(AudioMatcher::normalized).toSet()
    val primary = track.artists.firstOrNull()?.let(AudioMatcher::normalized)
    val rightArtist = primary != null && primary in artistKeys
    if (!byIsrc && !rightArtist) return 0
    if (byIsrc && primary != null && artistKeys.isNotEmpty() && !rightArtist) return 0
    val length = recording.optLong("length", -1)
    val delta = track.durationMs?.takeIf { length >= 0 }?.let { abs(it - length) }
    val inferredVersion = titleVersion + if (track.explicit == true && "explicit" in catalogueVersion) setOf("explicit") else emptySet()
    val mismatchedRating = (track.explicit == true && "clean" in catalogueVersion) ||
        (track.explicit == false && "explicit" in catalogueVersion)
    if (inferredVersion != catalogueVersion || mismatchedRating || (delta != null && delta > 5_000))
        return if (byIsrc) 0 else 50
    if (!byIsrc && track.explicit == true && "explicit" !in catalogueVersion) return 65
    return when {
        byIsrc -> 100
        delta != null && rightArtist -> 95
        else -> 65
    }
}

internal fun videoLinksForRecordings(track: ImportedTrack, recordings: List<JSONObject>, byIsrc: Boolean, allowAutomatic: Boolean = true): PublicVideoLookup {
    data class Link(val suggestion: PublicVideoSuggestion, val confidence: Int, val preference: Int, val music: Boolean)
    val links = buildList {
        for (recording in recordings) {
            val confidence = musicBrainzConfidence(track, recording, byIsrc)
            if (confidence == 0) continue
            val relations = recording.optJSONArray("relations") ?: continue
            for (index in 0 until minOf(relations.length(), 100)) {
                val relation = relations.optJSONObject(index) ?: continue
                val type = relation.optString("type")
                if (type !in setOf("video", "streaming", "free streaming")) continue
                val raw = relation.optJSONObject("url")?.optString("resource") ?: continue
                val canonical = canonicalYoutubeVideo(raw) ?: continue
                val music = raw.toHttpUrlOrNull()?.host == "music.youtube.com"
                val description = recording.optString("disambiguation")
                val preference = when {
                    description.contains("official music video", ignoreCase = true) -> 3
                    type == "video" -> 2
                    music -> 1
                    else -> 0
                }
                add(Link(PublicVideoSuggestion(canonical, recording.optString("title").take(250),
                    recordingArtists(recording).joinToString(", ").take(200)), confidence, preference, music))
            }
        }
    }.sortedWith(compareByDescending<Link> { it.confidence }.thenByDescending { it.preference })
        .distinctBy { it.suggestion.url }
    val strong = links.filter { it.confidence >= 90 }
    val watch = strong.filterNot { it.music }
    val match = watch.ifEmpty { strong }.singleOrNull()
    return if (match != null && allowAutomatic) PublicVideoLookup(listOf(match.suggestion), reliable = true)
    else PublicVideoLookup(links.take(5).map { it.suggestion })
}

internal fun uniqueMusicBrainzVideo(track: ImportedTrack, data: JSONObject): String? =
    videoLinksForRecordings(track, recordings(data), byIsrc = true).matchedLink
