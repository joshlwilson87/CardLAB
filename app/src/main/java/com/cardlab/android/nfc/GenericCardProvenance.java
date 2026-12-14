package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.util.Arrays;

/** A record created under a card UID after a verified destination write or reset. */
public final class GenericCardProvenance {
    public static final String VERIFIED_EMPTY = "verified-empty-v1";
    static String protectedMessage(boolean recordedDestination) {
        if (recordedDestination)
            return "CardLAB protects this donor. Its current contents do not match a verified write or a compatible cleared card. Use a different generic destination.";
        return "CardLAB protects this donor. This installation has no verified destination record for it. Use a different generic destination.";
    }

    private static final String WRITE_PREFIX = "verified-write-v1:";

    public static String fingerprint(String entry) {
        if (entry == null) return null;
        String value = entry.startsWith(WRITE_PREFIX) ? entry.substring(WRITE_PREFIX.length()) : entry;
        return value.matches("[0-9a-f]{64}") ? value : null;
    }

    public static String verifiedWrite(String fingerprint) {
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid destination fingerprint.");
        return WRITE_PREFIX + fingerprint;
    }

    public static String migrate(String entry) {
        if (VERIFIED_EMPTY.equals(entry)) return entry;
        String hash = fingerprint(entry);
        return hash == null ? null : verifiedWrite(hash);
    }

    public static boolean isRecorded(String entry) {
        return migrate(entry) != null;
    }

    static boolean isFormattedCleared(byte[] cc, byte[] memory) {
        return Arrays.equals(cc, TagMemory.CC)
                && (MemoryPolicy.blank(memory) || MemoryPolicy.terminatedEmptyNdef(memory));
    }

    private GenericCardProvenance() {}
}
