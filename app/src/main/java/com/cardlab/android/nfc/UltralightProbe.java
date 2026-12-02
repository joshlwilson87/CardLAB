package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;

final class UltralightProbe {
    enum Chip {
        MF0UL11,
        LEGACY_LAYOUT;

        void requireWritable() throws IOException {
            if (this != MF0UL11) {
                throw new IOException("Legacy Ultralight layout is read only. Use an identified 48-byte Ultralight EV1 destination.");
            }
        }
    }

    interface Transport {
        byte[] read(int page) throws IOException;
        byte[] version() throws IOException;
        void reconnect() throws IOException;
    }

    static Chip identify(Transport tag, byte[] uid, byte[] atqa, int sak, boolean destination)
            throws IOException {
        boolean ultralightAtqa = Arrays.equals(atqa, new byte[]{0x44, 0x00})
                || Arrays.equals(atqa, new byte[]{0x00, 0x44});
        boolean legacyCandidate = uid.length == 7 && uid[0] == 0x04 && sak == 0 && ultralightAtqa;

        // READ wraps at page 15 on legacy Ultralight. Check this before GET_VERSION in read
        // sessions because the unsupported command can invalidate the Android connection.
        if (!destination && legacyCandidate && hasLegacyLayout(tag, uid)) {
            return Chip.LEGACY_LAYOUT;
        }

        byte[] version;
        try {
            version = tag.version();
        } catch (IOException | SecurityException missingVersion) {
            // Android may report an unsupported command as a lost connection. Recover once
            // and use independent read-only evidence before classifying the card.
            boolean legacy;
            try {
                tag.reconnect();
                legacy = legacyCandidate && hasLegacyLayout(tag, uid);
                if (!legacyCandidate) tag.read(0);
            } catch (IOException | SecurityException lostConnection) {
                throw new IOException("NFC communication lost while checking the chip. Remove the card and try again.");
            }
            if (legacy) {
                if (destination) Chip.LEGACY_LAYOUT.requireWritable();
                return Chip.LEGACY_LAYOUT;
            }
            throw new IOException("No GET_VERSION response. The chip could not be identified.");
        }

        if (version.length == 1 && switch (version[0] & 255) {
            case 0, 1, 4, 5 -> true;
            default -> false;
        }) {
            throw new IOException("The card rejected GET_VERSION. The chip could not be identified.");
        }
        try {
            TagMemory.requireSupported(version);
        } catch (IllegalArgumentException unsupported) {
            throw new IOException("Unsupported NFC chip. CardLAB supports 48-byte Ultralight EV1 and legacy Ultralight reads.");
        }
        return Chip.MF0UL11;
    }

    private static boolean hasLegacyLayout(Transport tag, byte[] uid) throws IOException {
        byte[] header = tag.read(0);
        byte firstCheck = (byte) (0x88 ^ uid[0] ^ uid[1] ^ uid[2]);
        byte secondCheck = (byte) (uid[3] ^ uid[4] ^ uid[5] ^ uid[6]);
        if (!sameBytes(header, 0, uid, 0, 3)
                || !sameBytes(header, 4, uid, 3, 4)
                || header[3] != firstCheck || header[8] != secondCheck) return false;

        byte[] boundary = tag.read(15);
        // The three pages after page 15 must match the first three manufacturer pages.
        return sameBytes(boundary, 4, header, 0, 12);
    }

    private static boolean sameBytes(byte[] first, int firstOffset, byte[] second, int secondOffset, int count) {
        for (int index = 0; index < count; index++) {
            if (first[firstOffset + index] != second[secondOffset + index]) return false;
        }
        return true;
    }

    private UltralightProbe() {}
}
