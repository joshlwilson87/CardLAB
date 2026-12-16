package com.cardlab.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SpotifyMetadataParserTest {
    @Test fun currentItemShapePreservesMetadata() {
        val json = JSONObject("""{"item":{"id":"abc","name":"Song","type":"track","duration_ms":12345,"artists":[{"name":"A"},{"name":"B"}],"album":{"name":"Album","images":[{"url":"https://example.com/art"}]},"external_ids":{"isrc":"TEST"},"external_urls":{"spotify":"https://open.spotify.com/track/abc"}}}""")
        val row = SpotifyMetadataParser.track(json, 7)
        assertEquals(7, row.position)
        assertEquals(ImportedTrack("Song", listOf("A","B"), 12345L, "abc", album = "Album", isrc = "TEST", reviewArtworkUrl = "https://example.com/art"), row.track)
        assertEquals("Album", row.album)
        assertEquals("TEST", row.isrc)
        assertEquals("https://example.com/art", row.artwork)
        val imported = SpotifyImport(SpotifyPlaylistSummary("id", "Mix", row.artwork, null), listOf(row)).availablePlaylist()
        assertNull(imported.artwork)
        assertEquals(row.artwork, imported.tracks.single().reviewArtworkUrl)
    }
    @Test fun unavailableRowsRetainPosition() {
        val row = SpotifyMetadataParser.track(JSONObject("""{"item":null}"""), 4)
        assertNull(row.track)
        assertEquals(4, row.position)
        assertNotNull(row.unavailableReason)
    }
    @Test fun duplicatesRemainInOrder() {
        val json = JSONObject("""{"item":{"name":"Song","artists":[]}}""")
        val rows = listOf(SpotifyMetadataParser.track(json,0), SpotifyMetadataParser.track(null,1), SpotifyMetadataParser.track(json,2))
        val result = SpotifyImport(SpotifyPlaylistSummary("id","Mix",null,null), rows)
        assertEquals(3, result.rows.size)
        assertEquals(2, result.availablePlaylist().tracks.size)
        assertEquals(result.availablePlaylist().tracks[0], result.availablePlaylist().tracks[1])
    }
}
