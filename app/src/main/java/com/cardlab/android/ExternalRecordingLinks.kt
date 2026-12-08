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

/** Rank local files without replacing the original metadata or approving an inference. */
internal fun localReviewMatches(track: ImportedTrack, candidates: List<AudioCandidate>): List<AudioCandidate> =
    candidates.asSequence().filter { it.origin == AudioOrigin.LOCAL_FILE }
        .map { localReviewScore(track, it) }.filter { it.confidence >= 50 }
        .sortedWith(compareByDescending<RankedAudio> { it.match == RecordingMatch.EXACT }
            .thenByDescending { it.confidence }.thenBy { it.match.ordinal })
        .distinctBy { it.candidate.reference }.map { it.candidate }.toList()

internal fun localReviewScore(track: ImportedTrack, candidate: AudioCandidate): RankedAudio {
    val direct = AudioMatcher.score(track, candidate)
    if (direct.match == RecordingMatch.EXACT || direct.versionConflict) return direct
    val clean = stripPresentationLabels(candidate.title)
    val artists = (candidate.artists + track.artists).map(AudioMatcher::normalized).filter(String::isNotEmpty).toSet()
    val pieces = clean.split(Regex(" +[-–—|] +"), limit = 2)
    val variants = buildList {
        if (clean != candidate.title) add(candidate.copy(title = clean))
        if (pieces.size == 2) {
            val first = stripPresentationLabels(pieces[0])
            val last = stripPresentationLabels(pieces[1])
            if (AudioMatcher.normalized(first) in artists)
                add(candidate.copy(title = last, artists = listOf(first)))
            if (AudioMatcher.normalized(last) in artists)
                add(candidate.copy(title = first, artists = listOf(last)))
        }
    }
    val inferred = variants.map { AudioMatcher.score(track, it) }
        .filter { !it.versionConflict && it.match == RecordingMatch.PROBABLE }
        .maxByOrNull { it.confidence } ?: return direct
    val confidence = inferred.confidence.coerceAtMost(95)
    return if (confidence > direct.confidence) RankedAudio(candidate, confidence, false) else direct
}

internal fun automaticLocalRecording(track: ImportedTrack, candidates: List<AudioCandidate>): AudioCandidate? {
    val best = candidates.firstOrNull() ?: return null
    val score = localReviewScore(track, best)
    if (score.versionConflict || score.confidence < 80) return null
    val second = candidates.getOrNull(1)
    return best.takeUnless { second != null && localReviewScore(track, second).confidence == score.confidence }
}

/** Remove presentation-only labels, not recording variants such as live, remix or clean. */
internal fun stripPresentationLabels(value: String): String {
    val labels = "official music video|official video|official audio|lyric video|lyrics|visualizer"
    return value.replace(Regex("(?i)\\s*[\\(\\[]\\s*(?:$labels)\\s*[\\)\\]]"), " ")
        .replace(Regex("(?i)\\s+(?:[-–—]\\s*)?(?:$labels)\\s*$"), "")
        .trim()
}
