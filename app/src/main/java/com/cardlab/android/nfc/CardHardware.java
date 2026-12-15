package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;

/** Read-only assessment of memory access after the EV1 chip has been identified. */
enum CardHardware {
    WRITABLE("Passed"),
    LOCKED("Static lock bits are set"),
    RESTRICTED("Password protection or non-default access configuration"),
    UNRECOGNIZED_FORMAT("Unrecognized capability container"),
    UNAVAILABLE("Access configuration could not be read"),
    LEGACY("Legacy layout is read only");

    final String description;

    CardHardware(String description) { this.description = description; }

    static CardHardware assess(byte[] header, byte[] config) {
        if (header.length != 16) return UNAVAILABLE;
        if (header[10] != 0 || header[11] != 0) return LOCKED;
        byte[] cc = Arrays.copyOfRange(header, 12, 16);
        if (!Arrays.equals(cc, TagMemory.CC) && !Arrays.equals(cc, new byte[4])) return UNRECOGNIZED_FORMAT;
        if (config == null || config.length != 16) return UNAVAILABLE;
        if ((config[3] & 255) != 255 || config[4] != 0) return RESTRICTED;
        return WRITABLE;
    }

    void requireWritable() throws IOException {
        if (this != WRITABLE) throw new IOException("Hardware write checks failed: " + description + ". No write attempted.");
    }
}
