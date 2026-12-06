package com.cardlab.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.StateFlow

/** The Spotify adapter publishes a selection only after all metadata has been retrieved. */
interface PlaylistFlowSpotifySource : SpotifyBrowserSource {
    val selectedPlaylist: StateFlow<ImportedPlaylist?>
    fun clearSelection()
}

/** Retain session in the owning activity ViewModel when configuration changes must preserve review. */
@Composable
fun PlaylistFlowScreen(
    workflow: PlaylistWorkflowService,
    spotify: PlaylistFlowSpotifySource,
    jobs: PlaylistJobsUiSource,
    session: PlaylistReviewSession,
    onExit: () -> Unit,
    onWriteCard: (String) -> Unit,
    onDesignCard: (String) -> Unit,
    modifier: Modifier = Modifier,
    draftAccount: String? = null
) {
    var page by session::page
    BackHandler(enabled = !session.busy) {
        if (page == "review") onExit() else page = "review"
    }
    val selection by spotify.selectedPlaylist.collectAsState()
    LaunchedEffect(selection, page) {
        if (page == "spotify" && selection != null) page = "review"
    }
    Column(modifier.fillMaxSize()) {
        when (page) {
            "spotify" -> SpotifyPlaylistScreen(spotify, onBack = { page = "review" }, modifier = Modifier.weight(1f))
            "jobs" -> PlaylistJobsScreen(jobs, onBack = { page = "review" }, onWriteCard = onWriteCard,
                onDesignCard = onDesignCard, modifier = Modifier.weight(1f))
            else -> {
                PlaylistWorkflowHost(workflow, onSpotify = {
                    spotify.clearSelection()
                    page = "spotify"
                }, spotifyPlaylist = selection, onExit = onExit, onJob = {
                    spotify.clearSelection()
                    page = "jobs"
                }, modifier = Modifier.weight(1f), session = session, draftAccount = draftAccount, onOpenJobs = { page = "jobs" })
                if (session.review == null) OutlinedButton(onClick = { page = "jobs" }, enabled = !session.busy, modifier = Modifier.fillMaxWidth()) { Text("View playlist jobs") }
            }
        }
    }
}
