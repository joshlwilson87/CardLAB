package com.cardlab.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** Temporary review; never restores or submits the creation draft. */
@Composable
internal fun PlaylistEditSpotifyDialog(owner: PlaylistAccountSession, complete: (PlaylistReview?) -> Unit) {
    val spotify = owner.spotify
    val session = remember(owner) { PlaylistReviewSession() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        spotify.authorizationResult(it.data)
    }
    DisposableEffect(owner, launcher) {
        spotify.cancelSelectionRequest()
        owner.launchSpotify = { launcher.launch(it) }
        onDispose {
            owner.launchSpotify = null
            spotify.cancelSelectionRequest()
            owner.workflow.stopPreview()
        }
    }
    val selected by spotify.selectedPlaylist.collectAsState()
    val pending by spotify.pendingImport.collectAsState()
    Dialog(onDismissRequest = { if (!session.busy) complete(null) },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                if (selected == null) {
                    SpotifyPlaylistScreen(spotify, { complete(null) })
                } else {
                    PlaylistWorkflowHost(owner.workflow, onSpotify = { spotify.clearSelection(); session.clear() },
                        spotifyPlaylist = selected, onExit = { complete(null) }, onJob = {},
                        session = session, onReviewedTracks = { complete(it) })
                }
            }
        }
    }
    pending?.let { imported ->
        val missing = imported.rows.filter { it.track == null }
        AlertDialog(onDismissRequest = spotify::rejectImport,
            title = { Text("Import from Spotify") },
            text = { Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                Text("${imported.rows.size - missing.size} available tracks; ${missing.size} unavailable.")
                missing.forEach { Text("Track ${it.position + 1}: ${it.unavailableReason ?: "Unavailable"}") }
                Text("Unavailable tracks will be excluded. Audio and artwork are not transferred from Spotify.")
            } },
            confirmButton = { TextButton(onClick = spotify::acceptImport) { Text("Import available tracks") } },
            dismissButton = { TextButton(onClick = spotify::rejectImport) { Text("Cancel") } })
    }
}
