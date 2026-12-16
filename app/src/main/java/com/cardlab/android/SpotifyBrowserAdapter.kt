package com.cardlab.android

import android.content.Intent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread owner; retain across configuration changes. */
class SpotifyBrowserAdapter(
    private val service: SpotifyImportService,
    private val scope: CoroutineScope,
    private val launchAuthorization: (Intent) -> Unit
) : PlaylistFlowSpotifySource, AutoCloseable {
    private val mutable = MutableStateFlow(SpotifyBrowserState(connected = service.connected))
    override val state = mutable.asStateFlow()
    private val selection = MutableStateFlow<ImportedPlaylist?>(null)
    override val selectedPlaylist = selection.asStateFlow()
    private val pending = MutableStateFlow<SpotifyImport?>(null)
    val pendingImport = pending.asStateFlow()
    private var summaries = emptyList<SpotifyPlaylistSummary>()
    private var task: Job? = null
    private var authorizing = false

    private fun run(action: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, error = null)
        task = scope.launch(Dispatchers.Main.immediate) {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutable.value = mutable.value.copy(error = "Spotify request failed. Check your connection and account access.") }
            finally { mutable.value = mutable.value.copy(busy = false, connected = service.connected) }
        }
    }
    override fun connect() = authorize(false)

    internal fun switchAccount() = authorize(true)

    private fun authorize(switchAccount: Boolean) {
        if (mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, error = null)
        authorizing = true
        try { launchAuthorization(service.authorizationIntent(switchAccount)) }
        catch (_: Exception) {
            authorizing = false
            mutable.value = mutable.value.copy(busy = false, error = "Could not open Spotify sign-in.")
        }
    }
    fun authorizationResult(data: Intent?) {
        if (!authorizing) return
        authorizing = false
        mutable.value = mutable.value.copy(busy = false)
        run {
            service.complete(data)
            clearSelection()
            summaries = emptyList()
            mutable.value = mutable.value.copy(playlists = emptyList(), accountName = null)
            loadAccountName()
            fetchPlaylists()
        }
    }
    internal fun refreshAccountName() {
        if (service.connected && mutable.value.accountName == null) run { loadAccountName() }
    }

    private suspend fun loadAccountName() {
        val name = try { service.accountName() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        mutable.value = mutable.value.copy(accountName = name)
    }

    internal suspend fun podcast(link: SpotifyPodcastLink) = service.podcast(link)
    private suspend fun fetchPlaylists() {
        summaries = service.playlists()
        mutable.value = mutable.value.copy(playlists = summaries.map {
            SpotifyPlaylistChoice(it.id, it.title, null)
        }, hasMore = false)
    }
    override fun refresh() = run { fetchPlaylists() }
    override fun loadMore() = Unit
    override fun select(id: String) = run {
        val summary = summaries.firstOrNull { it.id == id } ?: error("Unknown playlist")
        val imported = service.importPlaylist(summary)
        currentCoroutineContext().ensureActive()
        pending.value = imported
    }
    /** Host must display unavailable rows and obtain explicit confirmation first. */
    fun acceptImport() {
        val imported = pending.value ?: return
        val playlist = imported.availablePlaylist()
        if (playlist.tracks.isEmpty()) {
            mutable.value = mutable.value.copy(error = "No available tracks in this playlist.")
        } else selection.value = playlist
        pending.value = null
    }
    fun rejectImport() { pending.value = null }
    internal fun cancelSelectionRequest() {
        task?.cancel()
        task = null
        authorizing = false
        mutable.value = mutable.value.copy(busy = false)
        clearSelection()
    }
    override fun clearSelection() { selection.value = null; pending.value = null }
    override fun close() { task?.cancel(); authorizing = false; clearSelection(); service.close() }
}
