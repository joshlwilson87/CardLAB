package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class ScannedContentTest {
    @Test fun onlyAcceptsMetadataForTheExactContentId() {
        val payload = """{"card":{"cardId":"Ab123","title":"My playlist","metadata":{"media":{"duration":90}},"content":{"chapters":[{"title":"First"},{"title":"First"}]}}}"""
        val found = requireNotNull(parseScannedMetadata(payload, "Ab123"))
        assertEquals("My playlist", found.playlist.title)
        assertEquals(90L, found.playlist.seconds)
        assertEquals(listOf("First", "First"), found.chapters)
        assertNull(parseScannedMetadata(payload, "aB123"))
    }
    @Test fun tracklistUsesNestedTracksAndRetainsUntitledPositions() {
        val chapters = org.json.JSONArray()
        repeat(105) { index ->
            chapters.put(org.json.JSONObject().put("title", "Chapter $index"))
        }
        chapters.put(org.json.JSONObject().put("title", "Group").put("tracks", org.json.JSONArray()
            .put(org.json.JSONObject().put("title", "Nested").put("artist", "Artist").put("duration", 90))
            .put(org.json.JSONObject())
            .put(org.json.JSONObject().put("title", "Nested"))))
        val tracks = parseTracklist(org.json.JSONObject().put("chapters", chapters))
        assertEquals(108, tracks.size)
        assertEquals(listOf("Nested", "Untitled track 107", "Nested"), tracks.takeLast(3).map { it.title })
        assertEquals("Artist", tracks[105].artist)
        assertEquals(90L, tracks[105].seconds)
        assertTrue(tracks[106].placeholder)
    }
}
