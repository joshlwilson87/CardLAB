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
    // Infer only from explicit artist/title combinations; never upgrade the original
    // candidate's verified metadata or automatically approve filename guesses.
    val filename = local.mapNotNull { candidate ->
        if (candidate.durationMs?.let { duration -> track.durationMs?.let { kotlin.math.abs(it - duration) <= 15_000 } } == false) return@mapNotNull null
        val clean = stripPresentationLabels(candidate.title)
        val pieces = clean.split(Regex(" +[-–—] +"), limit = 2)
        val variants = buildList {
            add(candidate.copy(title = clean))
            if (pieces.size == 2) {
                add(candidate.copy(title = stripPresentationLabels(pieces[1]), artists = listOf(stripPresentationLabels(pieces[0]))))
                add(candidate.copy(title = stripPresentationLabels(pieces[0]), artists = listOf(stripPresentationLabels(pieces[1]))))
            }
        }
        val score = variants.map { AudioMatcher.score(track, it) }.filter { !it.versionConflict }.maxByOrNull { it.confidence }
            ?: return@mapNotNull null
        if (score.confidence >= 70 && score.match == RecordingMatch.PROBABLE)
            RankedAudio(candidate, score.confidence.coerceAtMost(95), false, RecordingMatch.UNCERTAIN)
        else null
    }
    return (ranked + filename).sortedWith(compareByDescending<RankedAudio> { it.match == RecordingMatch.EXACT }
        .thenByDescending { it.confidence }.thenBy { it.match.ordinal })
        .distinctBy { it.candidate.reference }.map { it.candidate }
}

/** Remove presentation-only labels, not recording variants such as live, remix or clean. */
internal fun stripPresentationLabels(value: String): String {
    val labels = "official music video|official video|official audio|lyric video|lyrics|visualizer"
    return value.replace(Regex("(?i)\\s*[\\(\\[]\\s*(?:$labels)\\s*[\\)\\]]"), " ")
        .replace(Regex("(?i)\\s+(?:[-–—]\\s*)?(?:$labels)\\s*$"), "")
        .trim()
}
