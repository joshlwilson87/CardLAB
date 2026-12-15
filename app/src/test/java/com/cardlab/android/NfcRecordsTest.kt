package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class NfcRecordsTest {
    @Test fun resetClearsOnlyNfcStoresIncludingLegacyKeysAndEncryptedJournals() {
        val nfc = mapOf(
            "protected_cards" to mapOf("uid" to "true"),
            "verified_generic_cards" to mapOf("uid" to "legacy fingerprint"),
            "write_history" to mapOf("entries" to "history and payload fingerprints"),
            "nfc_write_journal" to mapOf("auth" to "encrypted write receipt"),
            "nfc_reset_journal" to mapOf("auth" to "encrypted reset permission")
        )
        val unrelated = listOf("session", "spotify_auth_encrypted", "studio_dimensions", "appearance",
            "audio_import_folders", "private_playlist_recordings", "library", "canva", "playlist_drafts")
            .associateWith { mapOf("saved" to it) }
        val storage = (nfc + unrelated).toMutableMap()
        assertTrue(NfcRecords.clearAll { storage.remove(it); true })
        assertEquals(unrelated, storage)
        assertTrue(NfcRecords.clearAll { storage.remove(it); true })
        assertEquals(unrelated, storage)
    }

    @Test fun aFailedStoreDoesNotSkipLaterStores() {
        val attempted = mutableListOf<String>()
        assertFalse(NfcRecords.clearAll { attempted.add(it); it != "protected_cards" })
        assertEquals(NfcRecords.entries.map { it.preferenceName }, attempted)
    }
}
