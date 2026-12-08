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

/** Rank local files without replacing their metadata or approving them. */
internal fun localReviewMatches(track: ImportedTrack, candidates: List<AudioCandidate>): List<AudioCandidate> =
    candidates.asSequence().filter { it.origin == AudioOrigin.LOCAL_FILE }
        .map { localReviewScore(track, it) }.filter { it.confidence >= 50 }
        .sortedWith(compareByDescending<RankedAudio> { it.match == RecordingMatch.EXACT }
            .thenByDescending { it.confidence }.thenBy { it.match.ordinal })
        .distinctBy { audioDocumentKey(it.candidate.reference) }.map { it.candidate }.toList()

private val featuredCredit = Regex("(?i)\\s*[\\[(]\\s*(?:feat\\.?|ft\\.?|featuring)\\s+[^)\\]]+[)\\]]\\s*$")
private val fileSeparator = Regex("\\s*\\|\\s*| +[-–—] +")
private val artistSeparator = Regex("(?i)\\s*[,;]\\s*|\\s+(?:feat\\.?|ft\\.?|featuring)\\s+")

private fun matchingTitle(title: String): String = stripPresentationLabels(title).replace(featuredCredit, "").trim()

internal fun localReviewScore(track: ImportedTrack, candidate: AudioCandidate): RankedAudio {
    val direct = AudioMatcher.score(track, candidate)
    if (direct.match == RecordingMatch.EXACT || direct.versionConflict) return direct
    val baseTrack = track.copy(title = matchingTitle(track.title).ifBlank { track.title })
    val taggedArtists = candidate.artists.flatMap { listOf(it) + it.split(artistSeparator) }.distinct()
    val knownArtists = (taggedArtists + track.artists).map(AudioMatcher::normalized).filter(String::isNotEmpty).toSet()
    val delta = track.durationMs?.let { duration -> candidate.durationMs?.let { kotlin.math.abs(it - duration) } }
    val durationLimit = track.durationMs?.let { (it / 8).coerceIn(10_000, 30_000) }
    val inferred = sequenceOf(candidate.title, candidate.fileTitle).filterNotNull().distinct().flatMap { title ->
        val clean = stripPresentationLabels(title)
        val separator = fileSeparator.find(clean)
        val variants = mutableListOf(candidate.copy(title = matchingTitle(clean), artists = taggedArtists))
        if (separator != null) {
            val lastSeparator = fileSeparator.findAll(clean).last()
            val prefix = clean.substring(0, separator.range.first).trim()
            val suffix = clean.substring(lastSeparator.range.last + 1).trim()
            if (AudioMatcher.normalized(prefix) in knownArtists)
                variants.add(candidate.copy(title = matchingTitle(clean.substring(separator.range.last + 1)), artists = listOf(prefix)))
            if (AudioMatcher.normalized(suffix) in knownArtists)
                variants.add(candidate.copy(title = matchingTitle(clean.substring(0, lastSeparator.range.first)), artists = listOf(suffix)))
        }
        variants.asSequence()
    }.mapNotNull { variant ->
        if (AudioMatcher.songTitle(baseTrack.title) != AudioMatcher.songTitle(variant.title)) return@mapNotNull null
        val score = AudioMatcher.score(baseTrack, variant)
        if (score.versionConflict) return@mapNotNull null
        val artistMatches = baseTrack.artists.map(AudioMatcher::normalized).intersect(
            variant.artists.map(AudioMatcher::normalized).filter(String::isNotEmpty).toSet()
        ).isNotEmpty()
        when {
            artistMatches && delta != null && durationLimit != null && delta <= durationLimit ->
                score.confidence.coerceIn(85, 95)
            artistMatches && delta == null -> 85
            variant.artists.none { it.isNotBlank() } && delta != null && delta <= 3_000 -> 80
            else -> null
        }
    }.maxOrNull() ?: return direct
    return if (inferred > direct.confidence) RankedAudio(candidate, inferred, false) else direct
}

internal fun automaticLocalRecording(track: ImportedTrack, candidates: List<AudioCandidate>): AudioCandidate? {
    val unique = candidates.distinctBy { audioDocumentKey(it.reference) }
    val best = unique.firstOrNull() ?: return null
    val score = localReviewScore(track, best)
    if (score.versionConflict || score.confidence < 80) return null
    val second = unique.getOrNull(1)
    return best.takeUnless { second != null && localReviewScore(track, second).confidence == score.confidence }
}

/** Remove presentation-only labels, not recording variants such as live, remix or clean. */
internal fun stripPresentationLabels(value: String): String {
    val labels = "official music video|official video|official audio|lyric video|lyrics|visualizer"
    return value.replace(Regex("(?i)\\s*[\\(\\[]\\s*(?:$labels)\\s*[\\)\\]]"), " ")
        .replace(Regex("(?i)\\s+(?:[-–—]\\s*)?(?:$labels)\\s*$"), "")
        .trim()
}
