package com.cardlab.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Review and Spotify callback ownership outlive the composition and activity recreation. */
class PlaylistIntegrationModel : ViewModel() {
    private var watching = false
    var returnPage = "Create"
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

    val review = PlaylistReviewSession()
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
        individualImport = ::importIndividualRecording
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

    fun addRecordings(uris: List<Uri>, create: Boolean) {
        if (importing || review.busy || uris.isEmpty() || (create && review.review != null)) return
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
                candidates = catalogSnapshot
                val refs = catalogSnapshot.filter { it.origin == AudioOrigin.LOCAL_FILE }.map(AudioCandidate::reference)
                withContext(Dispatchers.IO) {
                    check(catalog.edit().putString(account, JSONArray(refs).toString()).commit())
                }
                if (create && found.isNotEmpty()) {
                    review.restore(localPlaylistReview(found))
                }
                var snapshot = review.review
                var added = 0
                var withAlternatives = 0
                var applied = false
                if (!create && catalogSnapshot.isNotEmpty()) {
                    for (attempt in 0..1) {
                        val expected = review.review ?: break
                        snapshot = expected
                        val matches = withContext(Dispatchers.Default) {
                            expected.rows.map { row ->
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                if (row.decision == ReviewDecision.UNREVIEWED) localReviewMatches(row.track, catalogSnapshot)
                                else emptyList()
                            }
                        }
                        check(app.yoto.processingAccount.value == account)
                        if (review.review !== expected) continue
                        added = review.applyLocalMatches(expected, matches)
                        withAlternatives = expected.rows.indices.count { index ->
                            expected.rows[index].candidate == null && matches[index].isNotEmpty() &&
                                review.review?.rows?.get(index)?.candidate == null
                        }
                        applied = true
                        break
                    }
                }
                val missing = snapshot?.rows?.count { it.decision == ReviewDecision.UNREVIEWED && it.candidate == null }
                val omitted = uris.size - found.size
                notice = buildString {
                    append("${found.size} files imported.")
                    if (!create && missing != null) {
                        when {
                            missing == 0 -> append(" No tracks waiting for audio.")
                            !applied && catalogSnapshot.isNotEmpty() -> append(" Review changed during matching. Try Match local recordings.")
                            added > 0 -> append(" $added tracks filled. Review before approving.")
                            withAlternatives == 0 -> append(" No confident matches for tracks still missing audio.")
                        }
                        if (withAlternatives > 0) append(" Check Recordings for $withAlternatives tracks with possible matches.")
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

    fun addPermittedRecording(title: String, url: String, create: Boolean, companion: Boolean = false) {
        if (importing || title.isBlank() || (create && review.review != null)) return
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
                if (create) review.restore(PlaylistReview(title, listOf(TrackReview(ImportedTrack(title, emptyList(), null), candidate))))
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
