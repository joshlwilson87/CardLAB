package com.cardlab.android

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

internal object YouTubeVideoLinks {
    private val base = "https://www.googleapis.com/youtube/v3/".toHttpUrl()
    private val client = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private val mutex = Mutex()
    private val cache = LinkedHashMap<VideoTrackKey, Pair<Long, PublicVideoLookup>>(64, .75f, true)
    private var blockedUntil = 0L
    private var cachedKey: String? = null
    private var blockedStatus = VideoLookupStatus.UNAVAILABLE
    private fun store(context: Context) = SessionStore(context, "youtube_api_key")
    fun hasKey(context: Context) = load(context) != null
    private fun load(context: Context) = runCatching { store(context).load() }.getOrNull()

    fun saveKey(context: Context, key: String) {
        require(key.matches(Regex("[A-Za-z0-9_-]{20,128}")))
        store(context).save(key)
    }

    fun clearKey(context: Context) = store(context).clear()

    suspend fun test(context: Context, input: String): VideoLookupStatus {
        val key = input.ifBlank { load(context) ?: return VideoLookupStatus.KEY_REQUIRED }
        if (!key.matches(Regex("[A-Za-z0-9_-]{20,128}"))) return VideoLookupStatus.KEY_REJECTED
        return safely {
            request(key, "videos", "part" to "id", "id" to "jNQXAC9IVRw")
            null
        }.status ?: VideoLookupStatus.CONNECTED
    }

    suspend fun find(context: Context, track: ImportedTrack, retry: Boolean): PublicVideoLookup {
        val musicBrainz = MusicBrainzVideoLinks.find(track, retry)
        if (musicBrainz.matchedLink != null) return musicBrainz
        val key = load(context)
        val youtube = if (key == null) sharedLookup(context, track, retry) else lookup(key, track, retry)
        if (youtube.matchedLink != null) return youtube
        return youtube.copy(suggestions = (youtube.suggestions + musicBrainz.suggestions)
            .distinctBy(PublicVideoSuggestion::url).take(5))
    }

    private suspend fun sharedLookup(context: Context, track: ImportedTrack, retry: Boolean): PublicVideoLookup = mutex.withLock {
        val settings = runCatching { StudioCanvaConnection(context).load() }.getOrNull()
            ?: return@withLock failure(VideoLookupStatus.KEY_REQUIRED)
        val identity = "shared:" + opaqueAudioId(settings.endpoint + "\n" + settings.session)
        if (cachedKey != identity) {
            cachedKey = identity
            blockedUntil = 0L
            cache.clear()
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val trackKey = track.videoKey()
        cache[trackKey]?.takeIf { now < it.first && (!retry || it.second.matchedLink != null) }
            ?.let { return@withLock it.second }
        if (now < blockedUntil) return@withLock failure(blockedStatus)
        val result = safely {
            val artist = track.artists.firstOrNull { it.isNotBlank() }.orEmpty()
            val gateway = CanvaGateway(settings.endpoint, { settings.session })
            try {
                rankYouTubeVideos(track, items(gateway.searchSharedMetadata("${track.title} $artist".take(200))))
            } catch (error: CanvaGatewayError) {
                throw ApiFailure(when {
                    error.code == 429 && error.reason == "metadata_quota" -> VideoLookupStatus.QUOTA_EXHAUSTED
                    error.code in setOf(401, 403, 404) -> VideoLookupStatus.KEY_REQUIRED
                    else -> VideoLookupStatus.UNAVAILABLE
                })
            }
        }
        if (result.failed) {
            blockedStatus = result.status ?: VideoLookupStatus.UNAVAILABLE
            blockedUntil = now + if (blockedStatus == VideoLookupStatus.QUOTA_EXHAUSTED) 900_000L else 30_000L
        } else {
            cache[trackKey] = (now + 3_600_000L) to result
            if (cache.size > 256) cache.remove(cache.keys.first())
        }
        result
    }

    private suspend fun lookup(key: String, track: ImportedTrack, retry: Boolean): PublicVideoLookup = mutex.withLock {
        if (cachedKey != key) {
            cachedKey = key
            blockedUntil = 0L
            cache.clear()
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val identity = track.videoKey()
        cache[identity]?.takeIf { now < it.first && (!retry || it.second.matchedLink != null) }
            ?.let { return@withLock it.second }
        if (now < blockedUntil) return@withLock failure(blockedStatus)
        val result = safely {
            val artist = track.artists.firstOrNull { it.isNotBlank() }.orEmpty()
            val ids = items(request(key, "search", "part" to "snippet", "type" to "video",
                "maxResults" to "10", "videoCategoryId" to "10", "q" to "${track.title} $artist".take(200),
                "fields" to "items(id/videoId)"))
                .mapNotNull { it.optJSONObject("id")?.optString("videoId") }
                .filter { it.matches(Regex("[A-Za-z0-9_-]{11}")) }.distinct()
            if (ids.isEmpty()) return@safely PublicVideoLookup()
            val videos = items(request(key, "videos", "part" to "snippet,contentDetails,status",
                "id" to ids.joinToString(","),
                "fields" to "items(id,snippet(title,channelTitle),contentDetails(duration),status(privacyStatus,uploadStatus))"))
            rankYouTubeVideos(track, videos)
        }
        if (result.failed) {
            blockedStatus = result.status ?: VideoLookupStatus.UNAVAILABLE
            blockedUntil = now + when (blockedStatus) {
                VideoLookupStatus.QUOTA_EXHAUSTED -> 900_000L
                VideoLookupStatus.KEY_REJECTED -> 300_000L
                else -> 30_000L
            }
        } else {
            cache[identity] = (now + 3_600_000L) to result
            if (cache.size > 256) cache.remove(cache.keys.first())
        }
        result
    }

    private class ApiFailure(val status: VideoLookupStatus) : IOException()
    private fun failure(status: VideoLookupStatus) = PublicVideoLookup(failed = true, status = status)

    private suspend fun safely(block: suspend () -> PublicVideoLookup?): PublicVideoLookup = try {
        block() ?: PublicVideoLookup()
    } catch (failure: ApiFailure) {
        failure(failure.status)
    } catch (_: IOException) {
        failure(VideoLookupStatus.UNAVAILABLE)
    } catch (_: JSONException) {
        failure(VideoLookupStatus.UNAVAILABLE)
    }

    private suspend fun request(key: String, endpoint: String, vararg params: Pair<String, String>): JSONObject {
        val url = base.newBuilder().addPathSegment(endpoint).apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val request = Request.Builder().url(url).header("X-Goog-Api-Key", key).build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            val source = it.body?.source() ?: throw IOException()
                            if (source.request(256_001)) throw IOException()
                            val body = JSONObject(source.readUtf8())
                            if (!it.isSuccessful) throw ApiFailure(youtubeFailure(it.code, body))
                            body
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            })
        }
    }
}

internal fun youtubeFailure(code: Int, payload: JSONObject): VideoLookupStatus {
    val error = payload.optJSONObject("error")
    val reasons = listOfNotNull(error?.optJSONArray("errors"), error?.optJSONArray("details"))
        .flatMap { entries -> (0 until entries.length()).mapNotNull { entries.optJSONObject(it)?.optString("reason") } }
    if (code == 429 || reasons.any { it in setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded", "userRateLimitExceeded", "RATE_LIMIT_EXCEEDED") })
        return VideoLookupStatus.QUOTA_EXHAUSTED
    if (code in setOf(400, 401, 403)) return VideoLookupStatus.KEY_REJECTED
    return VideoLookupStatus.UNAVAILABLE
}

private fun items(response: JSONObject): List<JSONObject> =
    response.optJSONArray("items")?.let { (0 until minOf(it.length(), 10)).mapNotNull(it::optJSONObject) }.orEmpty()

internal fun rankYouTubeVideos(track: ImportedTrack, videos: List<JSONObject>): PublicVideoLookup {
    data class Match(val suggestion: PublicVideoSuggestion, val score: Int)
    val artist = track.artists.firstOrNull()?.let(AudioMatcher::normalized).orEmpty()
    val originalTitle = AudioMatcher.songTitle(track.title)
    val titleVersions = AudioMatcher.tags(track.title)
    val results = videos.mapNotNull { video ->
        val status = video.optJSONObject("status") ?: return@mapNotNull null
        if (status.optString("privacyStatus") != "public" || status.optString("uploadStatus") != "processed")
            return@mapNotNull null
        val snippet = video.optJSONObject("snippet") ?: return@mapNotNull null
        val channel = snippet.optString("channelTitle")
        val title = snippet.optString("title")
        val channelArtist = AudioMatcher.normalized(channel.removeSuffix(" - Topic").removeSuffix("VEVO"))
        val topic = channel.endsWith(" - Topic") && artist.isNotEmpty() && channelArtist == artist
        val stripped = stripPresentationLabels(title)
        val components = stripped.split(Regex(" +[-–—|] +"), limit = 2)
        val attributed = artist.isNotEmpty() && components.size == 2 && AudioMatcher.normalized(components[0]) == artist
        val recordingTitle = if (attributed) components[1] else stripped
        if (originalTitle.isEmpty() || originalTitle != AudioMatcher.songTitle(recordingTitle)) return@mapNotNull null
        val url = canonicalYoutubeVideo("https://www.youtube.com/watch?v=${video.optString("id")}") ?: return@mapNotNull null
        val tags = AudioMatcher.tags(recordingTitle)
        val ratingConflict = (track.explicit == false && "explicit" in tags) || (track.explicit == true && "clean" in tags)
        val expectedTags = if (track.explicit == true && "explicit" in tags) titleVersions + "explicit" else titleVersions
        val duration = runCatching { Duration.parse(video.optJSONObject("contentDetails")?.optString("duration").orEmpty()).toMillis() }.getOrNull()
        val close = duration != null && track.durationMs != null && abs(duration - track.durationMs) <= 3_000
        val versionMatches = !ratingConflict && tags == expectedTags && (track.explicit != true || "explicit" in tags)
        val score = when {
            topic && close && versionMatches -> 100
            channelArtist == artist && artist.isNotEmpty() && close && versionMatches -> 90
            (attributed || channelArtist == artist && artist.isNotEmpty()) && versionMatches -> 75
            else -> 50
        }
        Match(PublicVideoSuggestion(url, title.take(250), channel.take(200)), score)
    }.sortedByDescending { it.score }.distinctBy { it.suggestion.url }
    val top = results.firstOrNull()
    return if (top?.score == 100 && results.drop(1).none { it.score >= 90 })
        PublicVideoLookup(listOf(top.suggestion), reliable = true, youtubeAt = System.currentTimeMillis())
    else PublicVideoLookup(results.take(5).map { it.suggestion }, youtubeAt = System.currentTimeMillis())
}
