package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class SourceAudioCleanupTest {
    @Test fun thumbnailMatchesExactStemOnly() {
        assertTrue(matchesCleanupThumbnail("Track.mp3", "Track.webp", "image/webp"))
        assertTrue(matchesCleanupThumbnail("Track.m4a", "Track.JPG", "application/octet-stream"))
        assertFalse(matchesCleanupThumbnail("Track.mp3", "Track 2.jpg", "image/jpeg"))
        assertFalse(matchesCleanupThumbnail("Track.mp3", "cover.jpg", "image/jpeg"))
        assertFalse(matchesCleanupThumbnail("Track.mp3", "Track.jpg", "vnd.android.document/directory"))
        assertFalse(matchesCleanupThumbnail("cover.mp3", "cover.jpg", "image/jpeg"))
    }

    @Test fun sidecarsInUseByOtherAudioOrArtworkAreKept() {
        val source = CleanupFolderChild("audio", "Track.mp3", "audio/mpeg", true, 5000, 12)
        val sidecar = CleanupFolderChild("image", "Track.webp", "image/webp", true, 1024, 12)
        val contents = listOf(source, sidecar)
        assertEquals(listOf(sidecar), cleanupThumbnailCandidates(source, contents, emptySet()))
        assertTrue(cleanupThumbnailCandidates(source, contents, setOf("image")).isEmpty())
        assertTrue(cleanupThumbnailCandidates(source, contents + source.copy(id = "other", name = "TRACK.m4a"), emptySet()).isEmpty())
        assertTrue(cleanupThumbnailCandidates(source, listOf(source, sidecar.copy(modified = 0)), emptySet()).isEmpty())
    }
    @Test fun genericMimeAudioMatchesImporter() {
        assertTrue(isCleanupAudio("application/octet-stream", "Track.MP3"))
        assertTrue(isCleanupAudio("", "Track.m4a"))
        assertTrue(isCleanupAudio("audio/mpeg", "unknown"))
        assertFalse(isCleanupAudio("application/pdf", "receipt.pdf"))
        assertFalse(isCleanupAudio("vnd.android.document/directory", "folder.mp3"))
    }

    @Test fun aliasesMatchOnlySameProviderAndDocument() {
        val direct = "content://provider/document/primary%3ADownload%2FTrack.mp3"
        val tree = "content://provider/tree/primary%3ADownload/document/primary%3ADownload%2FTrack.mp3"
        assertEquals(audioDocumentKey(direct), audioDocumentKey(tree))
        assertNotEquals(audioDocumentKey(direct), audioDocumentKey(tree.replace("provider", "other")))
        assertNotEquals(audioDocumentKey(direct), audioDocumentKey(tree.replace("Track.mp3", "Other.mp3")))
    }

    @Test fun fingerprintUsesRecordingBytesRatherThanFileIdentity() {
        val original = "first recording".byteInputStream().use { cleanupAudioHash(it) }
        assertEquals(64, requireNotNull(original).length)
        assertEquals(original, "first recording".byteInputStream().use { cleanupAudioHash(it) })
        assertNotEquals(original, "other recording".byteInputStream().use { cleanupAudioHash(it) })
        assertNull(ByteArray(0).inputStream().use { cleanupAudioHash(it) })
    }
}
