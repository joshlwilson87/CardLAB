package com.cardlab.android.nfc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class NfcCompatibilityTest {
    private static final byte[] UID = {4, 1, 2, 3, 4, 5, 6};
    private static final byte[] ATQA = {0x44, 0};
    private static final byte[] EV1_VERSION = {0, 4, 3, 1, 1, 0, 0x0B, 3};
    private static final byte[] URI_TYPE = {'U'};

    private static final class Card implements UltralightProbe.Transport {
        final byte[] header = {4, 1, 2, (byte) 0x8F, 3, 4, 5, 6, 4, 0, 0, 0, 0, 0, 0, 0};
        boolean legacy;
        boolean legacyAfterReconnect;
        boolean failVersion;
        boolean failReconnect;
        boolean disconnected;
        byte[] version = EV1_VERSION.clone();
        int versions;
        int reconnects;
        int reads;

        @Override public byte[] read(int page) throws IOException {
            reads++;
            if (disconnected) throw new IOException("Disconnected");
            if (page == 0) return header.clone();
            if (page != 15) throw new AssertionError("Unexpected page");
            byte[] response = new byte[16];
            if (legacy) System.arraycopy(header, 0, response, 4, 12);
            return response;
        }

        @Override public byte[] version() throws IOException {
            versions++;
            if (failVersion) {
                disconnected = true;
                throw new IOException("No version response");
            }
            return version.clone();
        }

        @Override public void reconnect() throws IOException {
            reconnects++;
            if (failReconnect) throw new IOException("Disconnected");
            disconnected = false;
            legacy |= legacyAfterReconnect;
        }
    }

    private static UltralightProbe.Chip identify(Card card, boolean destination) throws IOException {
        return UltralightProbe.identify(card, UID, ATQA, 0, destination);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private interface Check { void run() throws IOException; }

    private static void reject(Check check, String diagnosis) {
        try {
            check.run();
            throw new AssertionError("Accepted " + diagnosis);
        } catch (IOException expected) {
            check(expected.getMessage().contains(diagnosis), "Wrong diagnostic: " + expected.getMessage());
            check(expected.getCause() == null, "Unexpected exception details");
        }
    }

    private static byte[] uriPayload(int prefix, String suffix) {
        byte[] body = suffix.getBytes(StandardCharsets.US_ASCII);
        byte[] payload = new byte[body.length + 1];
        payload[0] = (byte) prefix;
        System.arraycopy(body, 0, payload, 1, body.length);
        return payload;
    }

    private static void legacyAndEv1() throws IOException {
        Card ev1 = new Card();
        check(identify(ev1, false) == UltralightProbe.Chip.MF0UL11, "EV1 reads");
        check(identify(ev1, true) == UltralightProbe.Chip.MF0UL11, "EV1 writes");
        check(ev1.versions == 2 && ev1.reconnects == 0, "EV1 exact version check");
        UltralightProbe.Chip.MF0UL11.requireWritable();

        Card legacy = new Card();
        legacy.legacy = true;
        legacy.failVersion = true;
        var chip = identify(legacy, false);
        check(chip == UltralightProbe.Chip.LEGACY_LAYOUT, "Legacy reads");
        check(legacy.reads == 2 && legacy.versions == 0, "Legacy reads avoid GET_VERSION");
        reject(chip::requireWritable, "read only");
        check(UltralightProbe.identify(legacy, UID, new byte[]{0, 0x44}, 0, false) == chip,
                "Read-only identification handles either ATQA byte order");
        reject(() -> identify(legacy, true), "read only");
        check(legacy.reconnects == 1, "Failed version probe reconnects once");

        Card recovered = new Card();
        recovered.failVersion = true;
        recovered.legacyAfterReconnect = true;
        check(identify(recovered, false) == UltralightProbe.Chip.LEGACY_LAYOUT, "Recovered legacy read");
        check(recovered.versions == 1 && recovered.reconnects == 1, "Bounded recovery");

        Card unknown = new Card();
        unknown.failVersion = true;
        reject(() -> identify(unknown, false), "No GET_VERSION response");
        check(unknown.reconnects == 1, "Nonlegacy IO failure is bounded");

        Card lost = new Card();
        lost.failVersion = true;
        lost.failReconnect = true;
        reject(() -> identify(lost, false), "communication lost");
        check(lost.reconnects == 1, "Communication loss is bounded");

        Card nak = new Card();
        nak.version = new byte[]{0};
        reject(() -> identify(nak, true), "rejected GET_VERSION");

        Card wrongChip = new Card();
        wrongChip.version[6] = 0x0e;
        reject(() -> identify(wrongChip, true), "Unsupported NFC chip");

        Card wrongIdentity = new Card();
        wrongIdentity.legacy = true;
        wrongIdentity.header[8] ^= 1;
        wrongIdentity.failVersion = true;
        reject(() -> identify(wrongIdentity, false), "No GET_VERSION response");
    }

    private static void linksAndExactBytes() throws IOException {
        YotoLink.requireSupported((short) 1, URI_TYPE, uriPayload(4, "yoto.io/Ab123"));
        YotoLink.requireSupported((short) 1, URI_TYPE, uriPayload(0, "https://yoto.io/Ab123?a=%2B&b=+"));
        byte[] podcast = uriPayload(4, "yoto.io/Ab123?ABCDEFGHIJKL=ABCDEFGHIJKLM");
        YotoLink.requireSupported((short) 1, URI_TYPE, podcast);
        byte[] ndef = new byte[podcast.length + 4];
        ndef[0] = (byte) 0xD1;
        ndef[1] = 1;
        ndef[2] = (byte) podcast.length;
        ndef[3] = 'U';
        System.arraycopy(podcast, 0, ndef, 4, podcast.length);
        byte[] userMemory = Payload.pack(ndef);
        byte[] copied = MemoryPolicy.message(userMemory);
        check(Arrays.equals(ndef, copied), "Original NDEF bytes survive donor extraction");
        YotoLink.requireSupported((short) 1, URI_TYPE, Arrays.copyOfRange(copied, 4, copied.length));
        check(Arrays.equals(userMemory, Payload.pack(copied)), "Writing preserves exact query and NDEF bytes");
        try {
            Payload.pack(Arrays.copyOf(ndef, 47));
            throw new AssertionError("Accepted oversized NDEF");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("length"), "Capacity diagnostic");
        }

        String[] invalid = {"yoto.io.example/Ab123?a=b", "user@yoto.io/Ab123", "yoto.io:443/Ab123",
                "yoto.io/Ab123?a=%XYZ", "yoto.io/Ab123?a=with space", "yoto.io/Ab123?a=b#fragment",
                "yoto.io/Ab%31", "yoto.io/", "yoto.io/Ab123/More"};
        for (String suffix : invalid) {
            reject(() -> YotoLink.requireSupported((short) 1, URI_TYPE, uriPayload(4, suffix)), "Unsupported card content");
        }
        reject(() -> YotoLink.requireSupported((short) 1, URI_TYPE, uriPayload(0, "http://yoto.io/Ab123")),
                "Unsupported card content");
        reject(() -> YotoLink.requireSupported((short) 2, URI_TYPE, podcast), "Unsupported card content");
        reject(() -> YotoLink.requireSupported((short) 1, new byte[]{'T'}, podcast), "Unsupported card content");
        reject(() -> YotoLink.requireSupported((short) 1, URI_TYPE, new byte[]{4}), "Unsupported card content");
    }

    public static void main(String[] args) throws IOException {
        legacyAndEv1();
        linksAndExactBytes();
        System.out.println("NFC compatibility checks passed");
    }
}
