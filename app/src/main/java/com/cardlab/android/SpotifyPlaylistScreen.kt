package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.StateFlow
import com.cardlab.android.tutorial.*

data class SpotifyPlaylistChoice(val id: String, val title: String, val artwork: String? = null, val trackCount: Int? = null)
data class SpotifyBrowserState(
    val connected: Boolean = false,
    val busy: Boolean = false,
    val playlists: List<SpotifyPlaylistChoice> = emptyList(),
    val error: String? = null,
    val hasMore: Boolean = false,
    val accountName: String? = null
)

/** Authentication, pagination and metadata retrieval belong to the Spotify engine. */
interface SpotifyBrowserSource {
    val state: StateFlow<SpotifyBrowserState>
    fun connect()
    fun refresh()
    fun loadMore()
    fun select(id: String)
}

@Composable
fun SpotifyPlaylistScreen(source: SpotifyBrowserSource, onBack: () -> Unit, modifier: Modifier = Modifier, onSettings: (() -> Unit)? = null,
                          guideAttemptId: String? = null) {
    val state by source.state.collectAsState()
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    LaunchedEffect(state.connected, guideProgress) {
        if (state.connected && guide?.ownsAttempt(SpotifyGuide.ID, guideAttemptId) == true && guideProgress?.stepId == "spotify") {
            guide?.ticket()?.let { guide.accept(it, "spotify.ready") }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubHeader("Import from Spotify", onBack, onSettings)
        state.accountName?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (!state.connected) {
            ActionTile("Connect Spotify", "Sign in securely to choose your playlists", Mint,
                onClick = { if (!state.busy) source.connect() }, modifier = Modifier.fillMaxWidth().guideTarget(SpotifyGuide.CONNECT))
        } else {
            OutlinedTextField(query, { query = it }, label = { Text("Search loaded playlists") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val filtered = state.playlists.filter { it.title.contains(query, ignoreCase = true) }
            OutlinedButton(onClick = source::refresh, enabled = !state.busy,
                modifier = if (filtered.isEmpty()) Modifier.guideTarget(SpotifyGuide.SELECT) else Modifier) { Text("Refresh playlists") }
            if (!state.busy && filtered.isEmpty()) Text(if (query.isBlank()) "No playlists found." else "No loaded playlists match your search.")
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.id }) { playlist ->
                    Card(onClick = { source.select(playlist.id) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth().guideTarget(SpotifyGuide.SELECT + "." + playlist.id)) {
                        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (playlist.artwork != null) AsyncImage(model = playlist.artwork, contentDescription = null, modifier = Modifier.size(56.dp))
                            else Surface(color = Butter, contentColor = Ink, modifier = Modifier.size(56.dp)) { Box(contentAlignment = androidx.compose.ui.Alignment.Center) { Text("♫") } }
                            Column(Modifier.weight(1f)) {
                                Text(playlist.title, style = MaterialTheme.typography.titleMedium)
                                playlist.trackCount?.let { Text("$it tracks") }
                            }
                        }
                    }
                }
                if (state.hasMore) item {
                    OutlinedButton(onClick = source::loadMore, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) { Text("Load more playlists") }
                }
            }
        }
    }
}
