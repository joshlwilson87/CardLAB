package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class PlaylistReviewSessionTest {
    private val track = ImportedTrack("Song", listOf("Artist"), 1000L)
    private fun candidate(id: String) = AudioCandidate("Song", track.artists, track.durationMs, AudioOrigin.LOCAL_FILE, id)

    @Test fun duplicateTracksRetainIndependentDecisionsAndAlternatives() {
        val first = candidate("first")
        val second = candidate("second")
        val session = PlaylistReviewSession()
        session.review = PlaylistReview("List", listOf(TrackReview(track, first).approve(), TrackReview(track, second)))
        session.alternatives = listOf(listOf(first), listOf(second))
        session.pending = setOf(1)
        session.move(0, 1)
        assertEquals(second, session.review!!.rows[0].candidate)
        assertEquals(ReviewDecision.APPROVED, session.review!!.rows[1].decision)
        assertEquals(listOf(listOf(second), listOf(first)), session.alternatives)
        assertEquals(setOf(0), session.pending)
        session.move(0, 1)
        assertEquals(setOf(1), session.pending)
        assertEquals(first, session.review!!.rows[0].candidate)
    }

    @Test fun clearRemovesDraftAndPendingSearches() {
        val session = PlaylistReviewSession()
        val playlist = ImportedPlaylist("List", listOf(track))
        session.review = PlaylistReview.from(playlist)
        session.importedSpotify = playlist
        session.alternatives = listOf(emptyList())
        session.pending = setOf(0)
        session.clear()
        assertNull(session.review)
        assertNull(session.importedSpotify)
        assertTrue(session.alternatives.isEmpty())
        assertTrue(session.pending.isEmpty())
    }
    @Test fun restoredMetadataRequiresNewRecordingSearches() {
        val session = PlaylistReviewSession()
        val draft = PlaylistReview("Recovered", listOf(TrackReview(track), TrackReview(track).skip()))
        session.restore(draft)
        assertEquals(draft, session.review)
        assertEquals(setOf(0), session.pending)
        assertEquals(2, session.alternatives.size)
        assertTrue(session.alternatives.all { it.isEmpty() })
        assertFalse(session.review!!.ready)
        assertNull(session.artwork)
    }
}
