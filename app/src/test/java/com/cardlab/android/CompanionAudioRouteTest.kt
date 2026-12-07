package com.cardlab.android

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class CompanionAudioRouteTest {
    @Test fun approvalNamespacesCannotBeInterchanged() {
        val id = "a".repeat(64)
        assertEquals(id, permittedAudioStorageKey("approved-audio:$id"))
        assertEquals("companion:$id", permittedAudioStorageKey("companion-audio:$id"))
        assertFalse(isCompanionReference("approved-audio:$id"))
        assertTrue(isCompanionReference("companion-audio:$id"))
        assertNull(permittedAudioStorageKey("companion-audio:bad"))
        assertNull(permittedAudioStorageKey("https://archive.org/download/a/b.mp3"))
    }
    @Test fun sourcePolicyRejectsUnsupportedAndCredentialBearingUrls() {
        assertEquals("archive", companionSourceFor("https://archive.org/download/a/b.mp3".toHttpUrl()))
        assertEquals("commons", companionSourceFor("https://upload.wikimedia.org/wikipedia/commons/a/b.ogg".toHttpUrl()))
        for (url in listOf("https://archive.org/details/a", "https://archive.org/download/a/b.mp3?token=x",
            "https://user:secret@archive.org/download/a/b.mp3", "http://archive.org/download/a/b.mp3",
            "https://archive.org.evil.example/download/a/b.mp3", "https://example.org/music.mp3",
            "https://upload.wikimedia.org/other/a.ogg")) {
            assertNull(url, companionSourceFor(url.toHttpUrl()))
        }
    }
}
