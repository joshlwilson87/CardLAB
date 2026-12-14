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

    public static boolean isRecorded(String entry) {
        return VERIFIED_EMPTY.equals(entry) || (entry != null && entry.matches("[0-9a-f]{64}"));
    }

    static boolean isFormattedCleared(byte[] cc, byte[] memory) {
        return Arrays.equals(cc, TagMemory.CC)
                && (MemoryPolicy.blank(memory) || MemoryPolicy.terminatedEmptyNdef(memory));
    }

    private GenericCardProvenance() {}
}
