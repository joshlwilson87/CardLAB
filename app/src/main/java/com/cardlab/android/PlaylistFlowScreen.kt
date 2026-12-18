package com.cardlab.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.StateFlow
import com.cardlab.android.tutorial.*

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
    session: PlaylistReviewSession,
    onExit: () -> Unit,
    onOpenJobs: () -> Unit,
    modifier: Modifier = Modifier,
    draftAccount: String? = null,
    draftGuideAttempt: String? = null,
    onSettings: (() -> Unit)? = null,
    folderControls: FolderRecordingControls? = null,
    creationSource: String? = null,
    onCreationSourceHandled: () -> Unit = {},
    onStartAudio: () -> Unit = {},
    sourceControls: @Composable (() -> Unit) -> Unit = { _ -> }
) {
    var page by session::page
    BackHandler {
        if (!session.busy) {
            if (page == "spotify") page = "review" else onExit()
        }
    }
    LaunchedEffect(page, creationSource) {
        if (page == "spotify" && creationSource != null) onCreationSourceHandled()
    }
    val selection by spotify.selectedPlaylist.collectAsState()
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    LaunchedEffect(selection, session.review, page, guideProgress) {
        if (guide?.ownsAttempt(SpotifyGuide.ID, draftGuideAttempt) == true &&
            session.review != null && page == "review" && guideProgress?.stepId == "choose") {
            guide?.ticket()?.let { guide.accept(it, "review.ready") }
        }
    }
    LaunchedEffect(selection, page) {
        if (page == "spotify" && selection != null) page = "review"
    }
    Column(modifier.fillMaxSize()) {
        when (page) {
            "spotify" -> SpotifyPlaylistScreen(spotify, onBack = { page = "review" }, modifier = Modifier.weight(1f), onSettings = onSettings, guideAttemptId = draftGuideAttempt)
            else -> {
                PlaylistWorkflowHost(workflow, onSpotify = {
                    spotify.clearSelection()
                    page = "spotify"
                }, spotifyPlaylist = selection, onExit = onExit, onJob = {
                    spotify.clearSelection()
                    onOpenJobs()
                }, modifier = Modifier.weight(1f), session = session, draftAccount = draftAccount, draftGuideAttempt = draftGuideAttempt, onOpenJobs = onOpenJobs, onSettings = onSettings, folderControls = folderControls,
                    creationSource = creationSource, onCreationSourceHandled = onCreationSourceHandled, onStartAudio = onStartAudio, sourceControls = sourceControls)
            }
        }
    }
}
