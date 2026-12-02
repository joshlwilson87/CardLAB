package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Engine-owned operations. No authentication or upload implementation in UI. */
interface PlaylistWorkflowService {
    suspend fun importText(text: String): ImportedPlaylist
    suspend fun matches(track: ImportedTrack): List<AudioCandidate>
    suspend fun submit(title: String, audio: List<AudioCandidate>): String
}

@Composable
fun PlaylistWorkflowHost(
    service: PlaylistWorkflowService,
    onSpotify: () -> Unit,
    spotifyPlaylist: ImportedPlaylist?,
    onExit: () -> Unit,
    onJob: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var review by remember { mutableStateOf<PlaylistReview?>(null) }
    var alternatives by remember { mutableStateOf<List<List<AudioCandidate>>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var textImport by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun runTask(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        job = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "Could not complete this step. Please try again." }
            finally { busy = false; progress = "" }
        }
    }
    suspend fun load(playlist: ImportedPlaylist) {
        val found = playlist.tracks.mapIndexed { index, track ->
            progress = "Finding recordings: ${index + 1} of ${playlist.tracks.size}"
            service.matches(track)
        }
        alternatives = found
        review = PlaylistReview(playlist.title, playlist.tracks.mapIndexed { i, track ->
            TrackReview(track, found[i].firstOrNull())
        })
    }
    LaunchedEffect(spotifyPlaylist) {
        if (spotifyPlaylist != null) runTask { load(spotifyPlaylist) }
    }
    fun change(index: Int, row: TrackReview) {
        review = review?.let { current ->
            current.copy(rows = current.rows.toMutableList().apply { set(index, row) })
        }
    }
    fun move(index: Int, target: Int) {
        val current = review ?: return
        if (target !in current.rows.indices) return
        review = current.copy(rows = current.rows.toMutableList().apply { add(target, removeAt(index)) })
        alternatives = alternatives.toMutableList().apply { add(target, removeAt(index)) }
    }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = onExit, enabled = !busy) { Text("Back to CardLAB") }
        Text("Create a playlist", style = MaterialTheme.typography.headlineMedium)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress.ifBlank { "Working…" })
            OutlinedButton(onClick = { job?.cancel() }) { Text("Cancel") }
        }
        val current = review
        if (current == null) {
            ActionTile("Spotify", "Choose an existing playlist", Mint, onClick = { if (!busy) onSpotify() }, modifier = Modifier.fillMaxWidth())
            ActionTile("Import a list", "Paste track names or playlist text", Butter, onClick = { if (!busy) textImport = true }, modifier = Modifier.fillMaxWidth())
            if (textImport) {
                OutlinedTextField(input, { input = it }, label = { Text("Playlist text") }, modifier = Modifier.fillMaxWidth().weight(1f), enabled = !busy)
                Button(onClick = { runTask { load(service.importText(input)) } }, enabled = !busy && input.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Find recordings") }
            }
        } else {
            OutlinedTextField(current.title, { review = current.copy(title = it) }, label = { Text("Playlist name") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            Text("${current.rows.count { it.decision == ReviewDecision.APPROVED }} approved · ${current.rows.count { it.decision == ReviewDecision.UNREVIEWED }} to review")
            Row {
                Checkbox(checked = filter, onCheckedChange = { filter = it })
                Text("Only tracks needing review", modifier = Modifier.padding(top = 12.dp))
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(current.rows) { index, row ->
                    if (!filter || row.decision == ReviewDecision.UNREVIEWED) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("${index + 1}. ${row.track.title}", style = MaterialTheme.typography.titleMedium)
                                Text(row.track.artists.joinToString(", "))
                                Text(row.candidate?.let { "Recording: ${it.title} · ${it.artists.joinToString(", ")}" } ?: "No recording found")
                                Text(when (row.decision) {
                                    ReviewDecision.APPROVED -> "Approved"
                                    ReviewDecision.SKIPPED -> "Skipped"
                                    ReviewDecision.UNREVIEWED -> "Needs review"
                                })
                                Row {
                                    TextButton(onClick = { change(index, row.approve()) }, enabled = !busy && row.candidate != null) { Text("Approve") }
                                    TextButton(onClick = { change(index, row.skip()) }, enabled = !busy) { Text("Skip") }
                                    TextButton(onClick = { choosing = index }, enabled = !busy && alternatives[index].isNotEmpty()) { Text("Recordings") }
                                }
                                Row {
                                    TextButton(onClick = { move(index, index - 1) }, enabled = !busy && index > 0) { Text("Move up") }
                                    TextButton(onClick = { move(index, index + 1) }, enabled = !busy && index < current.rows.lastIndex) { Text("Move down") }
                                }
                            }
                        }
                    }
                }
            }
            Button(onClick = { confirm = true }, enabled = !busy && current.ready && current.title.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Review and create") }
        }
    }
    choosing?.let { index ->
        AlertDialog(onDismissRequest = { choosing = null }, title = { Text("Choose a recording") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(alternatives[index]) { _, candidate ->
                        TextButton(onClick = {
                            review?.rows?.get(index)?.let { change(index, it.select(candidate)) }
                            choosing = null
                        }) { Text(candidate.title + " · " + candidate.artists.joinToString(", ")) }
                    }
                }
            }, confirmButton = { TextButton(onClick = { choosing = null }) { Text("Close") } })
    }
    if (confirm) {
        val current = review
        if (current != null) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Create ${current.title}?") },
            text = { Text("${current.approvedAudio().size} approved recordings will be submitted for processing. Skipped tracks will not be included.") },
            confirmButton = { TextButton(onClick = {
                confirm = false
                runTask { progress = "Submitting playlist…"; onJob(service.submit(current.title, current.approvedAudio())) }
            }) { Text("Submit") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep editing") } })
    }
}
