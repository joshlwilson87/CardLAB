package com.cardlab.android

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlaylistDiscoveryTest {
    private val track = ImportedTrack("Song", listOf("Artist"), 1000)
    private val candidate = AudioCandidate("Song", track.artists, 1000, AudioOrigin.LOCAL_FILE, "content://audio/1")
    @Test fun duplicatesPreservePositionsAndReuseSuccessfulDiscovery() = runBlocking {
        var calls = 0
        val discovery = PlaylistDiscovery(listOf(DiscoveryProvider("local", AudioDiscovery { calls++; listOf(candidate, candidate) })))
        val rows = discovery.match(ImportedPlaylist("Mix", listOf(track, track)))
        assertEquals(1, calls)
        assertEquals(listOf(0,1), rows.map { it.position })
        assertEquals(1, rows.first().alternatives.size)
        assertEquals(ReviewDecision.UNREVIEWED, rows.first().review().decision)
    }
    @Test fun providerFailureDoesNotDiscardOtherMatches() = runBlocking {
        val discovery = PlaylistDiscovery(listOf(
            DiscoveryProvider("broken", AudioDiscovery { error("private URL") }),
            DiscoveryProvider("local", AudioDiscovery { listOf(candidate) })
        ))
        val row = discovery.match(ImportedPlaylist("Mix", listOf(track))).single()
        assertFalse(row.unmatched)
        assertEquals(listOf(DiscoveryFailure("broken")), row.failures)
    }
    @Test fun slowProviderDoesNotBlockOtherMatches() = runBlocking {
        val discovery = PlaylistDiscovery(listOf(
            DiscoveryProvider("slow", AudioDiscovery { kotlinx.coroutines.delay(10000); emptyList() }),
            DiscoveryProvider("local", AudioDiscovery { listOf(candidate) })
        ), providerTimeoutMs = 200)
        val row = discovery.match(ImportedPlaylist("Mix", listOf(track))).single()
        assertFalse(row.unmatched)
        assertEquals(listOf(DiscoveryFailure("slow")), row.failures)
    }
    @Test fun cacheExpiresAndInvalidatesSnapshots() {
        var now = 0L
        val cache = SpotifyImportCache(100) { now }
        val summary = SpotifyPlaylistSummary("id","Mix",null,"v1")
        val value = SpotifyImport(summary, emptyList())
        cache.put(value)
        assertEquals(value, cache.get(summary))
        now = 100
        assertNull(cache.get(summary))
        cache.put(value)
        assertNull(cache.get(summary.copy(snapshotId = "v2")))
        cache.put(value)
        cache.clear()
        assertNull(cache.get(summary))
    }
}
