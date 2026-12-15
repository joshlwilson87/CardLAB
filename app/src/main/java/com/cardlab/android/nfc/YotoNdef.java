package com.cardlab.android.nfc;

import android.nfc.FormatException;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import java.io.IOException;

/** Yoto link checks at the content boundary. */
public final class YotoNdef {
    public static java.net.URI validate(byte[] message) throws IOException {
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
        return YotoLink.requireSupported(record.getTnf(), record.getType(), record.getPayload());
    }

    private YotoNdef() {}
}
