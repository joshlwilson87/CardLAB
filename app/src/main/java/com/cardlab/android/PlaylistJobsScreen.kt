package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow

enum class PlaylistJobPhase { QUEUED, PREPARING, UPLOADING, TRANSCODING, CREATING, VERIFYING, COMPLETE, PARTIAL, FAILED, CANCELLED }

data class PlaylistJobUi(
    val id: String,
    val title: String,
    val phase: PlaylistJobPhase,
    val completedTracks: Int,
    val totalTracks: Int,
    val detail: String? = null,
    val verifiedPlaylistId: String? = null,
    val canRetry: Boolean = false,
    val canCancel: Boolean = false,
    val simulated: Boolean = false
) {
    val canOpenPlaylist: Boolean get() = !simulated && !verifiedPlaylistId.isNullOrBlank() &&
        (phase == PlaylistJobPhase.COMPLETE || phase == PlaylistJobPhase.PARTIAL)
}

/** The engine owns persistence, retries, cancellation and cloud verification. */
interface PlaylistJobsUiSource {
    val jobs: StateFlow<List<PlaylistJobUi>>
    fun retry(id: String)
    fun cancel(id: String)
}

@Composable
fun PlaylistJobsScreen(
    source: PlaylistJobsUiSource,
    onBack: () -> Unit,
    onWriteCard: (String) -> Unit,
    onDesignCard: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val jobs by source.jobs.collectAsState()
    var cancellation by remember { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("Back") }
        Text("My playlist jobs", style = MaterialTheme.typography.headlineMedium)
        if (jobs.isEmpty()) Text("No playlist jobs yet. Your submitted playlists will appear here.")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(jobs, key = { it.id }) { job ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(job.title, style = MaterialTheme.typography.titleLarge)
                        if (job.simulated) Text("Demo only — no cloud changes", color = MaterialTheme.colorScheme.error)
                        Text(when (job.phase) {
                            PlaylistJobPhase.QUEUED -> "Waiting to start"
                            PlaylistJobPhase.PREPARING -> "Preparing audio"
                            PlaylistJobPhase.UPLOADING -> "Uploading audio"
                            PlaylistJobPhase.TRANSCODING -> "Yoto is processing audio"
                            PlaylistJobPhase.CREATING -> "Creating playlist"
                            PlaylistJobPhase.VERIFYING -> "Checking saved playlist"
                            PlaylistJobPhase.COMPLETE -> if (job.canOpenPlaylist) "Playlist saved and verified" else "Processing finished — cloud save not verified"
                            PlaylistJobPhase.PARTIAL -> "Some tracks could not be included"
                            PlaylistJobPhase.FAILED -> "Could not finish"
                            PlaylistJobPhase.CANCELLED -> "Cancelled"
                        })
                        if (job.totalTracks > 0) {
                            val done = job.completedTracks.coerceIn(0, job.totalTracks)
                            LinearProgressIndicator(progress = done.toFloat() / job.totalTracks, modifier = Modifier.fillMaxWidth())
                            Text("$done of ${job.totalTracks} tracks processed")
                        }
                        job.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        if (job.canRetry) OutlinedButton(onClick = { source.retry(job.id) }, modifier = Modifier.fillMaxWidth()) { Text("Retry") }
                        if (job.canCancel) OutlinedButton(onClick = { cancellation = job.id }, modifier = Modifier.fillMaxWidth()) { Text("Cancel job") }
                        if (job.canOpenPlaylist) {
                            val id = requireNotNull(job.verifiedPlaylistId)
                            Button(onClick = { onWriteCard(id) }, modifier = Modifier.fillMaxWidth()) { Text("Write an NFC card") }
                            OutlinedButton(onClick = { onDesignCard(id) }, modifier = Modifier.fillMaxWidth()) { Text("Design a card label") }
                        }
                    }
                }
            }
        }
    }
    cancellation?.let { id ->
        AlertDialog(onDismissRequest = { cancellation = null }, title = { Text("Cancel this job?") },
            text = { Text("Processing will stop when possible. Audio already uploaded may remain in your Yoto account.") },
            confirmButton = { TextButton(onClick = { cancellation = null; source.cancel(id) }) { Text("Cancel job") } },
            dismissButton = { TextButton(onClick = { cancellation = null }) { Text("Keep processing") } })
    }
}
