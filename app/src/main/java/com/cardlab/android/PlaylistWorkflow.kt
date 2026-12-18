package com.cardlab.android

import com.cardlab.android.tutorial.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import coil.compose.AsyncImage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip

/** Session draft; the owner may retain it in a ViewModel across screen recreation.
 * Do not persist candidate references containing credentials or expiring URLs.
 */
internal data class PendingVideoSearch(val expected: PlaylistReview, val index: Int, val original: String,
    val startedAt: Long, var leftApp: Boolean = false)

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
    var unavailableProviders by mutableStateOf<Set<String>>(emptySet())
    internal var pendingFileAssignment: Pair<PlaylistReview, Int>? = null
    internal var pendingVideoSearch: PendingVideoSearch? = null
    var artwork by mutableStateOf<String?>(null)
    internal var videoGeneration by mutableStateOf(0L)
        private set
    internal var videoPaused = false
    private var videoResults by mutableStateOf<Map<VideoTrackKey, PublicVideoLookup>>(emptyMap())

    internal fun videoResult(row: TrackReview): PublicVideoLookup? = videoResults[row.track.videoKey()] ?: row.videoLookup

    internal fun applyVideoResult(generation: Long, track: ImportedTrack, result: PublicVideoLookup) {
        if (generation == videoGeneration && review?.rows.orEmpty().any {
            it.track.videoKey() == track.videoKey() && it.canDiscoverVideo(retry = true, result = videoResult(it))
        }) videoResults = videoResults + (track.videoKey() to result)
    }

    internal fun draftWithVideos(): PlaylistReview? = review?.let { current ->
        current.copy(rows = current.rows.map { row ->
            if (row.videoEdited || row.videoLink != null) row else row.copy(videoLookup = videoResult(row))
        })
    }

    internal fun resetVideoDiscovery() {
        videoGeneration++
        videoPaused = false
        videoResults = emptyMap()
    }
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
    /** Add local suggestions without changing previously selected recordings or decisions.
     * Pending remote searches remain pending; a local match is not remote search completion. */
    internal fun applyLocalMatches(expected: PlaylistReview, matches: List<List<AudioCandidate>>): Int {
        if (review !== expected) return 0
        require(matches.size == expected.rows.size && alternatives.size == expected.rows.size)
        var added = 0
        val rows = expected.rows.mapIndexed { index, row ->
            if (row.decision != ReviewDecision.UNREVIEWED || row.candidate != null) row
            else {
                val candidate = automaticLocalRecording(row.track, matches[index])
                if (candidate == null) row else {
                    added++
                    row.select(candidate)
                }
            }
        }
        alternatives = alternatives.mapIndexed { index, existing ->
            if (expected.rows[index].decision != ReviewDecision.UNREVIEWED) existing
            else (matches[index] + existing).distinctBy(::reviewRecordingKey)
        }
        review = expected.copy(rows = rows)
        return added
    }

    internal fun removeLocalAlternatives(documents: Set<String>) {
        if (documents.isEmpty()) return
        alternatives = alternatives.map { choices ->
            choices.filterNot { it.origin == AudioOrigin.LOCAL_FILE && audioDocumentKey(it.reference) in documents }
        }
    }

    internal fun assignLocalRecording(expected: PlaylistReview, index: Int, candidate: AudioCandidate): Boolean {
        if (review !== expected || index !in expected.rows.indices || candidate.origin != AudioOrigin.LOCAL_FILE) return false
        if (expected.rows[index].decision != ReviewDecision.UNREVIEWED) return false
        val rows = expected.rows.toMutableList().apply { set(index, get(index).select(candidate)) }
        alternatives = alternatives.toMutableList().apply { set(index, (listOf(candidate) + get(index)).distinctBy(::reviewRecordingKey)) }
        review = expected.copy(rows = rows)
        return true
    }

    fun duplicate(index: Int) {
        val current = review ?: return
        val row = current.rows.getOrNull(index) ?: return
        if (row.candidate == null) return
        val target = index + 1
        alternatives = alternatives.toMutableList().apply { add(target, get(index).toList()) }
        pending = pending.map { if (it >= target) it + 1 else it }.toSet()
        if (index in pending) pending = pending + target
        review = current.copy(rows = current.rows.toMutableList().apply {
            add(target, row.copy(decision = ReviewDecision.UNREVIEWED))
        })
    }

    fun clear() {
        resetVideoDiscovery()
        submittedReview = null
        submissionId = null
        review = null
        alternatives = emptyList()
        pending = emptySet()
        unavailableProviders = emptySet()
        pendingFileAssignment = null
        pendingVideoSearch = null
        importedSpotify = null
        artwork = null
    }
}

/** Engine-owned operations. No authentication or upload implementation in UI. */
enum class PlaylistTextFormat { TEXT, CSV, M3U }

interface PlaylistWorkflowService {
    val persistDrafts: Boolean get() = true
    val automaticRemoteDiscovery: Boolean get() = true
    val supportsIndividualImport: Boolean get() = false
    suspend fun importLocalRecording(uri: String): AudioCandidate = error("Individual import unavailable")
    suspend fun importText(text: String): ImportedPlaylist
    suspend fun importText(text: String, format: PlaylistTextFormat): ImportedPlaylist = importText(text)
    suspend fun matches(track: ImportedTrack): List<AudioCandidate>
    suspend fun search(track: ImportedTrack, retry: Boolean): TrackMatches =
        TrackMatches(0, track, matches(track).map { RankedAudio(it, confidence(track, it) ?: 0, false) }, emptyList())
    suspend fun select(candidate: AudioCandidate): AudioCandidate = candidate
    fun replacementCandidates(): List<AudioCandidate> = emptyList()
    val supportsPublicVideo: Boolean get() = false
    suspend fun findPublicVideo(track: ImportedTrack, retry: Boolean): PublicVideoLookup = PublicVideoLookup()
    fun matchLabel(track: ImportedTrack, candidate: AudioCandidate): String? = null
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaylistWorkflowHost(
    service: PlaylistWorkflowService,
    onSpotify: () -> Unit,
    spotifyPlaylist: ImportedPlaylist?,
    onExit: () -> Unit,
    onJob: (String) -> Unit,
    modifier: Modifier = Modifier,
    session: PlaylistReviewSession = remember { PlaylistReviewSession() },
    draftAccount: String? = null,
    draftGuideAttempt: String? = null,
    onOpenJobs: () -> Unit = {},
    onSettings: (() -> Unit)? = null,
    folderControls: FolderRecordingControls? = null,
    creationSource: String? = null,
    onCreationSourceHandled: () -> Unit = {},
    onStartAudio: () -> Unit = {},
    sourceControls: @Composable (() -> Unit) -> Unit = { _ -> },
    onReviewedTracks: (suspend (PlaylistReview) -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    var review by session::review
    val guide = LocalGuideRuntime.current
    val guideProgress = guide?.progress
    LaunchedEffect(review, guideProgress, draftGuideAttempt) {
        guide?.updateAudioReady(draftGuideAttempt, review?.ready == true)
    }
    var alternatives by session::alternatives
    var input by rememberSaveable { mutableStateOf("") }
    var format by rememberSaveable { mutableStateOf(PlaylistTextFormat.TEXT) }
    var busy by session::busy
    var submitting by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf(false) }
    var missingOnly by rememberSaveable { mutableStateOf(false) }
    var focusReview by rememberSaveable { mutableStateOf(false) }
    var bulkConfirm by remember { mutableStateOf(false) }
    var resetConfirm by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var previewJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var previewGeneration by remember { mutableStateOf(0L) }
    fun stopPreview() {
        previewGeneration++
        previewJob?.cancel()
        previewJob = null
        service.stopPreview()
        previewing = null
    }
    fun togglePreview(index: Int, candidate: AudioCandidate) {
        val playing = index to candidate.reference
        if (previewing == playing) { stopPreview(); return }
        stopPreview()
        previewing = playing
        val generation = previewGeneration
        previewJob = scope.launch {
            try { service.preview(candidate) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = "This recording’s preview is unavailable. Try another recording." }
            finally { if (previewGeneration == generation) previewing = null }
        }
    }
    DisposableEffect(service) { onDispose { stopPreview() } }
    var choosing by remember { mutableStateOf<Int?>(null) }
    var videoRow by remember { mutableStateOf<Int?>(null) }
    var videoPrefill by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var videoFromClipboard by remember { mutableStateOf(false) }
    var videoJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var searchingVideo by remember { mutableStateOf<VideoTrackKey?>(null) }
    var videoProgress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var shareOptions by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(choosing) { if (choosing != null) folderControls?.refresh?.invoke(false) }

    fun startVideoDiscovery(retry: Boolean = false, only: ImportedTrack? = null) {
        if (!service.supportsPublicVideo || videoJob?.isActive == true) return
        val tracks = session.review?.rows.orEmpty().filter { row ->
            (only == null || only.videoKey() == row.track.videoKey()) &&
                row.canDiscoverVideo(retry, session.videoResult(row))
        }.map(TrackReview::track).distinctBy(ImportedTrack::videoKey)
        if (tracks.isEmpty()) return
        val generation = session.videoGeneration
        session.videoPaused = false
        videoProgress = 0 to tracks.size
        videoJob = scope.launch {
            try {
                var done = 0
                discoverPublicVideos(tracks, {
                    searchingVideo = it.videoKey()
                    service.findPublicVideo(it, retry)
                }) { track, result ->
                    session.applyVideoResult(generation, track, result)
                    videoProgress = ++done to tracks.size
                }
            } finally { searchingVideo = null; videoProgress = null }
        }
    }
    var editingName by remember { mutableStateOf(false) }
    var reviewMenu by remember { mutableStateOf(false) }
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
            catch (failure: MyoLimitFailure) { error = failure.limit.message }
            catch (e: Exception) { error = "Could not complete this step. Please try again." }
            finally { busy = false; progress = "" }
        }
    }
    suspend fun discover(indices: List<Int>, retry: Boolean = false) {
        val unavailable = mutableSetOf<String>()
        session.unavailableProviders = emptySet()
        indices.forEachIndexed { position, index ->
            val row = requireNotNull(review).rows[index]
            progress = "Finding recordings ${position + 1} of ${indices.size}"
            val result = service.search(row.track, retry)
            unavailable.addAll(result.failures.map { it.provider })
            session.unavailableProviders = unavailable.toSet()
            val found = result.alternatives.map { it.candidate }
            alternatives = alternatives.toMutableList().apply { set(index, (found + get(index)).distinctBy(::reviewRecordingKey)) }
            if (row.candidate == null && found.isNotEmpty()) {
                val selected = service.select(found.first())
                review = requireNotNull(review).let { current ->
                    current.copy(rows = current.rows.toMutableList().apply { set(index, row.select(selected)) })
                }
            }
            if (result.failures.isEmpty()) session.pending = session.pending - index
            else session.pending = session.pending + index
        }
    }
    suspend fun matchLocalFiles() {
        val current = requireNotNull(review)
        val local = service.replacementCandidates().filter { it.origin == AudioOrigin.LOCAL_FILE }
        if (local.isEmpty()) {
            error = "Add local recordings using Audio & artwork first."
            return
        }
        progress = "Matching local recordings…"
        val matches = withContext(Dispatchers.Default) {
            current.rows.map { row ->
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (row.decision == ReviewDecision.UNREVIEWED)
                    localReviewMatches(row.track, local)
                else emptyList()
            }
        }
        val added = session.applyLocalMatches(current, matches)
        error = if (added == 0) "No new unmatched tracks were filled. Check Recordings for alternatives."
            else null
    }
    suspend fun load(playlist: ImportedPlaylist) {
        require(playlist.tracks.isNotEmpty()) { "No tracks" }
        session.resetVideoDiscovery()
        session.artwork = playlist.artwork
        alternatives = List(playlist.tracks.size) { emptyList() }
        session.pending = playlist.tracks.indices.toSet()
        review = PlaylistReview.from(playlist)
        if (service.automaticRemoteDiscovery) discover(playlist.tracks.indices.toList())
        else {
            val local = service.replacementCandidates().filter { it.origin == AudioOrigin.LOCAL_FILE }
            if (local.isNotEmpty()) matchLocalFiles()
            error = null
        }
    }
    val context = LocalContext.current
    val hostView = LocalView.current
    DisposableEffect(hostView, session) {
        val owner = hostView.findViewTreeLifecycleOwner()
        fun resumeVideoSearch() {
            val pending = session.pendingVideoSearch ?: return
            if (!pending.leftApp || !hostView.hasWindowFocus() ||
                owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != true) return
            session.pendingVideoSearch = null
            if (session.review !== pending.expected || session.review?.rows?.getOrNull(pending.index)?.decision != ReviewDecision.UNREVIEWED) return
            val value = if (pending.original.isNotBlank()) pending.original else runCatching {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val description = clipboard.primaryClipDescription
                val copiedAt = description?.timestamp ?: 0L
                if (copiedAt < pending.startedAt || description?.hasMimeType("text/plain") != true) pending.original
                else {
                    val clip = clipboard.primaryClip
                    val raw = clip?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.text?.let { if (it.length <= 4096) it.toString() else null }
                    returnedVideoLink(pending.original, pending.startedAt, copiedAt, raw)
                }
            }.getOrDefault(pending.original)
            videoPrefill = pending.index to value
            videoFromClipboard = pending.original.isBlank() && value.isNotBlank()
            videoRow = pending.index
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> session.pendingVideoSearch?.leftApp = true
                Lifecycle.Event.ON_RESUME -> resumeVideoSearch()
                else -> Unit
            }
        }
        val focus = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            if (focused) resumeVideoSearch()
        }
        val tree = hostView.viewTreeObserver
        tree.addOnWindowFocusChangeListener(focus)
        owner?.lifecycle?.addObserver(observer)
        resumeVideoSearch()
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            if (tree.isAlive) tree.removeOnWindowFocusChangeListener(focus)
        }
    }
    val draftStore = remember(context.applicationContext, draftAccount, draftGuideAttempt) {
        PlaylistDraftStore(context.applicationContext, draftAccount, draftGuideAttempt)
    }
    val persistDrafts = onReviewedTracks == null && (service.persistDrafts || draftAccount != null)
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
    LaunchedEffect(draftReady, creationSource, busy) {
        if (!draftReady || creationSource == null || busy) return@LaunchedEffect
        onCreationSourceHandled()
        if (review == null) {
            if (creationSource == "spotify") onSpotify()
            if (creationSource == "audio") onStartAudio()
        }
    }
    LaunchedEffect(draftReady, review, guideProgress, draftGuideAttempt) {
        if (draftReady && review == null && spotifyPlaylist == null && draftGuideAttempt != null &&
            guide?.recoverMissingSpotifyDraft(draftGuideAttempt) == true) onSpotify()
    }
    val draftSnapshot = session.draftWithVideos()
    LaunchedEffect(session.videoGeneration, draftReady, review != null) {
        videoJob?.let { it.cancel(); it.join() }
        videoJob = null
        if (draftReady && !session.videoPaused) startVideoDiscovery()
    }
    LaunchedEffect(draftSnapshot, session.artwork, draftReady) {
        if (draftReady && persistDrafts) {
            val snapshot = draftSnapshot
            val cover = session.artwork
            try { withContext(Dispatchers.IO) { if (snapshot == null) draftStore.clear() else draftStore.save(snapshot, cover) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = "Review could not be saved for restart." }
        }
    }
    fun openPublicLink(url: String, share: Boolean = false, target: String? = null, rememberNative: Boolean = false, search: Pair<Int, String>? = null) {
        val guideTicket = guide?.ticket()?.takeIf { guide.ownsAttempt(SpotifyGuide.ID, draftGuideAttempt) && it.stepId == "seal" }
        stopPreview()
        // Persist the review before leaving CardLAB, including a newly saved video reference.
        videoRow = null
        runTask {
            val snapshot = review
            if (persistDrafts && snapshot != null) {
                val cover = session.artwork
                val draft = session.draftWithVideos() ?: snapshot
                withContext(Dispatchers.IO) { draftStore.save(draft, cover) }
            }
            val intent = if (share) android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, url)
            } else android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            val chooser = if (share) "Share public video link" else "Open recording link"
            if (search != null && snapshot != null) {
                session.pendingVideoSearch = PendingVideoSearch(snapshot, search.first, search.second, System.currentTimeMillis())
            }
            val opened = if (share) shareVideo(context, intent, target, rememberNative)
            else runCatching { context.startActivity(android.content.Intent.createChooser(intent, chooser)) }.isSuccess
            if (opened && share && target?.let { android.content.ComponentName.unflattenFromString(it)?.packageName in setOf("com.sanshiro.sealex", "com.junkfood.seal") } == true && guideTicket != null) guide?.accept(guideTicket, "seal.opened")
            if (!opened) {
                session.pendingVideoSearch = null
                error = "No app could handle this link."
                if (search != null) { videoPrefill = search; videoRow = search.first }
            }
        }
    }
    var sealLaunchError by remember { mutableStateOf(false) }
    fun launchSeal() {
        runTask {
            sealLaunchError = false
            // Preserve exactly the current review before handing control to another app.
            val snapshot = session.draftWithVideos()
            if (persistDrafts && snapshot != null) {
                val cover = session.artwork
                withContext(Dispatchers.IO) { draftStore.save(snapshot, cover) }
            }
            sealLaunchError = !openSealApp(context)
        }
    }
    val audioLocation = remember(context) { AudioImportLocation(context) }
    val audioPicker = rememberLauncherForActivityResult(RememberedAudioDocument(audioLocation)) { uri ->
        audioLocation.remember(uri)
        val target = session.pendingFileAssignment
        session.pendingFileAssignment = null
        if (uri != null && target != null && review === target.first) runTask {
            progress = "Inspecting selected audio…"
            val candidate = service.importLocalRecording(uri.toString())
            check(session.assignLocalRecording(target.first, target.second, candidate)) { "Review changed" }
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
            session.importedSpotify = spotifyPlaylist
            load(spotifyPlaylist)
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

    Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            TextButton(onClick = onExit, enabled = !busy, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Back") }
            Text(if (review == null) "Create a playlist" else "Review tracks", style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 8.dp).guideTarget(SpotifyGuide.REVIEW))
            if (busy) TextButton(onClick = { job?.cancel() }, enabled = !submitting) { Text("Cancel") }
            else if (onSettings != null) TextButton(onClick = onSettings) { Text("Settings") }
        }
        if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(progress.ifBlank { "Working…" }, style = MaterialTheme.typography.bodySmall)
        }
        val current = review
        if (draftReady) CreationStage(if (current == null) 1 else 2)
        if (current != null) {
            sourceControls(::launchSeal)
            if (sealLaunchError) Text("Seal could not be opened. Check that Seal or SealEx is installed.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (current == null) error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!draftReady) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (current == null) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile("Import from Spotify", "Choose an existing playlist", Mint, onClick = { if (!busy) onSpotify() }, modifier = Modifier.fillMaxWidth())
            ActionTile("Create from audio files", "Choose recordings on this device", Mint, onClick = { if (!busy) onStartAudio() }, modifier = Modifier.fillMaxWidth())
            ActionTile("Import a track list", "Paste track names or playlist text", Butter, onClick = { if (!busy) textImport = true }, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { picker.launch(arrayOf("text/*", "application/vnd.apple.mpegurl", "application/x-mpegurl", "application/octet-stream")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Choose CSV, M3U or text file") }
            sourceControls(::launchSeal)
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
            val focusedIndex = current.rows.indexOfFirst { it.decision == ReviewDecision.UNREVIEWED }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(current.title.ifBlank { "Untitled playlist" }, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                            val summary = reviewCounts(current)
                            Text("${summary.matched} matched · ${summary.unmatched} unmatched", style = MaterialTheme.typography.bodySmall)
                            Text("${summary.approved} approved · ${summary.skipped} skipped", style = MaterialTheme.typography.bodySmall)
                            val missing = current.rows.count { it.decision == ReviewDecision.UNREVIEWED && it.candidate == null }
                            Text("$missing still need audio", style = MaterialTheme.typography.bodySmall)
                        }
                        Box {
                            TextButton(onClick = { reviewMenu = true }, enabled = !busy) { Text("Options") }
                            DropdownMenu(expanded = reviewMenu, onDismissRequest = { reviewMenu = false }) {
                                val retryable = current.rows.indices.filter {
                                    current.rows[it].decision == ReviewDecision.UNREVIEWED &&
                                        (it in session.pending || current.rows[it].candidate == null)
                                }
                                if (service.supportsPublicVideo) DropdownMenuItem(text = { Text("Retry missing video links") },
                                    enabled = videoProgress == null && current.rows.any { it.canDiscoverVideo(true, session.videoResult(it)) },
                                    onClick = { reviewMenu = false; startVideoDiscovery(retry = true) })
                                DropdownMenuItem(text = { Text("Match local recordings only") },
                                    enabled = current.rows.any { it.decision == ReviewDecision.UNREVIEWED },
                                    onClick = { reviewMenu = false; runTask { matchLocalFiles() } })
                                DropdownMenuItem(text = { Text("Retry unmatched or failed") }, enabled = retryable.isNotEmpty(), onClick = {
                                    reviewMenu = false
                                    runTask { discover(retryable, retry = true) }
                                })
                                DropdownMenuItem(text = { Text("Skip unmatched tracks") },
                                    enabled = current.rows.any { it.decision == ReviewDecision.UNREVIEWED && it.candidate == null },
                                    onClick = {
                                        reviewMenu = false
                                        review = current.copy(rows = current.rows.map {
                                            if (it.decision == ReviewDecision.UNREVIEWED && it.candidate == null) it.skip() else it
                                        })
                                    })
                                DropdownMenuItem(text = { Text(if (filter) "Show all tracks" else "Show tracks needing review") },
                                    onClick = { filter = !filter; missingOnly = false; focusReview = false; reviewMenu = false })
                                DropdownMenuItem(text = { Text("Edit playlist name") }, onClick = { editingName = true; reviewMenu = false })
                                DropdownMenuItem(text = { Text("Playlist jobs") }, onClick = { reviewMenu = false; onOpenJobs() })
                                DropdownMenuItem(text = { Text("Start a new playlist") }, onClick = { discard = true; reviewMenu = false })
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { bulkConfirm = true }, enabled = !busy && current.rows.any(::eligibleForBulkApproval),
                            modifier = Modifier.weight(1f)) { Text("Approve matches") }
                        OutlinedButton(onClick = {
                            stopPreview()
                            review = review?.let(::skipRemainingTracks)
                        }, enabled = !busy && current.rows.any { it.decision == ReviewDecision.UNREVIEWED },
                            modifier = Modifier.weight(1f)) { Text("Skip remaining") }
                    }
                    TextButton(onClick = { resetConfirm = true },
                        enabled = !busy && current.rows.any { it.decision != ReviewDecision.UNREVIEWED }) { Text("Reset decisions") }
                    FilterChip(selected = focusReview, enabled = !busy, onClick = {
                        focusReview = !focusReview
                        filter = false
                        missingOnly = false
                    }, label = { Text(if (focusReview) "Focus review on" else "Focus review") })
                    if (focusReview) {
                        val remaining = current.rows.count { it.decision == ReviewDecision.UNREVIEWED }
                        Text(if (remaining == 0) "Review complete. Turn off Focus review to revisit tracks."
                            else "$remaining tracks left to review. Approve or skip to advance.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        FilterChip(selected = missingOnly, onClick = { missingOnly = !missingOnly; filter = false; focusReview = false }, label = { Text("Missing audio only") })
                        if (missingOnly && current.rows.none { it.decision == ReviewDecision.UNREVIEWED && it.candidate == null }) Text("All remaining tracks have audio", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    if (session.unavailableProviders.isNotEmpty()) Text(
                        "Unavailable during search: ${session.unavailableProviders.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall)
                    val videoFailures = current.rows.filter { it.decision == ReviewDecision.UNREVIEWED && !it.videoEdited && it.videoLink == null }
                        .mapNotNull { session.videoResult(it)?.takeIf { result -> result.failed } }
                    if (videoFailures.isNotEmpty()) {
                        val notices = videoFailures.map { it.status?.label ?: "Video provider unavailable" }.distinct()
                        Text(notices.joinToString(". ") + ". Manual video search remains available; check YouTube video search in Settings.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
                itemsIndexed(current.rows) { index, row ->
                    if ((!focusReview || index == focusedIndex) && (!filter || row.decision == ReviewDecision.UNREVIEWED) &&
                        (!missingOnly || (row.decision == ReviewDecision.UNREVIEWED && row.candidate == null))) {
                        val candidate = row.candidate
                        val video = session.videoResult(row)
                        val link = row.videoLink ?: video?.matchedLink?.takeUnless { row.videoEdited }
                        val edit = { videoPrefill = null; videoFromClipboard = false; videoRow = index }
                        var trackMenu by remember { mutableStateOf(false) }
                        val reviewed = row.decision != ReviewDecision.UNREVIEWED
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                            containerColor = if (reviewed) MaterialTheme.colorScheme.surface
                                else MaterialTheme.colorScheme.surfaceContainerLow)) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                val localArtwork = rememberLocalTrackArtwork(context, candidate)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.Top) {
                                    val artwork = row.track.reviewArtworkUrl ?: service.artwork(row.track)
                                    if (localArtwork != null || artwork != null) {
                                        AsyncImage(model = artwork ?: localArtwork, contentDescription = null,
                                            modifier = Modifier.size(38.dp).clip(RoundedCornerShape(7.dp)))
                                    } else Surface(color = Butter, contentColor = Ink, shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.size(38.dp)) {
                                        Box(contentAlignment = androidx.compose.ui.Alignment.Center) { Text("♫") }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text("${index + 1}. ${row.track.title}", style = MaterialTheme.typography.titleSmall)
                                        if (row.track.artists.isNotEmpty()) Text(row.track.artists.joinToString(", "),
                                            style = MaterialTheme.typography.bodySmall)
                                        val status = when {
                                            row.decision == ReviewDecision.SKIPPED -> "Skipped"
                                            row.decision == ReviewDecision.APPROVED -> "Approved · audio ready"
                                            candidate != null -> "Audio matched"
                                            link != null -> if (row.videoEdited) "Video selected · needs audio" else "Video matched · needs audio"
                                            searchingVideo == row.track.videoKey() -> "Searching for video…"
                                            !service.automaticRemoteDiscovery && index in session.pending -> "Needs audio"
                                            index in session.pending -> "Search pending"
                                            else -> "No recording found"
                                        }
                                        Text(status, style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Box {
                                        IconButton(onClick = { trackMenu = true }, enabled = !busy,
                                            modifier = Modifier.size(48.dp).semantics { contentDescription = "More track actions" }) {
                                            Text("⋮", style = MaterialTheme.typography.titleLarge)
                                        }
                                        DropdownMenu(expanded = trackMenu, onDismissRequest = { trackMenu = false }) {
                                            DropdownMenuItem(text = { Text(if (candidate == null) "Assign recording" else "Change recording") },
                                                onClick = { trackMenu = false; choosing = index })
                                            if (candidate != null && service.canPreview(candidate)) {
                                                DropdownMenuItem(text = { Text(if (previewing == (index to candidate.reference)) "Stop preview" else "Preview") },
                                                    onClick = { trackMenu = false; togglePreview(index, candidate) })
                                            }
                                            if (localArtwork != null && candidate != null && candidate.origin == AudioOrigin.LOCAL_FILE) {
                                                DropdownMenuItem(text = { Text(if (session.artwork == candidate.reference)
                                                    "Selected as playlist cover" else "Use track artwork as cover") },
                                                    enabled = session.artwork != candidate.reference,
                                                    onClick = { trackMenu = false; session.artwork = candidate.reference })
                                            }
                                            if (link != null) {
                                                DropdownMenuItem(text = { Text("Open video") }, onClick = { trackMenu = false; openPublicLink(link) })
                                                DropdownMenuItem(text = { Text("Change match") }, onClick = { trackMenu = false; edit() })
                                                DropdownMenuItem(text = { Text("Share options") }, onClick = { trackMenu = false; shareOptions = link })
                                            }
                                            DropdownMenuItem(text = { Text("Duplicate track") }, enabled = candidate != null,
                                                onClick = { trackMenu = false; stopPreview(); session.duplicate(index) })
                                            DropdownMenuItem(text = { Text("Move up") }, enabled = index > 0, onClick = { trackMenu = false; move(index, index - 1) })
                                            DropdownMenuItem(text = { Text("Move down") }, enabled = index < current.rows.lastIndex, onClick = { trackMenu = false; move(index, index + 1) })
                                        }
                                    }
                                }
                                if (candidate != null && row.decision != ReviewDecision.SKIPPED) {
                                    if (candidate.title != row.track.title) Text(candidate.title, style = MaterialTheme.typography.bodySmall)
                                    Text(recordingDetails(candidate), style = MaterialTheme.typography.bodySmall)
                                    if (!reviewed) {
                                        val match = listOfNotNull(service.matchLabel(row.track, candidate),
                                            service.confidence(row.track, candidate)?.let { "$it/100" }).joinToString(" · ")
                                        if (match.isNotBlank()) Text(match, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                    Row(Modifier.weight(1f).toggleable(
                                        value = row.decision == ReviewDecision.APPROVED,
                                        enabled = !busy && candidate != null, role = Role.Checkbox,
                                        onValueChange = { checked -> change(index, if (checked) row.approve() else row.copy(decision = ReviewDecision.UNREVIEWED)) }
                                    ).heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Checkbox(checked = row.decision == ReviewDecision.APPROVED, onCheckedChange = null,
                                            enabled = !busy && candidate != null)
                                        Text("Approve", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Row(Modifier.weight(1f).toggleable(
                                        value = row.decision == ReviewDecision.SKIPPED,
                                        enabled = !busy, role = Role.Checkbox,
                                        onValueChange = { checked -> change(index, if (checked) row.skip() else row.copy(decision = ReviewDecision.UNREVIEWED)) }
                                    ).heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                        Checkbox(checked = row.decision == ReviewDecision.SKIPPED, onCheckedChange = null, enabled = !busy)
                                        Text("Skip", Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                if (!reviewed) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (link != null) {
                                            Box(Modifier.guideTarget(SpotifyGuide.SEAL + "." + index)) {
                                                ShareVideoButton(enabled = !busy) { recipient ->
                                                    if (recipient == null) shareOptions = link else openPublicLink(link, share = true, target = recipient)
                                                }
                                            }
                                        } else {
                                            TextButton(onClick = edit, enabled = !busy,
                                                contentPadding = PaddingValues(horizontal = 8.dp)) {
                                                Text(if (!video?.suggestions.isNullOrEmpty() && !row.videoEdited)
                                                    "Review suggested matches" else "Find video")
                                            }
                                        }
                                        TextButton(onClick = { choosing = index }, enabled = !busy,
                                            contentPadding = PaddingValues(horizontal = 8.dp)) {
                                            Text(if (candidate == null) "Assign recording" else "Change recording")
                                        }
                                    }
                                    if (link == null && candidate == null) {
                                        val diagnostic = video?.takeUnless { it.failed && it.suggestions.isEmpty() }
                                            ?.diagnostic?.takeUnless { row.videoEdited }
                                        if (!diagnostic.isNullOrBlank()) Text(diagnostic, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val limit = myoShapeIssue(current.title, current.rows.count { it.decision == ReviewDecision.APPROVED }, allowEmpty = true)
            limit?.let { Text(it.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = {
                if (guide?.ownsAttempt(SpotifyGuide.ID, draftGuideAttempt) == true && guideProgress?.stepId == "audio") {
                    guide.updateAudioReady(draftGuideAttempt, current.ready)
                    guide.confirmAudioReady()
                }
                confirm = true
            }, enabled = !busy && current.ready && limit == null, modifier = Modifier.fillMaxWidth().guideTarget(SpotifyGuide.SUBMIT)) { Text(if (onReviewedTracks == null) "Review and create" else "Add approved tracks") }
        }
    }
    val openUri = androidx.compose.ui.platform.LocalUriHandler.current
    videoRow?.let { index ->
        val row = review?.rows?.getOrNull(index)
        if (row != null) {
            val video = session.videoResult(row)
            val effective = row.videoLink ?: video?.matchedLink?.takeUnless { row.videoEdited }
            var link by remember(index, videoPrefill) {
                mutableStateOf(videoPrefill?.takeIf { it.first == index }?.second ?: effective.orEmpty())
            }
            val parsed = canonicalYoutubeVideo(link)
            fun saveLink(value: String?) {
                val latest = review?.rows?.getOrNull(index)?.takeIf { it.track == row.track } ?: return
                change(index, latest.copy(videoLink = value, videoEdited = true))
                videoRow = null
            }
            AlertDialog(onDismissRequest = { videoRow = null }, title = { Text(row.track.title) },
                text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("A public video link opens separately. Choose an audio recording before approving this track.")
                    if (searchingVideo == row.track.videoKey()) Text("Searching for video…")
                    else if (!row.videoEdited) {
                        video?.diagnostic?.let { Text(it) }
                        if (!video?.suggestions.isNullOrEmpty()) video?.status?.let { Text(it.label) }
                    }
                    video?.suggestions.orEmpty().forEach { suggestion ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text(listOf(suggestion.title, suggestion.artist).filter(String::isNotBlank).joinToString(" · "),
                                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { openPublicLink(suggestion.url) }) { Text("Open") }
                            TextButton(onClick = { saveLink(suggestion.url) }) { Text("Use link") }
                        }
                    }
                    if (service.supportsPublicVideo && row.canDiscoverVideo(true, video)) TextButton(
                        enabled = videoProgress == null, onClick = { startVideoDiscovery(retry = true, only = row.track) }) { Text("Look up matches") }
                    OutlinedButton(onClick = { openPublicLink(youtubeSearchLink(row.track), search = index to link) },
                        modifier = Modifier.fillMaxWidth()) { Text("Search YouTube") }
                    OutlinedTextField(link, { link = it.take(4096); videoFromClipboard = false },
                        label = { Text("Public video link") }, singleLine = true)
                    if (videoFromClipboard) Text("Copied video link filled in. Check it before saving.", style = MaterialTheme.typography.bodySmall)
                    if (link.isNotBlank() && parsed == null) Text("Enter a valid YouTube watch or share link.")
                } }, confirmButton = { TextButton(enabled = parsed != null || (link.isBlank() && effective != null), onClick = { saveLink(parsed) }) {
                    Text(if (link.isBlank() && effective != null) "Remove link" else "Save")
                } }, dismissButton = { TextButton(onClick = { videoRow = null }) { Text("Close") } })
        }
    }
    shareOptions?.let { url ->
        PublicVideoShareDialog(url, onDismiss = { shareOptions = null }) { target, rememberNative ->
            shareOptions = null
            openPublicLink(url, share = true, target = target, rememberNative = rememberNative)
        }
    }
    choosing?.let { index ->
        val row = review?.rows?.getOrNull(index)
        val choices = recordingChoices(
            service.replacementCandidates(), row?.candidate, alternatives.getOrNull(index).orEmpty()
        )
        fun closeChooser() { stopPreview(); choosing = null }
        AlertDialog(onDismissRequest = { closeChooser() }, title = { Text("Assign recording") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    folderControls?.let { controls ->
                        item {
                            OutlinedButton(enabled = !busy && !controls.refreshing, modifier = Modifier.fillMaxWidth(),
                                onClick = { if (controls.configured) controls.refresh(true) else controls.chooseFolder() }) {
                                Text(if (controls.refreshing) "Refreshing folder…" else if (controls.configured) "Refresh folder" else "Choose audio folder")
                            }
                            controls.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                    if (service.supportsIndividualImport && row?.decision == ReviewDecision.UNREVIEWED) item {
                        OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                            val snapshot = review ?: return@OutlinedButton
                            closeChooser()
                            session.pendingFileAssignment = snapshot to index
                            audioPicker.launch(arrayOf("audio/*"))
                        }) { Text("Browse other files") }
                    }
                    if (choices.isEmpty()) item { Text("No imported recordings available. Choose a file for this track, or use the playlist import button to match multiple tracks.") }
                    itemsIndexed(choices) { _, candidate ->
                        Column {
                            Text(candidate.title, style = MaterialTheme.typography.titleSmall)
                            Text(recordingDetails(candidate), style = MaterialTheme.typography.bodySmall)
                            row?.track?.let { service.matchLabel(it, candidate) }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            Row {
                                if (service.canPreview(candidate)) TextButton(onClick = { togglePreview(index, candidate) }) {
                                    Text(if (previewing == (index to candidate.reference)) "Stop preview" else "Preview")
                                }
                                candidate.provenance?.page?.let { page ->
                                    TextButton(onClick = {
                                        stopPreview()
                                        runCatching { openUri.openUri(page) }
                                    }) { Text("Source") }
                                }
                                TextButton(onClick = {
                                    closeChooser()
                                    runTask {
                                        val selected = service.select(candidate)
                                        review?.rows?.getOrNull(index)?.let { change(index, it.select(selected)) }
                                    }
                                }) { Text("Select") }
                            }
                        }
                    }
                    error?.let { failure -> item { Text(failure, color = MaterialTheme.colorScheme.error) } }
                }
            }, confirmButton = { TextButton(onClick = { closeChooser() }) { Text("Close") } })
    }
    if (editingName) {
        var name by remember { mutableStateOf(review?.title.orEmpty()) }
        AlertDialog(onDismissRequest = { editingName = false }, title = { Text("Playlist name") },
            text = { OutlinedTextField(name, { name = it.take(MYO_TITLE_MAX) }, singleLine = true) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = {
                review = review?.copy(title = name.trim())
                editingName = false
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editingName = false }) { Text("Cancel") } })
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Discard this review?") }, text = { Text("Your current selections and approvals will be lost.") }, confirmButton = { TextButton(onClick = { stopPreview(); session.clear(); session.importedSpotify = spotifyPlaylist; discard = false }) { Text("Discard") } }, dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } })
    if (resetConfirm) AlertDialog(onDismissRequest = { resetConfirm = false },
        title = { Text("Reset review decisions?") },
        text = { Text("All tracks will need review again. Assigned recordings and video links will be kept.") },
        confirmButton = { TextButton(onClick = {
            stopPreview()
            review = review?.let(::resetReviewDecisions)
            resetConfirm = false
        }) { Text("Reset decisions") } },
        dismissButton = { TextButton(onClick = { resetConfirm = false }) { Text("Cancel") } })
    if (bulkConfirm) AlertDialog(onDismissRequest = { bulkConfirm = false },
        title = { Text("Approve suggested recordings?") },
        text = { Text("Only probable and exact matches will be approved. Review alternatives and uncertain matches individually.") },
        confirmButton = { TextButton(onClick = {
            stopPreview()
            review = review?.let { current -> current.copy(rows = current.rows.map {
                if (eligibleForBulkApproval(it)) it.approve() else it
            }) }
            bulkConfirm = false
        }) { Text("Approve suggestions") } },
        dismissButton = { TextButton(onClick = { bulkConfirm = false }) { Text("Cancel") } })
    if (confirm) {
        val current = review
        if (current != null) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text(if (onReviewedTracks == null) "Create ${current.title}?" else "Add approved tracks?") },
            text = { Text("${current.approvedAudio().size} approved recordings will be submitted for processing. Skipped tracks will not be included.") },
            confirmButton = { TextButton(onClick = {
                confirm = false
                runTask {
                    submitting = true
                    try {
                        if (onReviewedTracks != null) {
                            progress = "Preparing approved tracks…"
                            stopPreview()
                            onReviewedTracks(session.draftWithVideos() ?: current)
                            return@runTask
                        }
                        progress = "Submitting playlist…"
                        val proposed = session.submissionFor(current, session.artwork)
                        val durableReview = session.draftWithVideos() ?: current
                        val submission = if (draftAccount == null) proposed else withContext(Dispatchers.IO) {
                            draftStore.reserveSubmission(durableReview, proposed, session.artwork)
                        }
                        val guideTicket = guide?.ticket()?.takeIf { guide.ownsAttempt(SpotifyGuide.ID, draftGuideAttempt) && it.stepId == "submit" }
                        val id = service.submit(current, session.artwork, submission)
                        if (guideTicket != null) guide?.acceptSubmission(guideTicket, id)
                        session.clear()
                        if (persistDrafts) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { draftStore.clear() }
                        onJob(id)
                    } finally { submitting = false }
                }
            }) { Text("Submit") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep editing") } })
    }
}


internal data class ReviewCounts(val matched: Int, val unmatched: Int, val approved: Int, val skipped: Int)

internal fun reviewCounts(review: PlaylistReview) = ReviewCounts(
    review.rows.count { it.candidate != null && it.decision != ReviewDecision.SKIPPED },
    review.rows.count { it.candidate == null && it.decision == ReviewDecision.UNREVIEWED },
    review.rows.count { it.decision == ReviewDecision.APPROVED },
    review.rows.count { it.decision == ReviewDecision.SKIPPED }
)

internal fun skipRemainingTracks(review: PlaylistReview): PlaylistReview =
    review.copy(rows = review.rows.map { if (it.decision == ReviewDecision.UNREVIEWED) it.skip() else it })

internal fun resetReviewDecisions(review: PlaylistReview): PlaylistReview =
    review.copy(rows = review.rows.map { it.copy(decision = ReviewDecision.UNREVIEWED) })

internal fun eligibleForBulkApproval(row: TrackReview): Boolean =
    row.decision == ReviewDecision.UNREVIEWED && row.candidate?.let {
        AudioMatcher.score(row.track, it).match in setOf(RecordingMatch.EXACT, RecordingMatch.PROBABLE)
    } == true

internal fun recordingChoices(
    recordingsInImportOrder: List<AudioCandidate>,
    selected: AudioCandidate?,
    alternatives: List<AudioCandidate>
): List<AudioCandidate> =
    (recordingsInImportOrder.asReversed() + listOfNotNull(selected) + alternatives).distinctBy(::reviewRecordingKey)

private fun reviewRecordingKey(candidate: AudioCandidate): String =
    if (candidate.origin == AudioOrigin.LOCAL_FILE) audioDocumentKey(candidate.reference)
    else if (permittedAudioStorageKey(candidate.reference) == null)
        "approved-audio:" + opaqueAudioId(candidate.reference)
    else candidate.reference

private fun recordingDetails(candidate: AudioCandidate): String = buildList {
    if (candidate.artists.isNotEmpty()) add(candidate.artists.joinToString(", "))
    candidate.durationMs?.let { val seconds = it / 1000; add("%d:%02d".format(seconds / 60, seconds % 60)) }
    candidate.provenance?.let { add(it.source); add(it.permission) } ?: add("Your recordings")
}.joinToString(" · ")
