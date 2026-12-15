package com.cardlab.android

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** UI-facing session. Own one instance and close when its lifecycle ends. */
class SpotifyImportService(context: Context, accountKey: String? = null) : AutoCloseable {
    private val auth = SpotifyAuth(context, accountKey = accountKey)
    private val cache = SpotifyImportCache()
    private val lock = Mutex()
    private var generation = 0
    private fun client(session: Int) = SpotifyMetadataClient(token = { force ->
        withContext(Dispatchers.Main.immediate) {
            check(session == generation) { "Spotify session changed" }
            suspendCancellableCoroutine { continuation ->
                auth.accessToken(force) { result ->
                    if (continuation.isActive) {
                        if (session != generation) continuation.resumeWithException(IllegalStateException("Spotify session changed"))
                        else result.fold({ continuation.resume(it) }, { continuation.resumeWithException(it) })
                    }
                }
            }
        }
    })
    val connected get() = auth.connected
    fun authorizationIntent(switchAccount: Boolean = false): Intent { generation++; cache.clear(); return auth.authorizationIntent(switchAccount) }
    suspend fun complete(data: Intent?) = withContext(Dispatchers.Main.immediate) {
        generation++
        cache.clear()
        suspendCancellableCoroutine<Unit> { continuation ->
            auth.complete(data) { result ->
                if (continuation.isActive) result.fold(
                    { continuation.resume(Unit) }, { continuation.resumeWithException(it) })
            }
        }
    }
    internal suspend fun accountName() = withContext(Dispatchers.Main.immediate) {
        val session = generation
        client(session).accountName().also { check(session == generation) }
    }
    internal suspend fun podcast(link: SpotifyPodcastLink) = withContext(Dispatchers.Main.immediate) {
        val session = generation
        client(session).podcast(link).also { check(session == generation) { "Spotify session changed" } }
    }
    suspend fun playlists(): List<SpotifyPlaylistSummary> = withContext(Dispatchers.Main.immediate) {
        val session = generation
        val result = client(session).playlists()
        check(session == generation) { "Spotify session changed" }
        result
    }
    suspend fun importPlaylist(summary: SpotifyPlaylistSummary, force: Boolean = false, progress: (Int) -> Unit = {}): SpotifyImport =
        withContext(Dispatchers.Main.immediate) {
            val session = generation
            lock.withLock {
                check(connected && session == generation) { "Spotify session changed" }
                val cached = if (force) null else cache.get(summary)
                if (cached != null) { progress(cached.rows.size); cached }
                else {
                    val result = client(session).importPlaylist(summary) {
                        check(session == generation) { "Spotify session changed" }
                        progress(it)
                    }
                    check(session == generation) { "Spotify session changed" }
                    cache.put(result)
                    result
                }
            }
        }
    fun disconnect() { generation++; cache.clear(); auth.disconnect() }
    override fun close() { generation++; cache.clear(); auth.close() }
}
