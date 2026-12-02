package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class PlaylistJobUiTest {
    private val complete = PlaylistJobUi("job", "Family playlist", PlaylistJobPhase.COMPLETE, 2, 2, verifiedPlaylistId = "playlist")

    @Test fun verifiedCompletionCanOpen() {
        assertTrue(complete.canOpenPlaylist)
        assertTrue(complete.copy(phase = PlaylistJobPhase.PARTIAL).canOpenPlaylist)
    }

    @Test fun simulatedOrUnverifiedCompletionCannotOpen() {
        assertFalse(complete.copy(simulated = true).canOpenPlaylist)
        assertFalse(complete.copy(verifiedPlaylistId = null).canOpenPlaylist)
        assertFalse(complete.copy(verifiedPlaylistId = " ").canOpenPlaylist)
    }

    @Test fun unfinishedJobsCannotOpen() {
        PlaylistJobPhase.values().filter { it != PlaylistJobPhase.COMPLETE && it != PlaylistJobPhase.PARTIAL }.forEach {
            assertFalse(complete.copy(phase = it).canOpenPlaylist)
        }
    }
}
