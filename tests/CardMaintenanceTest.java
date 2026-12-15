package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;

public final class CardMaintenanceTest {
    private static final String UID = "04123456789ABC";
    private static final byte[] LINK = Payload.pack(Payload.candidate("Myo12"));

    private static final class Tag implements CardWrite.Transport {
        final byte[] header = new byte[16];
        final byte[] config = new byte[16];
        byte[] content = new byte[48];
        int writes;
        int failOn = -1;
        boolean corruptVerification;

        Tag() { config[3] = (byte) 255; }
        void formatHeader() { System.arraycopy(TagMemory.CC, 0, header, 12, 4); }
        public byte[] read(int page) { return (page == 0 ? header : config).clone(); }
        public byte[] memory() {
            byte[] result = content.clone();
            if (corruptVerification && writes > 0) result[47] = 1;
            return result;
        }
        public void write(int page, byte[] data) throws IOException {
            check(page >= 3 && page <= 15 && data.length == 4);
            if (page == 3) formatHeader();
            else System.arraycopy(data, 0, content, (page - 4) * 4, 4);
            if (++writes == failOn) throw new IOException("Lost acknowledgement");
        }
    }

    private static final class Session {
        CardMaintenance.Permission offer;
        CardMaintenance.Permission recovery;

        CardMaintenance.Result run(Tag tag, String id, CardMaintenance.Operation operation,
                boolean protectedSource, boolean recorded, CardMaintenance.Permission accepted) throws IOException {
            return CardMaintenance.run(tag, id, operation, protectedSource, accepted, recovery,
                () -> true, message -> Arrays.equals(message, Payload.candidate("Myo12")), recorded,
                value -> offer = value, value -> recovery = value);
        }
    }

    private static int checks;
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Maintenance check " + checks);
        checks++;
    }
    private interface Attempt { void run() throws IOException; }
    private static void rejects(Attempt attempt) {
        try { attempt.run(); throw new AssertionError("Expected refusal"); }
        catch (IOException | IllegalArgumentException expected) { checks++; }
    }

    public static void main(String[] args) throws IOException {
        var format = CardMaintenance.Operation.FORMAT;
        var erase = CardMaintenance.Operation.RESET;
        Tag blank = new Tag();
        Session prepared = new Session();
        check(prepared.run(blank, "a", format, false, false, null) == CardMaintenance.Result.CONFIRM);
        check(blank.writes == 0);
        rejects(() -> prepared.run(blank, "b", format, false, false, prepared.offer));
        check(blank.writes == 0);
        rejects(() -> prepared.run(blank, "a", format, true, false, prepared.offer));
        blank.header[10] = 1;
        rejects(() -> prepared.run(blank, "a", format, false, false, prepared.offer));
        check(blank.writes == 0);
        blank.header[10] = 0;
        blank.config[3] = 12;
        rejects(() -> prepared.run(blank, "a", format, false, false, prepared.offer));
        blank.config[3] = (byte) 255;
        check(prepared.run(blank, "a", format, false, false, prepared.offer) == CardMaintenance.Result.VERIFIED);
        check(blank.writes == 13 && MemoryPolicy.blank(blank.content));

        for (int interruptedAt = 1; interruptedAt <= 12; interruptedAt++) {
            Tag written = new Tag();
            written.formatHeader();
            written.content = LINK.clone();
            Session removal = new Session();
            check(removal.run(written, "a", erase, false, false, null) == CardMaintenance.Result.CONFIRM);
            rejects(() -> removal.run(written, "a", erase, true, false, null));
            check(removal.run(written, UID, erase, true, true, null) == CardMaintenance.Result.CONFIRM);
            written.failOn = interruptedAt;
            rejects(() -> removal.run(written, UID, erase, true, true, removal.offer));
            int writes = written.writes;
            Session restarted = new Session();
            restarted.recovery = CardMaintenance.restoreReset(removal.recovery.resetRecoverySnapshot());
            rejects(() -> removal.run(written, "b", erase, true, true, removal.offer));
            check(written.writes == writes);
            check(restarted.run(written, UID, erase, true, false, null) == CardMaintenance.Result.VERIFIED);
            check(MemoryPolicy.blank(written.content));
            check(Arrays.equals(Arrays.copyOfRange(written.header, 12, 16), TagMemory.CC));
            check(written.config[3] == (byte) 255);
        }
        Tag external = new Tag();
        external.formatHeader();
        external.content = Payload.pack(new byte[]{(byte) 0xd0, 0, 0});
        external.content[41] = 42;
        Session reset = new Session();
        rejects(() -> reset.run(external, UID, erase, true, false, null));
        check(reset.run(external, UID, erase, true, true, null) == CardMaintenance.Result.CONFIRM);
        rejects(() -> reset.run(external, "incorrect", erase, true, true, reset.offer));
        check(external.writes == 0);
        check(reset.run(external, UID, erase, true, true, reset.offer) == CardMaintenance.Result.VERIFIED);
        check(MemoryPolicy.blank(external.content) && external.content[41] == 0);
        check(CardWrite.run(external, UID, Payload.candidate("NewPlaylist"), false, false, null, null,
                () -> true, memory -> false, ignored -> {}, ignored -> {}) == CardWrite.Result.VERIFIED);
        check(Arrays.equals(external.content, Payload.pack(Payload.candidate("NewPlaylist"))));

        Tag externalPopulated = new Tag();
        externalPopulated.formatHeader();
        System.arraycopy(LINK, 0, externalPopulated.content, 2, 46);
        Session externalReset = new Session();
        check(externalReset.run(externalPopulated, UID, erase, false, false, null) == CardMaintenance.Result.CONFIRM);
        check(externalReset.run(externalPopulated, UID, erase, true, true, null) == CardMaintenance.Result.CONFIRM);
        check(externalPopulated.writes == 0);
        check(externalReset.run(externalPopulated, UID, erase, false, false, externalReset.offer) == CardMaintenance.Result.VERIFIED);
        check(MemoryPolicy.blank(externalPopulated.content));

        Tag unknown = new Tag();
        unknown.formatHeader();
        unknown.content[0] = 3;
        unknown.content[1] = (byte) 0xff; // Malformed TLV length, without a confirmed recovery snapshot.
        rejects(() -> new Session().run(unknown, UID, erase, false, false, null));
        check(unknown.writes == 0);
        Tag altered = new Tag();
        altered.formatHeader();
        altered.content = LINK.clone();
        Session stale = new Session();
        check(stale.run(altered, "a", erase, false, true, null) == CardMaintenance.Result.CONFIRM);
        altered.header[11] = 1;
        rejects(() -> stale.run(altered, "a", erase, true, true, stale.offer));
        check(altered.writes == 0);
        altered.header[11] = 0;
        altered.content[30] = 1;
        rejects(() -> stale.run(altered, "a", erase, false, true, stale.offer));
        check(altered.writes == 0);
        altered.content = LINK.clone();
        altered.corruptVerification = true;
        rejects(() -> stale.run(altered, "a", erase, false, true, stale.offer));
        System.out.println(checks + " NFC maintenance safety assertions passed");
    }
}
