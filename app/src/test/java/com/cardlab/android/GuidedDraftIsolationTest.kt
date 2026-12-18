package com.cardlab.android

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GuidedDraftIsolationTest {
    private val account = "a".repeat(64)
    private val attemptA = "b".repeat(32)
    private val attemptB = "c".repeat(32)
    private fun draft(title: String) = PlaylistReview(title, listOf(
        TrackReview(ImportedTrack("Keep reviewing", listOf("Artist"), 1000L)),
        TrackReview(ImportedTrack("Skipped song", listOf("Artist"), 2000L)).skip()
    ))

    @Test fun guideStartsEmptyAndCannotReplaceOrClearOrdinaryDraft() {
        val context = RuntimeEnvironment.getApplication()
        val ordinary = PlaylistDraftStore(context, account)
        val firstGuide = PlaylistDraftStore(context, account, attemptA)
        val secondGuide = PlaylistDraftStore(context, account, attemptB)
        try {
            ordinary.save(draft("Existing work"))
            assertNull(firstGuide.restore())
            firstGuide.save(draft("Guide one"))
            assertEquals(draft("Existing work"), ordinary.restore())
            assertNull(secondGuide.restore())
            secondGuide.save(draft("Guide two"))
            assertEquals(draft("Guide one"), PlaylistDraftStore(context, account, attemptA).restore())
            firstGuide.clear()
            assertNull(firstGuide.restore())
            assertEquals(draft("Existing work"), ordinary.restore())
            assertEquals(draft("Guide two"), secondGuide.restore())
        } finally {
            ordinary.clear()
            firstGuide.clear()
            secondGuide.clear()
        }
    }

    @Test fun accountAndAttemptNamespacesAreDistinctAndCleanupRecognizesThem() {
        val normal = playlistDraftSuffix(account, null)
        val guided = playlistDraftSuffix(account, attemptA)
        assertNotEquals(normal, guided)
        assertNotEquals(guided, playlistDraftSuffix("d".repeat(64), attemptA))
        assertNotEquals(guided, playlistDraftSuffix(account, attemptB))
        assertTrue(isSavedPlaylistDraft("playlist-review-draft.json"))
        assertTrue(isSavedPlaylistDraft("playlist-review-draft$normal.json"))
        assertTrue(isSavedPlaylistDraft("playlist-review-draft$guided.json"))
        assertFalse(isSavedPlaylistDraft("playlist-review-draft$guided.json.other"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun guideCannotUseUnscopedDraftStorage() {
        playlistDraftSuffix(null, attemptA)
    }
}
