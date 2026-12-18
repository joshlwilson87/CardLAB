package com.cardlab.android

import com.cardlab.android.tutorial.*
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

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
    val simulated: Boolean = false,
    val canReconcile: Boolean = false
) {
    val canOpenPlaylist: Boolean get() = !simulated && !verifiedPlaylistId.isNullOrBlank() &&
        (phase == PlaylistJobPhase.COMPLETE || phase == PlaylistJobPhase.PARTIAL)
}

/** The engine owns persistence, retries, cancellation and cloud verification. */
interface PlaylistJobsUiSource {
    val jobs: StateFlow<List<PlaylistJobUi>>
    fun retry(id: String)
    fun cancel(id: String)
    fun reconcile(id: String) {}
    fun removeHistory(id: String) {}
    fun automaticCleanupEnabled(): Boolean = false
    suspend fun automaticCleanup(id: String, activeReferences: Set<String>): String = "Cleanup unavailable."
    suspend fun cleanupCount(id: String, activeReferences: Set<String>): Int? = null
    suspend fun confirmCleanup(id: String, activeReferences: Set<String>): String = "Cleanup unavailable."
}

@Composable
fun PlaylistJobsScreen(
    source: PlaylistJobsUiSource,
    onBack: () -> Unit,
    onWriteCard: (String) -> Unit,
    onDesignCard: (String) -> Unit,
    modifier: Modifier = Modifier,
    onSettings: (() -> Unit)? = null,
    activeReferences: (() -> Set<String>)? = null
) {
    val jobs by source.jobs.collectAsState()
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    val trackedJob = guide?.trackedJobId
    LaunchedEffect(jobs, guideProgress, trackedJob) {
        if (trackedJob != null && (guideProgress?.guideId == SpotifyGuide.ID || guideProgress?.guideId == PodcastGuide.ID) && guideProgress?.stepId == "processing" &&
            jobs.any { it.id == trackedJob && it.phase == PlaylistJobPhase.COMPLETE && it.canOpenPlaylist }) {
            guide?.ticket()?.let { guide.accept(it, "job.verified") }
        }
    }
    val context = LocalContext.current
    var canNotify by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }
    var cleanup by remember { mutableStateOf<String?>(null) }
    var cleanupMessage by remember { mutableStateOf<String?>(null) }
    var cleanupCount by remember { mutableStateOf(0) }
    var deleting by remember { mutableStateOf(false) }
    val cleanupScope = rememberCoroutineScope()
    var automaticOffer by remember { mutableStateOf(false) }
    LaunchedEffect(cleanup) {
        val id = cleanup ?: return@LaunchedEffect
        cleanupCount = 0
        cleanupMessage = try {
            val count = source.cleanupCount(id, requireNotNull(activeReferences).invoke())
            cleanupCount = count ?: 0
            if (automaticOffer && cleanupCount > 0 && source.automaticCleanupEnabled()) {
                deleting = true
                try { source.automaticCleanup(id, requireNotNull(activeReferences).invoke()) }
                finally { deleting = false; cleanupCount = 0 }
            } else when (count) {
                null -> "Cleanup unavailable."
                0 -> "No source audio files qualify for cleanup. Files still in use and files from jobs without a saved audio fingerprint are kept."
                else -> "$count source audio files eligible for cleanup. No files have been deleted."
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { "Could not safely check source files." }
    }
    // Only a job observed processing here can use the explicitly enabled automatic cleanup.
    // Historical jobs are only checked on request.
    var observedProcessing by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var offeredCleanup by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    LaunchedEffect(jobs, cleanup, activeReferences != null) {
        if (activeReferences == null) return@LaunchedEffect
        val running = jobs.filter { it.canCancel && !it.simulated }.map { it.id }
        observedProcessing = ArrayList((observedProcessing + running).distinct())
        if (cleanup != null) return@LaunchedEffect
        val finished = jobs.firstOrNull {
            it.id in observedProcessing && it.id !in offeredCleanup &&
                it.phase == PlaylistJobPhase.COMPLETE && it.canOpenPlaylist
        } ?: return@LaunchedEffect
        offeredCleanup = ArrayList(offeredCleanup + finished.id)
        cleanupMessage = null
        automaticOffer = source.automaticCleanupEnabled()
        cleanup = finished.id
    }
    var removal by remember { mutableStateOf<String?>(null) }
    var cancellation by remember { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HubHeader("Playlist jobs", onBack, onSettings)
        if (jobs.any { it.canRetry || it.canCancel || it.canReconcile }) CreationStage(3)
        if (Build.VERSION.SDK_INT >= 33 && !canNotify && jobs.any { it.canRetry || it.canCancel }) {
            TextButton(onClick = { requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                Text("Allow processing notifications")
            }
        }
        if (jobs.isEmpty()) Text("No playlist jobs yet. Your submitted playlists will appear here.")
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(jobs, key = { it.id }) { job ->
                var expandedOverride by rememberSaveable(job.id) { mutableStateOf<Boolean?>(null) }
                val expanded = expandedOverride ?: (job.id == jobs.firstOrNull()?.id || job.canCancel)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { expandedOverride = !expanded }, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(job.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            Text(if (expanded) "Collapse" else "Expand", color = MaterialTheme.colorScheme.primary)
                        }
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
                            if (expanded) LinearProgressIndicator(progress = { done.toFloat() / job.totalTracks }, modifier = Modifier.fillMaxWidth())
                            Text("$done of ${job.totalTracks} tracks processed")
                        }
                        if (expanded) {
                        job.detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                        if (job.canRetry) OutlinedButton(onClick = { source.retry(job.id) }, modifier = Modifier.fillMaxWidth()) { Text(if (job.phase == PlaylistJobPhase.QUEUED) "Start processing" else "Resume processing") }
                        if (job.canReconcile) OutlinedButton(onClick = { source.reconcile(job.id) },
                            modifier = Modifier.fillMaxWidth()) { Text("Check for saved playlist") }
                        if (job.canCancel) OutlinedButton(onClick = { cancellation = job.id }, modifier = Modifier.fillMaxWidth()) { Text("Cancel job") }
                        if (!job.canCancel && !job.canReconcile) OutlinedButton(onClick = { removal = job.id }, modifier = Modifier.fillMaxWidth()) { Text("Remove from history") }
                        if (job.canOpenPlaylist) {
                            if (activeReferences != null && job.phase == PlaylistJobPhase.COMPLETE) OutlinedButton(onClick = { automaticOffer = false; cleanupMessage = null; cleanup = job.id }, modifier = Modifier.fillMaxWidth()) { Text("Check source audio cleanup") }
                            val id = requireNotNull(job.verifiedPlaylistId)
                            Button(onClick = {
                                if (job.id == trackedJob && (guideProgress?.guideId == SpotifyGuide.ID || guideProgress?.guideId == PodcastGuide.ID) && guideProgress?.stepId == "open") {
                                    guide?.ticket()?.let { guide.acceptPlaylist(it, id) }
                                }
                                onWriteCard(id)
                            }, modifier = Modifier.fillMaxWidth().then(
                                if (job.id == trackedJob) Modifier.guideTarget(SpotifyGuide.OPEN) else Modifier
                            )) { Text("Open playlist") }
                            OutlinedButton(onClick = { onDesignCard(id) }, modifier = Modifier.fillMaxWidth()) { Text("Design a card label") }
                        }
                        }
                    }
                }
            }
        }
    }
    cleanup?.let { id ->
        AlertDialog(onDismissRequest = { if (!deleting) cleanup = null }, title = { Text("Source audio cleanup") },
            text = { Text(if (deleting) "Deleting confirmed source files…" else
                (cleanupMessage ?: "Checking saved jobs and drafts…") +
                    if (cleanupCount > 0) "\n\nDelete these original audio files and eligible matching thumbnails permanently? Your Yoto playlist will remain." else "") },
            confirmButton = {
                if (cleanupCount > 0) TextButton(enabled = !deleting, onClick = {
                    deleting = true
                    cleanupScope.launch {
                        try {
                            cleanupMessage = source.confirmCleanup(id, requireNotNull(activeReferences).invoke())
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { cleanupMessage = "Cleanup stopped. Some files may have been deleted; check your folder." }
                        finally { deleting = false; cleanupCount = 0 }
                    }
                }) { Text("Delete $cleanupCount files") }
                else TextButton(enabled = !deleting, onClick = { cleanup = null }) { Text("Close") }
            },
            dismissButton = { if (cleanupCount > 0) TextButton(enabled = !deleting, onClick = { cleanup = null }) { Text("Keep files") } })
    }
    removal?.let { id ->
        AlertDialog(onDismissRequest = { removal = null }, title = { Text("Remove job from history?") },
            text = { Text("This removes the local processing record and its retry information. It does not delete your Yoto playlist, cards or original audio files.") },
            confirmButton = { TextButton(onClick = { removal = null; source.removeHistory(id) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("Keep job") } })
    }
    cancellation?.let { id ->
        AlertDialog(onDismissRequest = { cancellation = null }, title = { Text("Cancel this job?") },
            text = { Text("Processing will stop when possible. Audio already uploaded may remain in your Yoto account.") },
            confirmButton = { TextButton(onClick = { cancellation = null; source.cancel(id) }) { Text("Cancel job") } },
            dismissButton = { TextButton(onClick = { cancellation = null }) { Text("Keep processing") } })
    }
}
