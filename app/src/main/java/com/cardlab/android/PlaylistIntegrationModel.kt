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
        { PlaylistDiscovery(listOf(DiscoveryProvider("Local audio", LocalAudioDiscovery(candidates)))) },
        AudioPreview(app)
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
                candidates = LocalAudioCatalog(app).inspect(uris).candidates
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Saved audio access could not be restored. Select the files again."
            } finally {
                importing = false
            }
        }
    }

    fun addRecordings(uris: List<Uri>, create: Boolean) {
        if (importing || uris.isEmpty() || (create && review.review != null)) return
        importing = true
        scope.launch {
            try {
                val retained = withContext(Dispatchers.IO) {
                    uris.filter { runCatching { AudioPicker.retain(app, it) }.isSuccess }
                }
                val found = LocalAudioCatalog(app).inspect(retained).candidates
                candidates = (candidates + found).distinctBy { it.reference }
                val refs = candidates.filter { it.origin == AudioOrigin.LOCAL_FILE }.map(AudioCandidate::reference)
                withContext(Dispatchers.IO) {
                    check(catalog.edit().putString(account, JSONArray(refs).toString()).commit())
                }
                if (create && found.isNotEmpty()) {
                    review.restore(localPlaylistReview(found))
                }
                val omitted = uris.size - found.size
                notice = if (omitted == 0) "${candidates.size} local recordings available."
                    else "$omitted selected files could not be opened with persistent access."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Could not keep access to these audio files."
            } finally {
                importing = false
            }
        }
    }

    fun addPermittedRecording(title: String, url: String, create: Boolean) {
        if (importing || title.isBlank() || (create && review.review != null)) return
        importing = true
        scope.launch {
            try {
                val reference = withContext(Dispatchers.IO) {
                    app.playlistProcessing.permittedAudio.register(account, listOf(url)).single()
                }
                check(app.yoto.processingAccount.value == account)
                val candidate = AudioCandidate(title, emptyList(), null, AudioOrigin.AUTHORIZED_DOWNLOAD, reference)
                candidates = (candidates + candidate).distinctBy { it.reference }
                if (create) review.restore(PlaylistReview(title, listOf(TrackReview(ImportedTrack(title, emptyList(), null), candidate))))
                notice = "Approved download added. Audio will be fetched when processing starts."
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                notice = "Could not add this audio link. Use a permitted public HTTPS recording."
            } finally {
                importing = false
            }
        }
    }

    override fun close() {
        lifetime.cancel()
        spotify.close()
        workflow.stopPreview()
    }
}
