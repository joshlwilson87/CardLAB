package com.cardlab.android.nfc;

import android.nfc.FormatException;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.Tag;
import android.nfc.TagLostException;
import android.nfc.tech.NfcA;
import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Ultralight transport. Only identified MF0UL11 cards can receive writes to pages 3–15. */
public final class CardEngine implements AutoCloseable {
    private final NfcA nfc;
    private final UltralightProbe.Chip chip;
    public final String uid;

    public CardEngine(Tag tag, boolean destination) throws IOException {
        nfc = NfcA.get(tag);
        if (nfc == null) throw new IOException("Unsupported NFC tag.");
        byte[] id = tag.getId();
        if (id.length != 7) throw new IOException("Unsupported card UID length.");
        StringBuilder hex = new StringBuilder();
        for (byte value : id) hex.append(String.format(Locale.ROOT, "%02X", value & 255));
        uid = hex.toString();
        try {
            connect();
            chip = UltralightProbe.identify(new UltralightProbe.Transport() {
                public byte[] read(int page) throws IOException { return CardEngine.this.read(page); }
                public byte[] version() throws IOException { return nfc.transceive(new byte[]{0x60}); }
                public void reconnect() throws IOException {
                    nfc.close();
                    connect();
                }
            }, id, nfc.getAtqa(), nfc.getSak(), destination);
        } catch (IOException | RuntimeException error) {
            close();
            throw error;
        }
    }

    private void connect() throws IOException {
        try {
            nfc.connect();
            nfc.setTimeout(1200);
        } catch (IOException | SecurityException failed) {
            throw new IOException("NFC connection could not be established. Remove the card and try again.");
        }
    }

    private byte[] read(int page) throws IOException {
        byte[] bytes;
        try {
            bytes = nfc.transceive(new byte[]{0x30, (byte) page});
        } catch (TagLostException removed) {
            throw removed;
        } catch (IOException | SecurityException failed) {
            throw new IOException("NFC communication failed during a read. Remove the card and try again.");
        }
        if (bytes.length != 16) throw new IOException("Incomplete NFC read.");
        return bytes;
    }

    private byte[] memory() throws IOException {
        byte[] bytes = new byte[48];
        for (int page = 4; page <= 12; page += 4) {
            System.arraycopy(read(page), 0, bytes, (page - 4) * 4, 16);
        }
        return bytes;
    }

    public byte[] source() throws IOException {
        byte[] bytes = memory();
        byte[] message;
        try {
            message = MemoryPolicy.message(bytes);
        } catch (IllegalArgumentException unsupported) {
            throw new IOException("Unsupported card content. No usable NDEF record was found.");
        }
        validate(message);
        return message;
    }

    public String inspect() throws IOException {
        byte[] header = read(0);
        byte[] bytes = memory();
        String format = Arrays.equals(Arrays.copyOfRange(header, 12, 16), TagMemory.CC)
                ? "NFC Forum Type 2" : Arrays.equals(Arrays.copyOfRange(header, 12, 16), new byte[4])
                ? "Uninitialized" : "Unrecognized";
        String content;
        if (MemoryPolicy.blank(bytes)) {
            content = "Empty";
        } else if (Arrays.equals(Arrays.copyOfRange(header, 12, 16), TagMemory.CC)
                && MemoryPolicy.terminatedEmptyNdef(bytes)) {
            content = "Empty NDEF with remaining bytes after the terminator";
        } else {
            try {
                validate(MemoryPolicy.message(bytes));
                content = "Supported Yoto link";
            } catch (IOException | IllegalArgumentException ignored) {
                content = "Unsupported card content";
            }
        }
        boolean legacy = chip == UltralightProbe.Chip.LEGACY_LAYOUT;
        String access = legacy ? "Read only" : ev1Access();
        String model = legacy ? "Legacy-compatible Ultralight layout (read only)" : "MIFARE Ultralight EV1 (MF0UL11)";
        return model + "\nUser capacity 48 bytes\nFormat " + format
                + "\nContent " + content + "\nStatic locks "
                + (header[10] == 0 && header[11] == 0 ? "Clear" : "Set") + "\nAccess " + access;
    }

    private String ev1Access() {
        try {
            byte[] config = read(16);
            return (config[3] & 255) == 255 && config[4] == 0 ? "Default" : "Restricted or non-default";
        } catch (IOException ignored) {
            return "Unavailable";
        }
    }

    private static void validate(byte[] message) throws IOException {
        Payload.pack(message);
        NdefRecord[] records;
        try {
            records = new NdefMessage(message).getRecords();
        } catch (FormatException malformed) {
            throw new IOException("Unsupported card content. The NDEF message is malformed.");
        }
        if (records.length != 1) {
            throw new IOException("Unsupported card content. Expected a single NDEF URI record.");
        }
        NdefRecord record = records[0];
        YotoLink.requireSupported(record.getTnf(), record.getType(), record.getPayload());
    }

    private static boolean canReplace(byte[] memory) {
        try {
            byte[] message = MemoryPolicy.message(memory);
            validate(message);
            return Arrays.equals(Payload.pack(message), memory);
        } catch (IOException | IllegalArgumentException ignored) {
            return false;
        }
    }

    private void write(int page, byte[] bytes) throws IOException {
        if (page < 3 || page > 15 || bytes.length != 4) throw new IOException("Unsafe write page.");
        byte[] response = nfc.transceive(new byte[]{(byte) 0xA2, (byte) page, bytes[0], bytes[1], bytes[2], bytes[3]});
        if (response.length != 1 || (response[0] & 15) != 10) throw new IOException("Card refused a write.");
    }

    public CardWrite.Result writeVerified(byte[] message, boolean protectedSource, boolean allowOverwrite,
            CardWrite.Permission overwrite, CardWrite.Permission recovery, BooleanSupplier active,
            Consumer<CardWrite.Permission> onSnapshot, Consumer<CardWrite.Permission> beforeMutation) throws IOException {
        chip.requireWritable();
        validate(message);
        CardWrite.Transport transport = new CardWrite.Transport() {
            public byte[] read(int page) throws IOException { return CardEngine.this.read(page); }
            public byte[] memory() throws IOException { return CardEngine.this.memory(); }
            public void write(int page, byte[] data) throws IOException { CardEngine.this.write(page, data); }
        };
        return CardWrite.run(transport, uid, message, protectedSource, allowOverwrite, overwrite, recovery,
                active, CardEngine::canReplace, onSnapshot, beforeMutation);
    }

    @Override public void close() {
        try { nfc.close(); } catch (IOException | SecurityException ignored) { }
    }
}
