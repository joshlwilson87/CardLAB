package com.cardlab.android

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/** Provider-neutral discovery. Implementations must expose only lawfully usable audio. */
fun interface AudioDiscovery {
    suspend fun discover(track: ImportedTrack): List<AudioCandidate>
}

data class RankedAudio(val candidate: AudioCandidate, val confidence: Int, val versionConflict: Boolean)
class LocalAudioDiscovery(private val catalog: List<AudioCandidate>) : AudioDiscovery {
    override suspend fun discover(track: ImportedTrack) =
        AudioMatcher.rank(track, catalog.filter { it.origin == AudioOrigin.LOCAL_FILE }).map { it.candidate }
}

object AudioMatcher {
    private val versions = listOf("live", "acoustic", "remix", "instrumental", "karaoke", "demo", "radio edit", "remaster", "cover")
    private fun normalized(value: String) = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    private fun tags(value: String): Set<String> {
        val suffix = value.substringAfter(" - ", "") + " " +
            Regex("\\([^)]*\\)|\\[[^]]*\\]").findAll(value).joinToString(" ") { it.value }
        val text = normalized(suffix)
        return versions.filter { Regex("\\b" + it + "\\b").containsMatchIn(text) }.toSet()
    }
    private fun base(value: String): String {
        var result = value
        if (tags(value).isNotEmpty()) {
            result = result.replace(Regex("\\([^)]*\\)|\\[[^]]*\\]")) {
                if (tags("X " + it.value).isNotEmpty()) "" else it.value
            }
            if (tags(result.substringBefore(" - ") + " - " + result.substringAfter(" - ", "")).isNotEmpty() && result.contains(" - ")) result = result.substringBefore(" - ")
        }
        return normalized(result)
    }
    fun score(track: ImportedTrack, candidate: AudioCandidate): RankedAudio {
        val title = base(track.title)
        val other = base(candidate.title)
        val titleMatch = title.isNotEmpty() && title == other
        val artists = track.artists.map(::normalized).filter { it.isNotEmpty() }.toSet()
        val otherArtists = candidate.artists.map(::normalized).filter { it.isNotEmpty() }.toSet()
        val artistMatch = artists.isNotEmpty() && artists.intersect(otherArtists).isNotEmpty()
        val conflict = tags(track.title) != tags(candidate.title)
        val delta = if (track.durationMs != null && candidate.durationMs != null && candidate.durationMs >= 0)
            abs(track.durationMs - candidate.durationMs) else null
        val durationScore = when {
            delta == null -> 0
            delta <= 2000 -> 20
            delta <= 5000 -> 15
            delta <= 15000 -> 5
            else -> 0
        }
        var score = (if (titleMatch) 50 else 0) + (if (artistMatch) 30 else 0) + durationScore
        if (conflict) score = minOf(score, 65)
        if (delta != null && delta > 15000) score = minOf(score, 65)
        return RankedAudio(candidate, score, conflict)
    }
    /** Scores are heuristics, not probabilities. Never automatically approves a recording. */
    fun rank(track: ImportedTrack, candidates: List<AudioCandidate>): List<RankedAudio> =
        candidates.map { score(track, it) }.filter { it.confidence >= 50 }
            .sortedByDescending { it.confidence }
}
