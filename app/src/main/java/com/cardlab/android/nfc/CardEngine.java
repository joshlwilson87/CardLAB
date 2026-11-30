package com.cardlab.android.nfc;

import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.Tag;
import android.nfc.tech.NfcA;
import android.net.Uri;
import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** MF0UL11 transport. The only writable pages are the capability container and user memory. */
public final class CardEngine implements AutoCloseable {
    private final NfcA nfc;
    public final String uid;

    public CardEngine(Tag tag) throws IOException {
        nfc = NfcA.get(tag);
        if (nfc == null) throw new IOException("Unsupported NFC tag.");
        byte[] id = tag.getId();
        if (id.length != 7) throw new IOException("Unsupported card UID length.");
        StringBuilder hex = new StringBuilder();
        for (byte value : id) hex.append(String.format(Locale.ROOT, "%02X", value & 255));
        uid = hex.toString();
        try {
            nfc.connect();
            nfc.setTimeout(1200);
            TagMemory.requireSupported(nfc.transceive(new byte[]{0x60}));
        } catch (IOException | RuntimeException error) {
            close();
            throw error;
        }
    }

    private byte[] read(int page) throws IOException {
        byte[] bytes = nfc.transceive(new byte[]{0x30, (byte) page});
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

    public byte[] source() throws Exception {
        byte[] message = MemoryPolicy.message(memory());
        validate(message);
        return message;
    }

    public String inspect() throws IOException {
        byte[] header = read(0);
        byte[] bytes = memory();
        String format = Arrays.equals(Arrays.copyOfRange(header, 12, 16), TagMemory.CC)
                ? "NFC Forum Type 2" : Arrays.equals(Arrays.copyOfRange(header, 12, 16), new byte[4])
                ? "Uninitialized" : "Unrecognized";
        String content = MemoryPolicy.blank(bytes) ? "Empty" : "Other data";
        try {
            validate(MemoryPolicy.message(bytes));
            content = "Supported Yoto link";
        } catch (Exception ignored) {
            // Inspect other content without displaying private URLs or raw memory.
        }
        String access;
        try {
            byte[] config = read(16);
            access = (config[3] & 255) == 255 && config[4] == 0 ? "Default" : "Restricted or non-default";
        } catch (IOException ignored) {
            access = "Unavailable";
        }
        return "MIFARE Ultralight EV1 (MF0UL11)\nUser capacity 48 bytes\nFormat " + format
                + "\nContent " + content + "\nStatic locks "
                + (header[10] == 0 && header[11] == 0 ? "Clear" : "Set") + "\nAccess " + access;
    }

    private static void validate(byte[] message) throws Exception {
        Payload.pack(message);
        NdefRecord[] records = new NdefMessage(message).getRecords();
        Uri uri = records.length == 1 && records[0].getTnf() == NdefRecord.TNF_WELL_KNOWN
                && Arrays.equals(records[0].getType(), NdefRecord.RTD_URI) ? records[0].toUri() : null;
        if (uri == null || !"https".equals(uri.getScheme()) || !"yoto.io".equalsIgnoreCase(uri.getEncodedAuthority())
                || uri.getEncodedPath() == null || !uri.getEncodedPath().matches("/[A-Za-z0-9]+")
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IOException("Unsupported MYO link.");
        }
    }

    private static boolean canReplace(byte[] memory) {
        try {
            byte[] message = MemoryPolicy.message(memory);
            validate(message);
            return Arrays.equals(Payload.pack(message), memory);
        } catch (Exception ignored) {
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
            Consumer<CardWrite.Permission> onSnapshot, Consumer<CardWrite.Permission> beforeMutation) throws Exception {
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
        try { nfc.close(); } catch (IOException ignored) { }
    }
}
