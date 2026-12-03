package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class ConsolidatedPlaylistTest {
    private fun source(name: String) =
        AudioCandidate(name, emptyList(), 1_000, AudioOrigin.LOCAL_FILE, "content://audio/$name")

    @Test fun localCreationPreservesOrderAndDuplicatesUntilExplicitApproval() {
        val draft = localPlaylistReview(listOf(source("First"), source("Second"), source("First")))
        assertEquals(listOf("First", "Second", "First"), draft.rows.map { it.track.title })
        assertFalse(draft.ready)
        val approved = draft.copy(rows = draft.rows.map { it.approve() })
        assertEquals(listOf(0, 1, 2), AudioCollection.from(approved).items.map { it.occurrence })
        assertEquals(approved.rows[0].candidate, approved.rows[2].candidate)
    }

    @Test fun submissionFingerprintRetainsOrderAndIsolatesAccounts() {
        val draft = localPlaylistReview(listOf(source("First"), source("Second")))
        val review = draft.copy(rows = draft.rows.map { it.approve() })
        val fingerprint = playlistSubmissionFingerprint(review, "account-a")
        assertEquals(fingerprint, playlistSubmissionFingerprint(review.copy(), "account-a"))
        assertNotEquals(fingerprint, playlistSubmissionFingerprint(review, "account-b"))
        assertNotEquals(fingerprint, playlistSubmissionFingerprint(review.copy(rows = review.rows.reversed()), "account-a"))
    }

    @Test fun localSubmissionRejectsRevokedGrantsAndExternalReferences() {
        val clean = AudioCollection("Playlist", listOf(AudioWorkItem(0, "First", source("First"))))
        requireLocalPlaylistAccess(clean) { it == "content://audio/First" }
        assertThrows(MissingAudioGrant::class.java) { requireLocalPlaylistAccess(clean) { false } }
        val remote = clean.copy(items = listOf(AudioWorkItem(0, "Other",
            source("Other").copy(origin = AudioOrigin.AUTHORIZED_DOWNLOAD, reference = "https://example.test/audio"))))
        assertThrows(MissingAudioGrant::class.java) { requireLocalPlaylistAccess(remote) { true } }
    }

    @Test fun supportedContainersPassThroughAndOtherCodecsRequirePreparation() {
        fun format(container: String?, codec: String) = AudioFormatInfo(container, codec, 44100, 2, null)
        assertEquals("audio/mpeg", yotoPreparedAudioMime(format("audio/mpeg", "audio/mpeg")))
        listOf("audio/mp4", "audio/m4a", "audio/x-m4a").forEach {
            assertEquals("audio/mp4", yotoPreparedAudioMime(format(it, "audio/mp4a-latm")))
        }
        listOf(
            format("audio/aac", "audio/mp4a-latm"),
            format("audio/wav", "audio/raw"),
            format("audio/flac", "audio/flac"),
            format("audio/ogg", "audio/vorbis")
        ).forEach { assertNull(yotoPreparedAudioMime(it)) }
    }
}
