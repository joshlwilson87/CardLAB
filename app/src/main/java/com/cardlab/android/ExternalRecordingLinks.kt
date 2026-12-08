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

/** Only a newly copied public video URL can fill an empty field after a deliberate search.
 * Clipboard contents are never stored automatically or used as audio sources. */
internal fun returnedVideoLink(original: String, searchStartedAt: Long, copiedAt: Long, text: String?): String =
    if (original.isNotBlank() || copiedAt < searchStartedAt || text == null) original
    else canonicalYoutubeVideo(text) ?: original

/** Local file suggestions only. A filename can suggest a recording but never approves it. */
internal fun localReviewMatches(track: ImportedTrack, candidates: List<AudioCandidate>): List<AudioCandidate> {
    val local = candidates.filter { it.origin == AudioOrigin.LOCAL_FILE }
    val ranked = AudioMatcher.rank(track, local)
    // Rank filename-derived suggestions together with tagged files, rather than appending them behind weak title-only matches.
    val filename = local.mapNotNull { candidate ->
        if (candidate.artists.isNotEmpty() || !candidate.title.contains(" - ")) return@mapNotNull null
        if (candidate.durationMs?.let { duration -> track.durationMs?.let { kotlin.math.abs(it - duration) <= 15_000 } } == false) return@mapNotNull null
        val artist = candidate.title.substringBefore(" - ").trim()
        val title = candidate.title.substringAfter(" - ").trim()
        val score = AudioMatcher.score(track, candidate.copy(title = title, artists = listOf(artist)))
        // Filename inference is a suggestion, not a verified metadata or ISRC match.
        if (score.confidence >= 80 && !score.versionConflict)
            RankedAudio(candidate, score.confidence.coerceAtMost(95), false, RecordingMatch.UNCERTAIN)
        else null
    }
    return (ranked + filename).sortedWith(compareByDescending<RankedAudio> { it.match == RecordingMatch.EXACT }
        .thenByDescending { it.confidence }.thenBy { it.match.ordinal })
        .distinctBy { it.candidate.reference }.map { it.candidate }
}
