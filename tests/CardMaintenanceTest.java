package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;

public final class CardMaintenanceTest {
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
                () -> true, memory -> recorded && Arrays.equals(memory, LINK),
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
        var erase = CardMaintenance.Operation.ERASE;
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
            rejects(() -> removal.run(written, "a", erase, false, false, null));
            check(removal.run(written, "a", erase, false, true, null) == CardMaintenance.Result.CONFIRM);
            written.failOn = interruptedAt;
            rejects(() -> removal.run(written, "a", erase, false, true, removal.offer));
            int writes = written.writes;
            rejects(() -> removal.run(written, "b", erase, false, true, removal.offer));
            check(written.writes == writes);
            check(removal.run(written, "a", erase, false, false, removal.offer) == CardMaintenance.Result.VERIFIED);
            check(MemoryPolicy.blank(written.content));
        }
        Tag altered = new Tag();
        altered.formatHeader();
        altered.content = LINK.clone();
        Session stale = new Session();
        check(stale.run(altered, "a", erase, false, true, null) == CardMaintenance.Result.CONFIRM);
        altered.content[30] = 1;
        rejects(() -> stale.run(altered, "a", erase, false, true, stale.offer));
        check(altered.writes == 0);
        altered.content = LINK.clone();
        altered.corruptVerification = true;
        rejects(() -> stale.run(altered, "a", erase, false, true, stale.offer));
        System.out.println(checks + " NFC maintenance safety assertions passed");
    }
}
