package com.cardlab.android

import com.cardlab.android.nfc.CardWrite
import com.cardlab.android.nfc.GenericCardProvenance
import com.cardlab.android.nfc.Payload
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class NfcWriteJournalTest {
    private val uid = "04123456789ABC"
    private val payload = Payload.candidate("Playlist")
    private val permission = CardWrite.restore(
        listOf(uid, encode(payload), encode(byteArrayOf(0xe1.toByte(), 0x10, 6, 0)), encode(ByteArray(48)))
            .joinToString(":")
    )

    private class Disk(var entry: String? = null, var failWrites: Boolean = false) {
        fun reopen() = NfcWriteJournal({ entry }, {
            check(!failWrites)
            entry = it
        }, { entry = null })
    }

    @Test fun pendingPermissionSurvivesRestartWithExactUidAndPayload() {
        val disk = Disk()
        disk.reopen().begin(permission)
        val reopened = disk.reopen()
        val pending = reopened.reconcile { fail("An interrupted write cannot create provenance") }!!
        assertFalse(pending.verified)
        assertEquals(uid, pending.permission.destinationUid())
        assertArrayEquals(payload, pending.permission.payload())
        assertFalse(pending.permission.matchesPayload(Payload.candidate("Other")))
        assertEquals(permission.journalSnapshot(), pending.permission.journalSnapshot())
    }

    @Test fun verifiedReceiptSurvivesDestinationSaveFailureAndRepairsWithoutAnotherNfcWrite() {
        val disk = Disk()
        disk.reopen().begin(permission)
        assertThrows(IllegalStateException::class.java) {
            disk.reopen().finish(permission) { error("Disk is full") }
        }
        assertTrue(disk.reopen().pending()!!.verified)
        var stored = ""
        assertNull(disk.reopen().reconcile { stored = it.destinationUid() })
        assertEquals(uid, stored)
        assertNull(disk.entry)
    }

    @Test fun failureBeforeFirstWriteProducesNoReceiptAndFailedReceiptStillLeavesOriginalSnapshot() {
        val disk = Disk(failWrites = true)
        assertThrows(IllegalStateException::class.java) { disk.reopen().begin(permission) }
        assertNull(disk.entry)
        disk.failWrites = false
        disk.reopen().begin(permission)
        val original = disk.entry
        disk.failWrites = true
        assertThrows(IllegalStateException::class.java) {
            disk.reopen().finish(permission) { fail("No durable receipt") }
        }
        assertEquals(original, disk.entry)
        assertFalse(disk.reopen().pending()!!.verified)
    }

    @Test fun failedReceiptClearKeepsTheEvidenceAvailableForRetry() {
        var entry: String? = "verified-v1|${permission.journalSnapshot()}"
        val journal = NfcWriteJournal({ entry }, { entry = it }, {
            entry = null
            error("Failed to clear receipt")
        })
        assertThrows(IllegalStateException::class.java) { journal.reconcile { } }
        assertTrue(journal.pending()!!.verified)
    }

    @Test fun malformedRecordsGiveNoPermissionAndDiscardIsExplicit() {
        val disk = Disk("verified-v1|not-a-card-record")
        assertThrows(IllegalArgumentException::class.java) {
            disk.reopen().reconcile { fail("Malformed recovery must never save provenance") }
        }
        assertNotNull(disk.entry)
        disk.reopen().discard()
        assertNull(disk.reopen().pending())
    }

    @Test fun migrationAcceptsOnlyValuesFromTheUidBoundDestinationStore() {
        val fingerprint = "a".repeat(64)
        val migrated = GenericCardProvenance.migrate(fingerprint)
        assertEquals(GenericCardProvenance.VERIFIED_EMPTY, migrated)
        assertEquals(migrated, GenericCardProvenance.migrate("verified-write-v1:$fingerprint"))
        assertEquals(migrated, GenericCardProvenance.migrate(migrated))
        assertEquals(GenericCardProvenance.VERIFIED_EMPTY, GenericCardProvenance.migrate(GenericCardProvenance.VERIFIED_EMPTY))
        assertNull(GenericCardProvenance.migrate(null))
        assertNull(GenericCardProvenance.migrate(uid))
        assertNull(GenericCardProvenance.migrate("true"))
    }

    private fun encode(value: ByteArray) = Base64.getEncoder().encodeToString(value)
}
