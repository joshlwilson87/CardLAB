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
import coil.compose.AsyncImage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

/** Engine-owned operations. No authentication or upload implementation in UI. */
interface PlaylistWorkflowService {
    suspend fun importText(text: String): ImportedPlaylist
    suspend fun matches(track: ImportedTrack): List<AudioCandidate>
    /** Optional provider metadata; unknown confidence is not inferred by the UI. */
    fun confidence(track: ImportedTrack, candidate: AudioCandidate): Int? = null
    fun artwork(track: ImportedTrack): String? = null
    fun canPreview(candidate: AudioCandidate): Boolean = false
    suspend fun preview(candidate: AudioCandidate) {}
    fun stopPreview() {}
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
    var input by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(false) }
    var bulkConfirm by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(service) { onDispose { service.stopPreview() } }
    var choosing by remember { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var textImport by rememberSaveable { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun runTask(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        service.stopPreview(); previewing = null
        job = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "Could not complete this step. Please try again." }
            finally { busy = false; progress = "" }
        }
    }
    suspend fun load(playlist: ImportedPlaylist) {
        require(playlist.tracks.isNotEmpty()) { "No tracks" }
        val found = playlist.tracks.mapIndexed { index, track ->
            progress = "Finding recordings: ${index + 1} of ${playlist.tracks.size}"
            service.matches(track)
        }
        alternatives = found
        review = PlaylistReview(playlist.title, playlist.tracks.mapIndexed { i, track ->
            TrackReview(track, found[i].firstOrNull())
        })
    }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask {
            val text = withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                    val buffer = CharArray(4096)
                    val result = StringBuilder()
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        require(result.length + count <= 1_000_000) { "Playlist file too large" }
                        result.append(buffer, 0, count)
                    }
                    result.toString()
                }
            }
            input = text
            textImport = true
        }
    }
    LaunchedEffect(spotifyPlaylist) {
        if (spotifyPlaylist != null) runTask { load(spotifyPlaylist) }
    }
    fun change(index: Int, row: TrackReview) {
        service.stopPreview(); previewing = null
        review = review?.let { current ->
            current.copy(rows = current.rows.toMutableList().apply { set(index, row) })
        }
    }
    fun move(index: Int, target: Int) {
        val current = review ?: return
        if (target !in current.rows.indices) return
        service.stopPreview(); previewing = null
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
            OutlinedButton(onClick = { picker.launch(arrayOf("text/*", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/octet-stream")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Choose CSV, M3U or text file") }
            if (textImport) {
                OutlinedTextField(input, { input = it }, label = { Text("Playlist text") }, modifier = Modifier.fillMaxWidth().weight(1f), enabled = !busy)
                Button(onClick = { runTask { load(service.importText(input)) } }, enabled = !busy && input.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Find recordings") }
            }
        } else {
            OutlinedTextField(current.title, { review = current.copy(title = it) }, label = { Text("Playlist name") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            Text("${current.rows.count { it.decision == ReviewDecision.APPROVED }} approved · ${current.rows.count { it.decision == ReviewDecision.UNREVIEWED }} to review")
            OutlinedButton(onClick = { bulkConfirm = true }, enabled = !busy && current.rows.any { it.decision == ReviewDecision.UNREVIEWED && it.candidate != null }, modifier = Modifier.fillMaxWidth()) { Text("Approve suggested recordings") }
            Row {
                Checkbox(checked = filter, onCheckedChange = { filter = it })
                Text("Only tracks needing review", modifier = Modifier.padding(top = 12.dp))
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(current.rows) { index, row ->
                    if (!filter || row.decision == ReviewDecision.UNREVIEWED) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    val artwork = service.artwork(row.track)
                                    if (artwork != null) AsyncImage(model = artwork, contentDescription = null, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)))
                                    else Surface(color = Butter, contentColor = Ink, shape = RoundedCornerShape(10.dp), modifier = Modifier.size(56.dp)) {
                                        Box(contentAlignment = androidx.compose.ui.Alignment.Center) { Text("♫") }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("${index + 1}. ${row.track.title}", style = MaterialTheme.typography.titleMedium)
                                        Text(row.track.artists.joinToString(", "))
                                    }
                                }
                                row.candidate?.let { candidate ->
                                    val score = service.confidence(row.track, candidate)?.coerceIn(0, 100)
                                    Text(score?.let { "Match confidence: $it%" } ?: "Match confidence unavailable", style = MaterialTheme.typography.bodySmall)
                                    if (service.canPreview(candidate)) OutlinedButton(onClick = {
                                        if (previewing == index) { service.stopPreview(); previewing = null }
                                        else {
                                            service.stopPreview()
                                            previewing = index
                                            scope.launch {
                                                try { service.preview(candidate) }
                                                catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { error = "Preview unavailable." }
                                                finally { if (previewing == index) previewing = null }
                                            }
                                        }
                                    }, enabled = !busy) { Text(if (previewing == index) "Stop preview" else "Preview recording") }
                                }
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
    if (bulkConfirm) AlertDialog(onDismissRequest = { bulkConfirm = false },
        title = { Text("Approve suggested recordings?") },
        text = { Text("This approves every unreviewed track with a suggested recording, including alternatives. Tracks without a recording still need your attention.") },
        confirmButton = { TextButton(onClick = {
            review = review?.let { current -> current.copy(rows = current.rows.map {
                if (it.decision == ReviewDecision.UNREVIEWED && it.candidate != null) it.approve() else it
            }) }
            bulkConfirm = false
        }) { Text("Approve suggestions") } },
        dismissButton = { TextButton(onClick = { bulkConfirm = false }) { Text("Cancel") } })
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
