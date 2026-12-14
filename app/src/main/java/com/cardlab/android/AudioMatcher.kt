package com.cardlab.android

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Provider-neutral discovery. Implementations must expose only lawfully usable audio. */
fun interface AudioDiscovery {
    suspend fun discover(track: ImportedTrack): List<AudioCandidate>
    suspend fun retry(track: ImportedTrack): List<AudioCandidate> = discover(track)
}

enum class RecordingMatch(val label: String) {
    EXACT("Exact recording · ISRC matched"),
    PROBABLE("Probable recording"),
    ALTERNATIVE("Alternative recording"),
    UNCERTAIN("Uncertain match")
}
data class RankedAudio(val candidate: AudioCandidate, val confidence: Int, val versionConflict: Boolean,
                       val match: RecordingMatch = RecordingMatch.UNCERTAIN)
class LocalAudioDiscovery(private val catalog: List<AudioCandidate>) : AudioDiscovery {
    override suspend fun discover(track: ImportedTrack) =
        AudioMatcher.rank(track, catalog).map { it.candidate }
}

object AudioMatcher {
    private val versions = listOf("live", "acoustic", "remix", "instrumental", "karaoke", "demo", "radio edit", "clean", "explicit", "remaster", "cover", "vocal", "vocalist", "bagpipe", "piano", "organ", "arrangement", "alternate take")
    internal fun normalized(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    internal fun tags(value: String): Set<String> {
        val suffix = value.substringAfter(" - ", "") + " " +
            Regex("\\([^)]*\\)|\\[[^]]*\\]").findAll(value).joinToString(" ") { it.value }
        val text = normalized(suffix)
        return versions.filter { Regex("\\b" + it + "\\b").containsMatchIn(text) }.toSet()
    }
    internal fun songTitle(value: String): String {
        var result = value
        if (tags(value).isNotEmpty()) {
            result = result.replace(Regex("\\([^)]*\\)|\\[[^]]*\\]")) {
                if (tags("X " + it.value).isNotEmpty()) "" else it.value
            }
            if (tags(result.substringBefore(" - ") + " - " + result.substringAfter(" - ", "")).isNotEmpty() && result.contains(" - ")) result = result.substringBefore(" - ")
        }
        return normalized(result)
    }
    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length > 512 || b.length > 512) return 0.0
        var previous = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val current = IntArray(b.length + 1)
            current[0] = i + 1
            for (j in b.indices) current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1,
                previous[j] + if (a[i] == b[j]) 0 else 1)
            previous = current
        }
        return 1.0 - previous[b.length].toDouble() / maxOf(a.length, b.length)
    }
    fun score(track: ImportedTrack, candidate: AudioCandidate): RankedAudio {
        val title = songTitle(track.title)
        val other = songTitle(candidate.title)
        val sourceIsrc = comparableIsrc(track.isrc)
        val recordingIsrc = comparableIsrc(candidate.isrc)
        if (sourceIsrc != null && sourceIsrc == recordingIsrc)
            return RankedAudio(candidate, 100, false, RecordingMatch.EXACT)
        val differentIsrc = sourceIsrc != null && recordingIsrc != null && sourceIsrc != recordingIsrc
        val titleMatch = title.isNotEmpty() && title == other
        val nearTitle = minOf(title.length, other.length) >= 8 && similarity(title, other) >= 0.85
        val artists = track.artists.map(::normalized).filter { it.isNotEmpty() }.toSet()
        val otherArtists = candidate.artists.map(::normalized).filter { it.isNotEmpty() }.toSet()
        val artistMatch = artists.isNotEmpty() && artists.intersect(otherArtists).isNotEmpty()
        val nearArtist = artists.any { a -> otherArtists.any { b -> minOf(a.length,b.length) >= 6 && similarity(a,b) >= 0.85 } }
        val conflict = tags(track.title) != tags(candidate.title) || differentIsrc
        val sameAlbum = sameKnown(track.album, candidate.album)
        val sameComposer = sameKnown(track.composer, candidate.composer)
        val delta = if (track.durationMs != null && candidate.durationMs != null && candidate.durationMs >= 0)
            abs(track.durationMs - candidate.durationMs) else null
        val durationScore = when {
            delta == null -> 0
            delta <= 2000 -> 20
            delta <= 5000 -> 15
            delta <= 15000 -> 5
            else -> 0
        }
        var score = (if (titleMatch) 50 else if (nearTitle && artistMatch) 35 else 0) + (if (artistMatch) 30 else if (nearArtist && titleMatch) 20 else 0) + durationScore
        if (titleMatch && sameComposer) score += 5
        if ((titleMatch || nearTitle) && sameAlbum) score += 5
        if (!titleMatch && !nearTitle) score = 0
        if (!titleMatch || !artistMatch) score = minOf(score, 85)
        if (conflict) score = minOf(score, 65)
        if (delta != null && delta > 15000) score = minOf(score, 65)
        val match = when {
            titleMatch && artistMatch && !conflict && delta != null && delta <= 5_000 -> RecordingMatch.PROBABLE
            titleMatch && (conflict || (artists.isNotEmpty() && otherArtists.isNotEmpty() && !artistMatch) ||
                (delta != null && delta > 15_000)) -> RecordingMatch.ALTERNATIVE
            else -> RecordingMatch.UNCERTAIN
        }
        return RankedAudio(candidate, score.coerceIn(0, 100), conflict, match)
    }
    private fun sameKnown(a: String?, b: String?) = a != null && b != null &&
        normalized(a).let { it.isNotBlank() && it == normalized(b) }

    internal fun comparableIsrc(value: String?): String? = value?.uppercase(Locale.ROOT)?.replace("-", "")
        ?.takeIf { it.matches(Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) }

    /** Scores are heuristics, not probabilities. Never automatically approves a recording. */
    fun rank(track: ImportedTrack, candidates: List<AudioCandidate>): List<RankedAudio> =
        candidates.map { score(track, it) }.filter { it.confidence >= 50 }
            .sortedWith(compareBy<RankedAudio>({ it.match.ordinal }, { -it.confidence }))
}
