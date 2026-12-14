package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class FolderAudioRefreshTest {
    private fun file(name: String, size: Long? = 25, modified: Long? = 4_000) =
        FolderAudioFile("content://provider/tree/folder/document/$name", size, modified, name)

    @Test fun refreshInspectsOnlyNewOrChangedStableFiles() {
        val current = file("current")
        val changed = file("changed", size = 40)
        val new = file("new")
        val received = listOf(current, changed, new, file("zero", size = 0), file("recent", modified = 9_500))
        assertEquals(listOf(changed, new), changedFolderAudio(received,
            mapOf(current.key to current, changed.key to changed.copy(size = 15)), now = 10_000, explicit = false))
    }

    @Test fun aliasesAreOneDocumentAndExplicitRefreshCanRetryUnknownMetadata() {
        val first = file("song", size = null, modified = null)
        val alias = first.copy(reference = "content://provider/document/song")
        assertEquals(listOf(first), changedFolderAudio(listOf(first, alias), emptyMap(), 10_000, false))
        assertTrue(changedFolderAudio(listOf(first), mapOf(first.key to first), 10_000, false).isEmpty())
        assertEquals(listOf(first), changedFolderAudio(listOf(first), mapOf(first.key to first), 10_000, true))
    }

    @Test fun removingUnavailableSuggestionsPreservesExistingApprovedAssignments() {
        val track = ImportedTrack("Song", emptyList(), 180_000)
        val candidate = AudioCandidate("Song", emptyList(), 180_000, AudioOrigin.LOCAL_FILE, file("song").reference)
        val approved = TrackReview(track, candidate).approve()
        val session = PlaylistReviewSession().apply { restore(PlaylistReview("Draft", listOf(approved))) }
        session.removeLocalAlternatives(setOf(audioDocumentKey(candidate.reference)))
        assertEquals(approved, session.review!!.rows.single())
        assertTrue(session.alternatives.single().isEmpty())
    }
}
