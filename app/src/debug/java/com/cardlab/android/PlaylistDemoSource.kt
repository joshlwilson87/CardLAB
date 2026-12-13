package com.cardlab.android

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Synthetic fixtures only: no network, authentication, playback or cloud writes. */
class PlaylistDemoSource : PlaylistWorkflowService, PlaylistFlowSpotifySource, PlaylistJobsUiSource {
    override val persistDrafts = false
    private val browser = MutableStateFlow(SpotifyBrowserState())
    override val state: StateFlow<SpotifyBrowserState> = browser
    private val selection = MutableStateFlow<ImportedPlaylist?>(null)
    override val selectedPlaylist: StateFlow<ImportedPlaylist?> = selection
    private val queue = MutableStateFlow<List<PlaylistJobUi>>(emptyList())
    override val jobs: StateFlow<List<PlaylistJobUi>> = queue

    override fun connect() { browser.value = SpotifyBrowserState(connected = true); refresh() }
    override fun refresh() {
        browser.value = browser.value.copy(playlists = listOf(
            SpotifyPlaylistChoice("demo", "Demo family favourites", trackCount = 4)
        ))
    }
    override fun loadMore() {}
    override fun select(id: String) {
        if (id == "demo") selection.value = ImportedPlaylist("Demo family favourites", listOf(
            ImportedTrack("Morning song", listOf("Demo artist"), 120000L),
            ImportedTrack("Adventure song", listOf("Demo artist"), 180000L),
            ImportedTrack("Missing recording", listOf("Demo artist"), null),
            ImportedTrack("Morning song", listOf("Demo artist"), 120000L)
        ))
    }
    override fun clearSelection() { selection.value = null }
    override suspend fun importText(text: String): ImportedPlaylist =
        ImportedPlaylist("Demo import", text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .map { ImportedTrack(it, emptyList(), null) }.toList())
    override suspend fun matches(track: ImportedTrack): List<AudioCandidate> {
        if (track.title.contains("missing", ignoreCase = true)) return emptyList()
        return listOf(
            AudioCandidate(track.title, track.artists, track.durationMs, AudioOrigin.LOCAL_FILE, "demo:original"),
            AudioCandidate(track.title + " (alternate)", track.artists, track.durationMs, AudioOrigin.LOCAL_FILE, "demo:alternate")
        )
    }
    override fun confidence(track: ImportedTrack, candidate: AudioCandidate): Int =
        if (candidate.reference == "demo:original") 95 else 72
    override suspend fun submit(title: String, audio: List<AudioCandidate>): String {
        val id = UUID.randomUUID().toString()
        queue.value = listOf(PlaylistJobUi(id, title, PlaylistJobPhase.FAILED, 0, audio.size,
            detail = "Demo submission only. No audio uploaded.", canRetry = true, simulated = true)) + queue.value
        return id
    }
    override fun retry(id: String) {
        queue.value = queue.value.map { if (it.id == id) it.copy(phase = PlaylistJobPhase.COMPLETE,
            completedTracks = it.totalTracks, detail = "Simulated completion only.", canRetry = false) else it }
    }
    override fun cancel(id: String) {
        queue.value = queue.value.map { if (it.id == id) it.copy(phase = PlaylistJobPhase.CANCELLED,
            canCancel = false, canRetry = false) else it }
    }
}

@Composable
fun PlaylistDemoScreen(onExit: () -> Unit) {
    val source = remember { PlaylistDemoSource() }
    val session = remember { PlaylistReviewSession() }
    var showJobs by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Text("DEMO — synthetic data, no cloud changes")
        if (showJobs) PlaylistJobsScreen(source, { showJobs = false }, {}, {}, Modifier.weight(1f))
        else PlaylistFlowScreen(source, source, session, onExit, { showJobs = true }, Modifier.weight(1f))
    }
}
