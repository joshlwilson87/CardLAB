package com.cardlab.android

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

data class DiscoveryProvider(val name: String, val discovery: AudioDiscovery)
data class DiscoveryFailure(val provider: String)
data class TrackMatches(val position: Int, val track: ImportedTrack, val alternatives: List<RankedAudio>, val failures: List<DiscoveryFailure>) {
    val unmatched get() = alternatives.isEmpty()
    fun review() = TrackReview(track)
}

/** Discovery never approves or downloads audio. Provider failures are isolated per track. */
class PlaylistDiscovery(private val providers: List<DiscoveryProvider>, private val providerTimeoutMs: Long = 30_000) {
    init { require(providerTimeoutMs > 0) }
    suspend fun match(playlist: ImportedPlaylist, retry: Boolean = false, progress: (Int, Int) -> Unit = { _, _ -> }): List<TrackMatches> {
        val results = mutableListOf<TrackMatches>()
        val cache = mutableMapOf<ImportedTrack, Pair<List<RankedAudio>, List<DiscoveryFailure>>>()
        playlist.tracks.forEachIndexed { index, track ->
            coroutineContext.ensureActive()
            val cached = cache[track]
            val found = cached ?: run {
                val results = coroutineScope {
                    providers.map { provider -> async(Dispatchers.Default) {
                        try {
                            withTimeoutOrNull(providerTimeoutMs) {
                                if (retry) provider.discovery.retry(track) else provider.discovery.discover(track)
                            }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    } }.awaitAll()
                }
                val candidates = results.filterNotNull().flatten()
                val failures = providers.zip(results).mapNotNull { (provider, found) ->
                    if (found == null) DiscoveryFailure(provider.name) else null
                }
                val ranked = withContext(Dispatchers.Default) {
                    AudioMatcher.rank(track, candidates.filter { it.reference.isNotBlank() })
                        .distinctBy { it.candidate.origin to it.candidate.reference }
                }
                (ranked to failures.toList()).also { if (failures.isEmpty()) cache[track] = it }
            }
            results.add(TrackMatches(index, track, found.first, found.second))
            progress(index + 1, playlist.tracks.size)
        }
        return results
    }
}

/** Short-lived in-memory cache. Instantiate per authenticated session; clear on account changes. */
class SpotifyImportCache(private val ttlMs: Long = 300_000, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    init { require(ttlMs > 0) }
    private data class Entry(val value: SpotifyImport, val time: Long)
    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > 8
    }
    @Synchronized fun get(summary: SpotifyPlaylistSummary): SpotifyImport? {
        val entry = entries[summary.id] ?: return null
        if (summary.snapshotId == null || summary.snapshotId != entry.value.playlist.snapshotId ||
            clock() - entry.time !in 0 until ttlMs) {
            entries.remove(summary.id)
            return null
        }
        return entry.value.copy(playlist = summary)
    }
    @Synchronized fun put(value: SpotifyImport) {
        if (value.playlist.snapshotId != null) entries[value.playlist.id] = Entry(value, clock())
    }
    @Synchronized fun clear() = entries.clear()
}
