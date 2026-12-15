package com.cardlab.android

/** All dedicated NFC stores, including those used by older builds. */
internal enum class NfcRecords(val preferenceName: String) {
    DONORS("protected_cards"),
    DESTINATIONS("verified_generic_cards"),
    HISTORY("write_history"),
    WRITE_RECOVERY("nfc_write_journal"),
    RESET_RECOVERY("nfc_reset_journal");

    companion object {
        fun clearAll(clear: (String) -> Boolean): Boolean {
            val results = entries.map { clear(it.preferenceName) }
            return results.all { it }
        }
    }
}
