package com.cardlab.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*

@Composable
internal fun SpotifyConnectionSettings(owner: PlaylistAccountSession) {
    val spotify = owner.spotify
    val state by spotify.state.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        spotify.authorizationResult(it.data)
    }
    DisposableEffect(owner, launcher) {
        owner.launchSpotify = { launcher.launch(it) }
        onDispose { owner.launchSpotify = null }
    }
    LaunchedEffect(owner) { spotify.refreshAccountName() }
    Text(state.accountName?.let { "Spotify · $it" }
        ?: if (state.connected) "Spotify connected" else "Spotify not connected")
    OutlinedButton(
        onClick = { if (state.connected) spotify.switchAccount() else spotify.connect() },
        enabled = !state.busy
    ) { Text(if (state.connected) "Switch Spotify account" else "Connect Spotify") }
    state.error?.let { Text(it) }
}
