package com.cardlab.android

import org.junit.Test
import org.junit.Assert.*

class AudioMatcherTest {
    private val track = ImportedTrack("Café Song", listOf("Artist"), 180000)
    private fun candidate(title: String = "Cafe Song", artist: String = "Artist", duration: Long? = 180000) =
        AudioCandidate(title, listOf(artist), duration, AudioOrigin.LOCAL_FILE, "content://audio/1")

    @Test fun exactNormalizedMatch() {
        assertEquals(100, AudioMatcher.score(track, candidate()).confidence)
    }
    @Test fun liveVersionNeedsReview() {
        val result = AudioMatcher.score(track, candidate("Cafe Song (Live)"))
        assertTrue(result.versionConflict)
        assertTrue(result.confidence <= 65)
    }
    @Test fun wrongArtistAndUnknownDurationReduceConfidence() {
        assertEquals(50, AudioMatcher.score(track, candidate(artist = "Other", duration = null)).confidence)
    }
    @Test fun unrelatedTitleExcluded() {
        assertTrue(AudioMatcher.rank(track, listOf(candidate("Unrelated", "Other"))).isEmpty())
    }
    @Test fun unrelatedTitleWithSameArtistAndDurationExcluded() {
        assertTrue(AudioMatcher.rank(track, listOf(candidate("Different Song"))).isEmpty())
    }
    @Test fun typoWithMatchingArtistIsAnAlternative() {
        val target = ImportedTrack("Wonderful Song", listOf("Artist"), 180000)
        val result = AudioMatcher.rank(target, listOf(candidate("Wonderfull Song"))).single()
        assertTrue(result.confidence in 50..85)
    }
    @Test fun exactRanksBeforeAlternative() {
        val exact = candidate()
        assertEquals(exact, AudioMatcher.rank(track, listOf(candidate("Cafe Song - Acoustic"), exact)).first().candidate)
    }
}
