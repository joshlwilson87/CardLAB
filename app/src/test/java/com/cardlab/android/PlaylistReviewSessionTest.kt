package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class PlaylistReviewSessionTest {
    private val track = ImportedTrack("Song", listOf("Artist"), 1000L)
    private fun candidate(id: String) = AudioCandidate("Song", track.artists, track.durationMs, AudioOrigin.LOCAL_FILE, id)

    @Test fun recordingChoicesShowNewestImportsFirstEvenWithAnOlderSelection() {
        val oldest = candidate("oldest")
        val previous = candidate("previous")
        val newest = candidate("newest")
        val other = candidate("other")
        assertEquals(
            listOf(newest, previous, oldest, other),
            recordingChoices(listOf(oldest, previous, newest), oldest, listOf(previous, other, newest))
        )
    }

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

    @Test fun localMatchesPreserveApprovalsSkipsAndExistingSelection() {
        val existing = candidate("existing")
        val local = candidate("local")
        val session = PlaylistReviewSession()
        val draft = PlaylistReview("List", listOf(
            TrackReview(track, existing).approve(), TrackReview(track).skip(),
            TrackReview(track), TrackReview(track, existing)))
        session.restore(draft)
        assertEquals(1, session.applyLocalMatches(draft, List(4) { listOf(local) }))
        assertEquals(draft.rows[0], session.review!!.rows[0])
        assertEquals(draft.rows[1], session.review!!.rows[1])
        assertEquals(local, session.review!!.rows[2].candidate)
        assertEquals(ReviewDecision.UNREVIEWED, session.review!!.rows[2].decision)
        assertEquals(existing, session.review!!.rows[3].candidate)
        assertEquals(listOf(local, existing), session.alternatives[3])
        assertEquals(setOf(2), session.pending)
        assertEquals(0, session.applyLocalMatches(draft, List(4) { listOf(local) }))
    }

    @Test fun individualFileAssignmentRequiresCurrentUnreviewedRow() {
        val audio = candidate("local")
        val session = PlaylistReviewSession()
        val draft = PlaylistReview("List", listOf(TrackReview(track), TrackReview(track, audio).approve(), TrackReview(track).skip()))
        session.restore(draft)
        assertFalse(session.assignLocalRecording(draft, 1, audio))
        assertFalse(session.assignLocalRecording(draft, 2, audio))
        assertFalse(session.assignLocalRecording(draft, 0, audio.copy(origin = AudioOrigin.AUTHORIZED_DOWNLOAD)))
        assertTrue(session.assignLocalRecording(draft, 0, audio))
        assertEquals(audio, session.review!!.rows[0].candidate)
        assertEquals(ReviewDecision.UNREVIEWED, session.review!!.rows[0].decision)
        assertFalse(session.assignLocalRecording(draft, 0, candidate("other")))
        assertEquals(draft.rows.drop(1), session.review!!.rows.drop(1))
    }

    @Test fun duplicateInsertsIndependentUnapprovedOccurrenceAndRemapsPending() {
        val audio = candidate("local")
        val session = PlaylistReviewSession()
        session.restore(PlaylistReview("List", listOf(TrackReview(track, audio).approve(), TrackReview(track))))
        session.duplicate(0)
        assertEquals(3, session.review!!.rows.size)
        assertEquals(ReviewDecision.APPROVED, session.review!!.rows[0].decision)
        assertEquals(ReviewDecision.UNREVIEWED, session.review!!.rows[1].decision)
        assertEquals(audio, session.review!!.rows[1].candidate)
        assertEquals(listOf(listOf(audio), listOf(audio), emptyList()), session.alternatives)
        assertEquals(setOf(2), session.pending)
        session.duplicate(2)
        assertEquals(3, session.review!!.rows.size)
    }
    @Test fun skipRemainingPreservesReviewedRowsAndAssignments() {
        val audio = candidate("local")
        val draft = PlaylistReview("List", listOf(
            TrackReview(track, audio).approve(), TrackReview(track).skip(),
            TrackReview(track, audio), TrackReview(track)))
        val result = skipRemainingTracks(draft)
        assertEquals(draft.rows.take(2), result.rows.take(2))
        assertEquals(draft.rows.drop(2).map { it.skip() }, result.rows.drop(2))
        assertTrue(result.ready)
        assertEquals(result, skipRemainingTracks(result))
    }

    @Test fun resetDecisionsPreservesRecordingAndVideoAssignments() {
        val audio = candidate("local")
        val draft = PlaylistReview("List", listOf(
            TrackReview(track, audio).approve(),
            TrackReview(track, videoLink = "https://example.com/video").skip(),
            TrackReview(track, audio)))
        val result = resetReviewDecisions(draft)
        assertEquals(draft.rows.map { it.copy(decision = ReviewDecision.UNREVIEWED) }, result.rows)
        assertFalse(result.ready)
        assertEquals(result, resetReviewDecisions(result))
    }
}
