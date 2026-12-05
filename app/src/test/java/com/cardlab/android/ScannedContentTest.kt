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
}
