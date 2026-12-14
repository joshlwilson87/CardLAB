package com.cardlab.android

import com.cardlab.android.nfc.CardWrite

/** One confirmed destination write at a time, stored before the first NFC mutation. */
internal class NfcWriteJournal(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    private val clear: () -> Unit
) {
    internal data class Entry(val permission: CardWrite.Permission, val verified: Boolean)

    fun pending(): Entry? = load()?.let {
        val status = it.substringBefore('|')
        require(status == "pending-v1" || status == "verified-v1") { "Invalid saved write recovery." }
        Entry(CardWrite.restore(it.substringAfter('|')), status == "verified-v1")
    }

    fun begin(permission: CardWrite.Permission) {
        try {
            save("pending-v1|${permission.journalSnapshot()}")
        } catch (_: Exception) {
            error("Could not save recovery. No card write was attempted.")
        }
    }

    fun finish(permission: CardWrite.Permission, persistDestination: (CardWrite.Permission) -> Unit) {
        // Keep the previous pending snapshot if saving this receipt fails. A rescan can
        // still prove the exact destination image and finish without repeating writes.
        try {
            save("verified-v1|${permission.journalSnapshot()}")
        } catch (_: Exception) {
            error("Card data verified, but the recovery receipt could not be saved. Retry with the same card before erasing it.")
        }
        reconcile(persistDestination)
    }

    fun reconcile(persistDestination: (CardWrite.Permission) -> Unit): Entry? {
        val entry = pending() ?: return null
        if (!entry.verified) return entry
        persistDestination(entry.permission)
        try {
            clear()
        } catch (_: Exception) {
            // A failing SharedPreferences commit may already have changed the in-memory value.
            runCatching { save("verified-v1|${entry.permission.journalSnapshot()}") }
            error("The destination record was saved, but its verified receipt could not be cleared. Retry saving the record.")
        }
        return null
    }

    fun discard() = clear()
}
