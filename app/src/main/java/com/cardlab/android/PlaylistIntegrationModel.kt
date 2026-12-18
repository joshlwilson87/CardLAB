package com.cardlab.android

import android.content.Context
import android.os.SystemClock
import android.provider.DocumentsContract
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Review and Spotify callback ownership outlive the composition and activity recreation. */
class PlaylistIntegrationModel : ViewModel() {
    private var watching = false
    var active by mutableStateOf<PlaylistAccountSession?>(null)
        private set

    fun attach(app: CardLabApp) {
        if (watching) return
        watching = true
        viewModelScope.launch {
            app.yoto.processingAccount.collect { account ->
                if (active?.account != account) {
                    active?.close()
                    active = account?.let { PlaylistAccountSession(app, it, viewModelScope) }
                }
            }
        }
    }

    override fun onCleared() {
        active?.close()
    }
}

class PlaylistAccountSession(
    private val app: CardLabApp,
    val account: String,
    parentScope: CoroutineScope
) : AutoCloseable {
    private val lifetime = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + lifetime)
    private val catalog = app.getSharedPreferences("private_playlist_recordings", Context.MODE_PRIVATE)
    private val userCatalogStore = SessionStore(app, "discovery_catalog_$account")
    private var userCatalog: AuthorizedAudioCatalog? = null
    var catalogEnabled by mutableStateOf(catalog.getBoolean("$account:catalog", true))
        private set
    var commonsEnabled by mutableStateOf(catalog.getBoolean("$account:commons", true))
        private set
    var archiveEnabled by mutableStateOf(catalog.getBoolean("$account:archive", true))
        private set
    private val commons = CachedRecordingDiscovery(CommonsRecordingDiscovery(RecordingMetadataHttp()::get))
    private val archive = CachedRecordingDiscovery(ArchiveRecordingDiscovery(RecordingMetadataHttp()::get))
    private val remotePreview = RemoteRecordingPreview()

    fun setDiscoverySources(commons: Boolean, archive: Boolean, permittedCatalog: Boolean) {
        commonsEnabled = commons
        archiveEnabled = archive
        catalogEnabled = permittedCatalog
        catalog.edit().putBoolean("$account:commons", commons).putBoolean("$account:archive", archive)
            .putBoolean("$account:catalog", permittedCatalog).apply()
    }

    // The ordinary draft stays in its original owner and store. Each guide
    // attempt gets a different review, even while a previous draft is unfinished.
    val review = PlaylistReviewSession()
    private val guidedReviews = mutableMapOf<String, PlaylistReviewSession>()
    var reviewAttemptId by mutableStateOf<String?>(null)
        private set
    val currentReview: PlaylistReviewSession
        get() = reviewAttemptId?.let { guidedReviews.getValue(it) } ?: review

    fun selectReviewAttempt(attemptId: String?) {
        if (attemptId == reviewAttemptId) return
        require(attemptId == null || attemptId.matches(Regex("[a-f0-9]{32}")))
        // Never accept a pending ordinary Spotify import into a new guide (or
        // vice versa). Account authorization and cached playlist list remain.
        spotify.cancelSelectionRequest()
        if (attemptId != null) guidedReviews.getOrPut(attemptId) { PlaylistReviewSession() }
        reviewAttemptId = attemptId
    }

    fun activeReviewReferences(): Set<String> {
        val sessions = listOf(review) + guidedReviews.values
        check(!importing && sessions.none { it.busy })
        return sessions.flatMap { session ->
            session.review?.rows.orEmpty().mapNotNull { it.candidate?.reference } + listOfNotNull(session.artwork)
        }.toSet()
    }
    var candidates by mutableStateOf(emptyList<AudioCandidate>())
        private set
    var importing by mutableStateOf(true)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var launchSpotify: ((Intent) -> Unit)? = null
    val spotify = SpotifyBrowserAdapter(SpotifyImportService(app, account), scope) {
        requireNotNull(launchSpotify) { "Open the Spotify screen to sign in." }.invoke(it)
    }
    val workflow = PlaylistWorkflowAdapter(
        {
            PlaylistDiscovery(buildList {
                add(DiscoveryProvider("Your recordings", LocalAudioDiscovery(candidates)))
                if (commonsEnabled) add(DiscoveryProvider("Wikimedia Commons", commons))
                if (archiveEnabled) add(DiscoveryProvider("Internet Archive", archive))
                if (catalogEnabled) userCatalog?.let { add(DiscoveryProvider("Permitted catalog", it)) }
            }, providerTimeoutMs = 24_000)
        },
        AudioPreview(app),
        register = ::retainRecording,
        remoteSample = { candidate ->
            val available = withContext(Dispatchers.IO) {
                check(app.yoto.processingAccount.value == account)
                if (permittedAudioStorageKey(candidate.reference) != null) {
                    app.playlistProcessing.permittedAudio.resolve(account, candidate.reference)
                } else candidate.reference.takeIf { candidate.provenance != null }
            }
            remotePreview.fetch(requireNotNull(available?.toHttpUrlOrNull()), candidate.provenance)
        },
        previewDirectory = app.cacheDir,
        replacements = { candidates },
        individualImport = ::importIndividualRecording,
        publicVideoLookup = { track, retry -> YouTubeVideoLinks.find(app, track, retry) }
    ) { collection, submissionId -> app.playlistProcessing.submission.submit(account, collection, submissionId) }

    init {
        scope.launch {
            try {
                val uris = withContext(Dispatchers.IO) {
                    val saved = JSONArray(catalog.getString(account, "[]"))
                    List(saved.length()) { Uri.parse(saved.getString(it)) }.filter {
                        AudioPicker.hasReadGrant(app, it)
                    }
                }
                candidates = LocalAudioCatalog(app).inspect(uris).candidates.distinctBy { audioDocumentKey(it.reference) }
                userCatalog = withContext(Dispatchers.IO) {
                    userCatalogStore.load()?.let { AuthorizedAudioCatalog.parse(it, permissionConfirmed = true) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Saved audio access could not be restored. Select the files again."
            } finally {
                importing = false
                scheduleFolderRefresh()
            }
        }
    }

    private suspend fun importIndividualRecording(reference: String): AudioCandidate {
        val uri = Uri.parse(reference)
        require(uri.scheme == "content")
        check(!importing && app.yoto.processingAccount.value == account)
        importing = true
        try {
            withContext(Dispatchers.IO) { AudioPicker.retain(app, uri) }
            val candidate = LocalAudioCatalog(app).inspect(listOf(uri)).candidates.singleOrNull() ?: throw MissingAudioGrant()
            check(app.yoto.processingAccount.value == account)
            val document = audioDocumentKey(candidate.reference)
            val updated = candidates.filterNot { audioDocumentKey(it.reference) == document } + candidate
            val refs = updated.filter { it.origin == AudioOrigin.LOCAL_FILE }.map(AudioCandidate::reference)
            withContext(Dispatchers.IO) {
                check(catalog.edit().putString(account, JSONArray(refs).toString()).commit())
            }
            check(app.yoto.processingAccount.value == account)
            candidates = updated
            return candidate
        } finally { importing = false }
    }

    var refreshingFolder by mutableStateOf(false)
        private set
    var folderStatus by mutableStateOf<String?>(null)
        private set
    private var inspectedTree: Uri? = null
    private var folderInspection = emptyMap<String, FolderAudioFile>()
    private var lastFolderRefresh = 0L

    private var scheduledFolderRefresh: Job? = null

    internal fun scheduleFolderRefresh(session: PlaylistReviewSession = currentReview) {
        val folder = AudioImportFolder(app, account)
        if (folder.selected() == null) return
        scheduledFolderRefresh?.cancel()
        scheduledFolderRefresh = scope.launch {
            delay(350)
            snapshotFlow { importing || session.busy }.first { !it }
            refreshFolder(folder, explicit = false, session = session)
        }
    }

    internal fun refreshFolder(folder: AudioImportFolder, explicit: Boolean,
                               session: PlaylistReviewSession = currentReview) {
        val tree = folder.selected() ?: return
        if (importing || session.busy || session.pendingFileAssignment != null) return
        val now = SystemClock.elapsedRealtime()
        if (!explicit && inspectedTree == tree && now - lastFolderRefresh < 5_000L) return
        importing = true
        refreshingFolder = true
        scope.launch {
            try {
                check(app.yoto.processingAccount.value == account)
                val files = folder.scan()
                val before = if (inspectedTree == tree) folderInspection else emptyMap()
                val changed = changedFolderAudio(files, before, System.currentTimeMillis(), explicit)
                val inspected = LocalAudioCatalog(app).inspect(changed.sortedBy { it.modified }.map { Uri.parse(it.reference) })
                    .candidates.filter { it.durationMs != 0L }
                check(app.yoto.processingAccount.value == account && folder.selected() == tree)
                val present = files.map(FolderAudioFile::key).toSet()
                val currentKeys = candidates.map { audioDocumentKey(it.reference) }.toSet()
                val next = inspected.associateBy { audioDocumentKey(it.reference) }
                val checked = changed.map(FolderAudioFile::key).toSet()
                val treeId = DocumentsContract.getTreeDocumentId(tree)
                val deleted = candidates.filter { candidate ->
                    val uri = Uri.parse(candidate.reference)
                    uri.authority == tree.authority && DocumentsContract.isTreeUri(uri) &&
                        runCatching { DocumentsContract.getTreeDocumentId(uri) == treeId }.getOrDefault(false) &&
                        audioDocumentKey(candidate.reference) !in present
                }.map { audioDocumentKey(it.reference) }.toSet() + (before.keys - present)
                val updated = candidates.filterNot { audioDocumentKey(it.reference) in checked || audioDocumentKey(it.reference) in deleted } +
                    inspected.distinctBy { audioDocumentKey(it.reference) }
                persistRecordings(updated)
                check(app.yoto.processingAccount.value == account && folder.selected() == tree)
                candidates = updated
                session.removeLocalAlternatives(deleted + (checked - next.keys))
                inspectedTree = tree
                lastFolderRefresh = now
                folderInspection = files.filter { entry ->
                    entry.key in next || (entry.key !in checked && before[entry.key] == entry)
                }.associateBy(FolderAudioFile::key)
                val added = inspected.count { audioDocumentKey(it.reference) !in currentKeys }
                val matched = if (inspected.isNotEmpty()) applyImportedMatches(updated, session) else 0
                folderStatus = buildString {
                    append(if (added == 1) "1 new recording found." else "$added new recordings found.")
                    if (matched > 0) append(" $matched tracks filled for review.")
                    if (deleted.isNotEmpty()) append(" ${deleted.size} unavailable recordings removed from the list.")
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (app.yoto.processingAccount.value == account && folder.selected() == tree) {
                    val available = withContext(Dispatchers.IO) {
                        if (AudioPicker.hasReadGrant(app, tree)) null
                        else candidates.filter { AudioPicker.hasReadGrant(app, Uri.parse(it.reference)) }
                    }
                    if (available != null && app.yoto.processingAccount.value == account && folder.selected() == tree) {
                        val retained = available.map { audioDocumentKey(it.reference) }.toSet()
                        session.removeLocalAlternatives(candidates.map { audioDocumentKey(it.reference) }.toSet() - retained)
                        candidates = available
                        folderInspection = emptyMap()
                    }
                    folderStatus = "Could not read the saved folder. Choose it again or browse other files."
                }
            } finally {
                importing = false
                refreshingFolder = false
            }
        }
    }

    private suspend fun persistRecordings(recordings: List<AudioCandidate>) {
        val refs = recordings.filter { it.origin == AudioOrigin.LOCAL_FILE }.map(AudioCandidate::reference)
        withContext(Dispatchers.IO) {
            check(catalog.edit().putString(account, JSONArray(refs).toString()).commit())
        }
    }

    private suspend fun applyImportedMatches(recordings: List<AudioCandidate>, session: PlaylistReviewSession): Int {
        repeat(2) {
            val expected = session.review ?: return 0
            if (session.busy || session.pendingFileAssignment != null) return 0
            val matches = withContext(Dispatchers.Default) {
                expected.rows.map { row ->
                    ensureActive()
                    if (row.decision == ReviewDecision.UNREVIEWED) localReviewMatches(row.track, recordings)
                    else emptyList()
                }
            }
            check(app.yoto.processingAccount.value == account)
            if (session.review === expected && !session.busy && session.pendingFileAssignment == null)
                return session.applyLocalMatches(expected, matches)
        }
        return 0
    }

    fun addRecordings(uris: List<Uri>, create: Boolean, session: PlaylistReviewSession = currentReview) {
        if (importing || session.busy || uris.isEmpty() || (create && session.review != null)) return
        importing = true
        scope.launch {
            try {
                val retained = withContext(Dispatchers.IO) {
                    uris.filter { runCatching { AudioPicker.retain(app, it) }.isSuccess }
                }
                val found = LocalAudioCatalog(app).inspect(retained).candidates
                check(app.yoto.processingAccount.value == account)
                val newDocuments = found.map { audioDocumentKey(it.reference) }.toSet()
                val catalogSnapshot = candidates.filterNot { audioDocumentKey(it.reference) in newDocuments } +
                    found.distinctBy { audioDocumentKey(it.reference) }
                persistRecordings(catalogSnapshot)
                check(app.yoto.processingAccount.value == account)
                candidates = catalogSnapshot
                if (create && found.isNotEmpty()) session.restore(localPlaylistReview(found))
                val added = if (!create && catalogSnapshot.isNotEmpty()) applyImportedMatches(catalogSnapshot, session) else 0
                val omitted = uris.size - found.size
                notice = buildString {
                    append("${found.size} files imported.")
                    if (!create && session.review != null) {
                        if (added > 0) append(" $added tracks filled. Review before approving.")
                        else append(" No empty tracks filled. Check Assign recording for alternatives.")
                    }
                    if (omitted > 0) append(" $omitted files could not be opened.")
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Could not keep access to these audio files."
            } finally {
                importing = false
            }
        }
    }

    fun addPermittedRecording(title: String, url: String, create: Boolean, companion: Boolean = false,
                              session: PlaylistReviewSession = currentReview) {
        if (importing || title.isBlank() || (create && session.review != null)) return
        importing = true
        scope.launch {
            try {
                val reference = withContext(Dispatchers.IO) {
                    check(app.yoto.processingAccount.value == account)
                    if (companion) check(configuredCompanionSigners().isNotEmpty())
                    app.playlistProcessing.permittedAudio.register(account, listOf(url), companion).single()
                }
                check(app.yoto.processingAccount.value == account)
                val candidate = AudioCandidate(title, emptyList(), null, AudioOrigin.AUTHORIZED_DOWNLOAD, reference,
                    provenance = RecordingProvenance(if (companion) "Permitted link · Audio Engine" else "Permitted link", "Permission confirmed when added"))
                candidates = (candidates + candidate).distinctBy { it.reference }
                if (create) session.restore(PlaylistReview(title, listOf(TrackReview(ImportedTrack(title, emptyList(), null), candidate))))
                notice = if (companion) "Audio Engine recording added. The trusted engine must be installed before processing." else "Approved download added. Audio will be fetched when processing starts."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Could not add this audio link. Use a permitted public HTTPS recording."
            } finally {
                importing = false
            }
        }
    }

    private suspend fun retainRecording(candidate: AudioCandidate): AudioCandidate {
        if (candidate.origin == AudioOrigin.LOCAL_FILE || permittedAudioStorageKey(candidate.reference) != null) return candidate
        requireNotNull(candidate.provenance)
        val reference = withContext(Dispatchers.IO) {
            check(app.yoto.processingAccount.value == account)
            app.playlistProcessing.permittedAudio.register(account, listOf(candidate.reference)).single()
        }
        check(app.yoto.processingAccount.value == account)
        return candidate.copy(reference = reference)
    }

    fun importPermittedCatalog(uri: Uri) {
        if (importing || uri.scheme != "content") return
        importing = true
        scope.launch {
            try {
                userCatalog = withContext(Dispatchers.IO) {
                    val text = requireNotNull(app.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val block = CharArray(4096)
                        val out = StringBuilder()
                        while (true) {
                            val count = reader.read(block)
                            if (count < 0) break
                            require(out.length + count <= 1_000_000)
                            out.append(block, 0, count)
                        }
                        out.toString()
                    }
                    val parsed = AuthorizedAudioCatalog.parse(text, permissionConfirmed = true)
                    check(app.yoto.processingAccount.value == account)
                    userCatalogStore.save(text)
                    parsed
                }
                setDiscoverySources(commonsEnabled, archiveEnabled, true)
                notice = "Permitted catalog saved. Search again to include its recordings."
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { notice = "Could not import this catalog. Choose a valid JSON catalog with permission notes." }
            finally { importing = false }
        }
    }

    override fun close() {
        lifetime.cancel()
        spotify.close()
        workflow.stopPreview()
    }
}
