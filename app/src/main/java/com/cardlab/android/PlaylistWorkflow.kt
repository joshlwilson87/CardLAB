package com.cardlab.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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

/** Session draft; the owner may retain it in a ViewModel across screen recreation.
 * Do not persist candidate references containing credentials or expiring URLs.
 */
class PlaylistReviewSession {
    var page by mutableStateOf("review")
    private var submittedReview: Pair<PlaylistReview, String?>? = null
    private var submissionId: String? = null
    fun submissionFor(review: PlaylistReview, artwork: String?): String {
        val snapshot = review to artwork
        if (submittedReview != snapshot) {
            submittedReview = snapshot
            submissionId = java.util.UUID.randomUUID().toString()
        }
        return requireNotNull(submissionId)
    }
    var busy by mutableStateOf(false)
    var review by mutableStateOf<PlaylistReview?>(null)
    var alternatives by mutableStateOf<List<List<AudioCandidate>>>(emptyList())
    var pending by mutableStateOf<Set<Int>>(emptySet())
    var artwork by mutableStateOf<String?>(null)
    fun restore(draft: PlaylistReview) {
        clear()
        alternatives = draft.rows.map { listOfNotNull(it.candidate) }
        pending = draft.rows.indices.filter {
            draft.rows[it].decision == ReviewDecision.UNREVIEWED && draft.rows[it].candidate == null
        }.toSet()
        review = draft
    }
    var importedSpotify by mutableStateOf<ImportedPlaylist?>(null)
    fun move(index: Int, target: Int) {
        val current = review ?: return
        if (index !in current.rows.indices || target !in current.rows.indices || index == target) return
        review = current.copy(rows = current.rows.toMutableList().apply { add(target, removeAt(index)) })
        alternatives = alternatives.toMutableList().apply { add(target, removeAt(index)) }
        pending = pending.map { when { it == index -> target; index < target && it in (index + 1)..target -> it - 1; target < index && it in target until index -> it + 1; else -> it } }.toSet()
    }
    fun clear() {
        submittedReview = null
        submissionId = null
        review = null
        alternatives = emptyList()
        pending = emptySet()
        importedSpotify = null
        artwork = null
    }
}

/** Engine-owned operations. No authentication or upload implementation in UI. */
enum class PlaylistTextFormat { TEXT, CSV, M3U }

interface PlaylistWorkflowService {
    val persistDrafts: Boolean get() = true
    suspend fun importText(text: String): ImportedPlaylist
    suspend fun importText(text: String, format: PlaylistTextFormat): ImportedPlaylist = importText(text)
    suspend fun matches(track: ImportedTrack): List<AudioCandidate>
    /** Optional provider metadata; unknown confidence is not inferred by the UI. */
    fun confidence(track: ImportedTrack, candidate: AudioCandidate): Int? = null
    fun artwork(track: ImportedTrack): String? = null
    fun canPreview(candidate: AudioCandidate): Boolean = false
    suspend fun preview(candidate: AudioCandidate) {}
    fun stopPreview() {}
    suspend fun submit(title: String, audio: List<AudioCandidate>): String
    suspend fun submit(review: PlaylistReview, artwork: String?): String = submit(review.title, review.approvedAudio())
    suspend fun submit(review: PlaylistReview, artwork: String?, submissionId: String): String = submit(review, artwork)
}

@Composable
fun PlaylistWorkflowHost(
    service: PlaylistWorkflowService,
    onSpotify: () -> Unit,
    spotifyPlaylist: ImportedPlaylist?,
    onExit: () -> Unit,
    onJob: (String) -> Unit,
    modifier: Modifier = Modifier,
    session: PlaylistReviewSession = remember { PlaylistReviewSession() },
    draftAccount: String? = null
) {
    val scope = rememberCoroutineScope()
    var review by session::review
    var alternatives by session::alternatives
    var input by remember { mutableStateOf("") }
    var format by rememberSaveable { mutableStateOf(PlaylistTextFormat.TEXT) }
    var busy by session::busy
    var submitting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf(false) }
    var bulkConfirm by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf<Int?>(null) }
    var previewJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var previewGeneration by remember { mutableStateOf(0L) }
    fun stopPreview() {
        previewGeneration++
        previewJob?.cancel()
        previewJob = null
        service.stopPreview()
        previewing = null
    }
    DisposableEffect(service) { onDispose { stopPreview() } }
    var choosing by remember { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var textImport by rememberSaveable { mutableStateOf(false) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun runTask(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        stopPreview()
        job = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: MissingAudioGrant) { error = "Choose the audio files again to restore read access." }
            catch (e: Exception) { error = "Could not complete this step. Please try again." }
            finally { busy = false; progress = "" }
        }
    }
    suspend fun discover(indices: List<Int>) {
        var failures = 0
        indices.forEachIndexed { position, index ->
            val row = requireNotNull(review).rows[index]
            progress = "Finding recordings: ${position + 1} of ${indices.size}"
            try {
                val found = service.matches(row.track)
                alternatives = alternatives.toMutableList().apply { set(index, found) }
                review = requireNotNull(review).let { current ->
                    current.copy(rows = current.rows.toMutableList().apply {
                        set(index, if (found.isEmpty()) row else row.select(found.first()))
                    })
                }
                session.pending = session.pending - index
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { failures++ }
        }
        if (failures > 0) error = "$failures recording searches failed. Retry them or skip those tracks."
    }
    suspend fun load(playlist: ImportedPlaylist) {
        require(playlist.tracks.isNotEmpty()) { "No tracks" }
        session.artwork = playlist.artwork
        alternatives = List(playlist.tracks.size) { emptyList() }
        session.pending = playlist.tracks.indices.toSet()
        review = PlaylistReview.from(playlist)
        discover(playlist.tracks.indices.toList())
    }
    val context = LocalContext.current
    val draftStore = remember(context.applicationContext, draftAccount) {
        PlaylistDraftStore(context.applicationContext, draftAccount)
    }
    val persistDrafts = service.persistDrafts || draftAccount != null
    var draftReady by remember { mutableStateOf(false) }
    LaunchedEffect(draftStore, session) {
        try {
            if (persistDrafts && review == null && spotifyPlaylist == null) {
                val restored = withContext(Dispatchers.IO) { draftStore.restore() to draftStore.restoreCover() }
                if (restored.first != null && review == null) {
                    session.restore(requireNotNull(restored.first))
                    session.artwork = restored.second
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = "Saved review could not be restored." }
        finally { draftReady = true }
    }
    LaunchedEffect(review, session.artwork, draftReady) {
        if (draftReady && persistDrafts) {
            val snapshot = review
            val cover = session.artwork
            try { withContext(Dispatchers.IO) { if (snapshot == null) draftStore.clear() else draftStore.save(snapshot, cover) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "Review could not be saved for restart." }
        }
    }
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
        if (spotifyPlaylist != null && session.importedSpotify != spotifyPlaylist && review == null) runTask {
            load(spotifyPlaylist)
            session.importedSpotify = spotifyPlaylist
        }
    }
    fun change(index: Int, row: TrackReview) {
        stopPreview()
        review = review?.let { current ->
            current.copy(rows = current.rows.toMutableList().apply { set(index, row) })
        }
    }
    fun move(index: Int, target: Int) {
        val current = review ?: return
        if (target !in current.rows.indices) return
        stopPreview()
        session.move(index, target)
    }

    Column(modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(onClick = onExit, enabled = !busy, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Back") }
            Text(if (review == null) "Create a playlist" else "Review tracks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp))
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress.ifBlank { "Working…" })
            OutlinedButton(onClick = { job?.cancel() }, enabled = !submitting) { Text("Cancel") }
        }
        val current = review
        if (!draftReady) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (current == null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile("Spotify", "Choose an existing playlist", Mint, onClick = { if (!busy) onSpotify() }, modifier = Modifier.fillMaxWidth())
            ActionTile("Import a list", "Paste track names or playlist text", Butter, onClick = { if (!busy) textImport = true }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { picker.launch(arrayOf("text/*", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/octet-stream")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Choose CSV, M3U or text file") }
            if (textImport) {
                Text("Playlist format")
                PlaylistTextFormat.values().forEach { option ->
                    Row(Modifier.fillMaxWidth().toggleable(value = format == option, role = Role.RadioButton, onValueChange = { if (it) format = option })) {
                        RadioButton(selected = format == option, onClick = null)
                        Text(option.name, Modifier.padding(8.dp))
                    }
                }
                OutlinedTextField(input, { input = it }, label = { Text("Playlist text") }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 280.dp), enabled = !busy)
                Button(onClick = { runTask { load(service.importText(input, format)) } }, enabled = !busy && input.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Find recordings") }
            }
            }
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TextButton(onClick = { discard = true }, enabled = !busy) { Text("Start a new playlist") }
            val retryable = current.rows.indices.filter {
                current.rows[it].decision == ReviewDecision.UNREVIEWED &&
                    (it in session.pending || current.rows[it].candidate == null)
            }
            if (retryable.isNotEmpty()) OutlinedButton(onClick = { runTask { discover(retryable) } },
                enabled = !busy) { Text("Retry unmatched searches") }
            OutlinedTextField(current.title, { review = current.copy(title = it) }, label = { Text("Playlist name") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            Text("${current.rows.count { it.decision == ReviewDecision.APPROVED }} approved · ${current.rows.count { it.decision == ReviewDecision.UNREVIEWED }} to review")
            OutlinedButton(onClick = { bulkConfirm = true }, enabled = !busy && current.rows.any { it.decision == ReviewDecision.UNREVIEWED && it.candidate != null }, modifier = Modifier.fillMaxWidth()) { Text("Approve suggested recordings") }
            Row(Modifier.fillMaxWidth().toggleable(value = filter, role = Role.Checkbox, onValueChange = { filter = it })) {
                Checkbox(checked = filter, onCheckedChange = null)
                Text("Only tracks needing review", modifier = Modifier.padding(top = 12.dp))
            }
                    }
                }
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
                                        if (previewing == index) { stopPreview() }
                                        else {
                                            stopPreview()
                                            previewing = index
                                            val generation = previewGeneration
                                            previewJob = scope.launch {
                                                try { service.preview(candidate) }
                                                catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { error = "Preview unavailable." }
                                                finally { if (previewGeneration == generation) previewing = null }
                                            }
                                        }
                                    }, enabled = !busy) { Text(if (previewing == index) "Stop preview" else "Preview recording") }
                                }
                                Text(row.candidate?.let { "Recording: ${it.title} · ${it.artists.joinToString(", ")}" } ?: if (index in session.pending) "Search unfinished" else "No recording found")
                                Text(when (row.decision) {
                                    ReviewDecision.APPROVED -> "Approved"
                                    ReviewDecision.SKIPPED -> "Skipped"
                                    ReviewDecision.UNREVIEWED -> "Needs review"
                                })
                                Column {
                                    TextButton(onClick = { change(index, row.approve()) }, enabled = !busy && row.candidate != null) { Text("Approve") }
                                    TextButton(onClick = { change(index, row.skip()) }, enabled = !busy) { Text("Skip") }
                                    TextButton(onClick = { choosing = index }, enabled = !busy && alternatives[index].isNotEmpty()) { Text("Recordings") }
                                }
                                Column {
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
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Discard this review?") }, text = { Text("Your current selections and approvals will be lost.") }, confirmButton = { TextButton(onClick = { stopPreview(); session.clear(); session.importedSpotify = spotifyPlaylist; discard = false }) { Text("Discard") } }, dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } })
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
                runTask {
                    submitting = true
                    try {
                        progress = "Submitting playlist…"
                        val proposed = session.submissionFor(current, session.artwork)
                        val submission = if (draftAccount == null) proposed else withContext(Dispatchers.IO) {
                            draftStore.reserveSubmission(current, proposed, session.artwork)
                        }
                        val id = service.submit(current, session.artwork, submission)
                        session.clear()
                        if (persistDrafts) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { draftStore.clear() }
                        onJob(id)
                    } finally { submitting = false }
                }
            }) { Text("Submit") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep editing") } })
    }
}
