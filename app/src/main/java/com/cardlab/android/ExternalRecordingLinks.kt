package com.cardlab.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Public playback/search links only. Never an audio candidate or acquisition request. */
internal fun youtubeSearchLink(track: ImportedTrack): String =
    "https://www.youtube.com/results".toHttpUrl().newBuilder()
        .addQueryParameter("search_query", (listOf(track.title) + track.artists).joinToString(" ").take(500))
        .build().toString()

/** Accept a user-selected public video reference, stripping unrelated query parameters. */
internal fun canonicalYoutubeVideo(raw: String): String? {
    if (raw.length > 4096) return null
    val url = raw.trim().toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    val id = when {
        url.host == "youtu.be" && url.pathSegments.size == 1 -> url.pathSegments.single()
        url.host in setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com") &&
            url.encodedPath == "/watch" -> url.queryParameterValues("v").singleOrNull()
        else -> null
    } ?: return null
    if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) return null
    return "https://www.youtube.com/watch".toHttpUrl().newBuilder().addQueryParameter("v", id).build().toString()
}

/** Local file suggestions only. A filename can suggest a recording but never approves it. */
internal fun localReviewMatches(track: ImportedTrack, candidates: List<AudioCandidate>): List<AudioCandidate> {
    val local = candidates.filter { it.origin == AudioOrigin.LOCAL_FILE }
    val ranked = AudioMatcher.rank(track, local).map { it.candidate }
    // Untagged files commonly use Artist - Title. Preserve original candidate metadata.
    val filename = local.filter { candidate ->
        candidate.artists.isEmpty() && candidate.title.contains(" - ") &&
            candidate.durationMs?.let { duration -> track.durationMs?.let { kotlin.math.abs(it - duration) <= 15_000 } } != false
    }.filter { candidate ->
        val artist = candidate.title.substringBefore(" - ").trim()
        val title = candidate.title.substringAfter(" - ").trim()
        AudioMatcher.score(track, candidate.copy(title = title, artists = listOf(artist))).confidence >= 80
    }
    return (ranked + filename).distinctBy { it.reference }
}
