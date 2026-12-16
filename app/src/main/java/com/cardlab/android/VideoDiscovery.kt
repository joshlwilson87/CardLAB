package com.cardlab.android

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

data class PublicVideoSuggestion(val url: String, val title: String, val artist: String = "")

enum class VideoLookupStatus(val label: String) {
    KEY_REQUIRED("Shared YouTube access or personal API key required"),
    KEY_REJECTED("YouTube rejected the API key or API access"),
    QUOTA_EXHAUSTED("YouTube API quota or rate limit reached"),
    UNAVAILABLE("Video provider unavailable"),
    CONNECTED("YouTube API connected")
}

data class PublicVideoLookup(
    val suggestions: List<PublicVideoSuggestion> = emptyList(),
    val reliable: Boolean = false,
    val failed: Boolean = false,
    val status: VideoLookupStatus? = null,
    val youtubeAt: Long? = null
) {
    val diagnostic: String get() = when {
        matchedLink != null -> "Reliable match"
        suggestions.isNotEmpty() -> "Needs review"
        status != null -> status.label
        failed -> "Video provider unavailable"
        else -> "No results found"
    }

    val matchedLink: String? get() = if (reliable && !failed) suggestions.singleOrNull()?.url else null
}

internal data class VideoTrackKey(val title: String, val artists: Set<String>, val duration: Long?, val isrc: String?, val explicit: Boolean?)
internal fun ImportedTrack.videoKey() = VideoTrackKey(AudioMatcher.normalized(title),
    artists.map(AudioMatcher::normalized).toSet(), durationMs, AudioMatcher.comparableIsrc(isrc), explicit)

internal fun TrackReview.canDiscoverVideo(retry: Boolean, result: PublicVideoLookup? = videoLookup): Boolean =
    decision == ReviewDecision.UNREVIEWED && videoLink == null && !videoEdited &&
        (result == null || (retry && (result.failed || result.suggestions.isEmpty())))

/** One request at a time; playlist duplicates share a single lookup. */
internal suspend fun discoverPublicVideos(
    tracks: List<ImportedTrack>,
    lookup: suspend (ImportedTrack) -> PublicVideoLookup,
    onResult: (ImportedTrack, PublicVideoLookup) -> Unit
) {
    for (track in tracks.distinctBy(ImportedTrack::videoKey)) {
        currentCoroutineContext().ensureActive()
        val result = lookup(track)
        currentCoroutineContext().ensureActive()
        onResult(track, result)
    }
}

internal fun PublicVideoLookup.draftJson(): JSONObject = JSONObject()
    .put("status", status?.name).put("youtubeAt", youtubeAt).put("failed", failed).put("reliable", reliable)
    .put("suggestions", JSONArray().apply {
        suggestions.take(5).forEach {
            put(JSONObject().put("url", canonicalYoutubeVideo(it.url)).put("title", it.title.take(250)).put("artist", it.artist.take(200)))
        }
    })

internal fun readPublicVideoLookup(data: JSONObject?): PublicVideoLookup? {
    data ?: return null
    val youtubeAt = data.optLong("youtubeAt", 0).takeIf { it > 0 }
    if (youtubeAt != null && System.currentTimeMillis() - youtubeAt !in 0..7L * 86_400_000L) return null
    val entries = data.optJSONArray("suggestions") ?: return null
    val suggestions = (0 until minOf(entries.length(), 5)).mapNotNull { index ->
        val row = entries.optJSONObject(index) ?: return@mapNotNull null
        val url = canonicalYoutubeVideo(row.optString("url")) ?: return@mapNotNull null
        PublicVideoSuggestion(url, row.optString("title").take(250), row.optString("artist").take(200))
    }.distinctBy(PublicVideoSuggestion::url)
    return PublicVideoLookup(suggestions, data.optBoolean("reliable") && entries.length() == 1 && suggestions.size == 1,
        data.optBoolean("failed"), VideoLookupStatus.entries.firstOrNull { it.name == data.optString("status") }, youtubeAt)
}
