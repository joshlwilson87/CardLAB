package com.cardlab.android

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavigationTest {
    @Test fun verifiedPlaylistAndStudioReturnToTheOriginatingJobsPath() {
        val jobs = AppNavigation().select(AppPage.CreateHub).open(AppPage.Podcasts).open(AppPage.Jobs)
        val details = jobs.open(AppPage.PlaylistDetail)
        val studio = details.open(AppPage.Studio)
        assertEquals(details, studio.back())
        assertEquals(jobs, details.back())
        assertEquals(AppPage.Podcasts, jobs.back().current)
        assertEquals(AppPage.CreateHub, jobs.back().back().current)
    }

    @Test fun settingsAndRestorationKeepTheSelectedWorkflowPath() {
        val details = AppNavigation().select(AppPage.Library).open(AppPage.PlaylistDetail)
        val settings = AppNavigation.restore(details.open(AppPage.Settings).save())
        assertTrue(settings.contains(AppPage.PlaylistDetail))
        assertEquals(details, settings.back())
        assertEquals(AppPage.Library, settings.back().back().current)
    }

    @Test fun changingTabsClearsThePreviousPathAndBackReturnsHome() {
        val review = AppNavigation().open(AppPage.CreateHub).open(AppPage.Review)
        val cards = review.select(AppPage.Cards)
        assertFalse(cards.contains(AppPage.Review))
        assertEquals(AppPage.Home, cards.back().current)
        assertFalse(cards.back().canGoBack)
    }

    @Test fun sameRouteDoesNotDuplicateAndUnknownSavedRoutesFallBackHome() {
        val jobs = AppNavigation().open(AppPage.Jobs)
        assertEquals(jobs, jobs.open(AppPage.Jobs))
        assertEquals(AppPage.Home, AppNavigation.restore(listOf("unknown")).current)
    }

    @Test fun jobAndLibraryDetailsOfferTheSameCardActionsForTheCurrentPlaylist() {
        val playlist = Playlist("Ab123", "A playlist", null, null)
        val fromLibrary = AppNavigation().select(AppPage.Library).open(AppPage.PlaylistDetail)
        val fromJob = AppNavigation().select(AppPage.CreateHub).open(AppPage.Jobs).open(AppPage.PlaylistDetail)
        assertEquals(fromLibrary.current, fromJob.current)
        assertEquals(AppPage.Library, fromLibrary.back().current)
        assertEquals(AppPage.Jobs, fromJob.back().current)
        val library = listOf(playlist)
        for (entry in listOf(fromLibrary, fromJob)) {
            assertEquals(AppPage.PlaylistDetail, entry.current)
            val actions = playlistCardActions(playlist.id, true, library)
            assertTrue(actions.canUseDonor)
            assertNotNull(actions.directPayload)
            assertArrayEquals(com.cardlab.android.nfc.Payload.candidate(playlist.id), actions.directPayload)
            assertFalse(playlistCardActions(playlist.id, true, emptyList()).canUseDonor)
            assertNull(playlistCardActions(playlist.id, false, library).directPayload)
        }
        val longId = playlist.copy(id = "A".repeat(34))
        assertTrue(playlistCardActions(longId.id, true, listOf(longId)).canUseDonor)
        assertNull(playlistCardActions(longId.id, true, listOf(longId)).directPayload)
    }

    @Test fun playlistHistoryOnlyIncludesWritesWithTheSamePlaylistId() {
        val associated = WriteEntry("Old playlist name", "playlist-id", 1, "Donor copy")
        val other = WriteEntry("Playlist", "other-id", 2, "Donor copy")
        val unlinked = WriteEntry("Playlist", null, 3, "Donor copy")
        assertEquals(listOf(associated), verifiedPlaylistWrites(listOf(other, unlinked, associated), "playlist-id"))
    }
}
