package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

public final class CardWriteTest {
    private static final byte[] MESSAGE = Payload.candidate("Personal");
    private static final byte[] OTHER = Payload.candidate("Other");
    private static final String UID = "ONE";
    private static int checks;

    private static final class FakeTag implements CardWrite.Transport {
        private byte[] memory = new byte[48];
        private final byte[] header = new byte[16];
        private final byte[] config = new byte[16];
        private int writes;
        private int failOn = -1;
        private boolean corruptReadback;

        FakeTag() {
            config[3] = (byte) 255;
        }

        public byte[] read(int page) {
            return (page == 0 ? header : config).clone();
        }

        public byte[] memory() {
            byte[] copy = memory.clone();
            if (corruptReadback && writes > 0) copy[47] ^= 1;
            return copy;
        }

        public void write(int page, byte[] bytes) throws IOException {
            require(page >= 3 && page <= 15 && bytes.length == 4);
            writes++;
            if (page == 3) {
                require(Arrays.equals(Arrays.copyOfRange(header, 12, 16), new byte[4]));
                System.arraycopy(bytes, 0, header, 12, 4);
            } else {
                System.arraycopy(bytes, 0, memory, (page - 4) * 4, 4);
            }
            if (writes == failOn) throw new IOException("Simulated lost acknowledgement");
        }
    }

    private static final class Session {
        private final AtomicReference<CardWrite.Permission> offer = new AtomicReference<>();
        private final AtomicReference<CardWrite.Permission> retry = new AtomicReference<>();

        CardWrite.Result run(FakeTag tag, String uid, byte[] payload, boolean recordedDestination,
                             boolean protectedSource, CardWrite.Permission accepted, BooleanSupplier active)
                throws IOException {
            return CardWrite.run(tag, uid, payload, protectedSource, recordedDestination, accepted, retry.get(), active,
                    message -> Arrays.equals(message, OTHER) || Arrays.equals(message, MESSAGE), offer::set, retry::set);
        }

        CardWrite.Result run(FakeTag tag) throws IOException {
            return run(tag, UID, MESSAGE, true, false, null, () -> true);
        }
    }

    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("Check " + (checks + 1));
        checks++;
    }

    private interface Attempt { void run() throws IOException; }

    private static void rejects(Attempt attempt) {
        try {
            attempt.run();
            throw new AssertionError("Expected card rejection");
        } catch (IOException | IllegalArgumentException expected) {
            checks++;
        }
    }

    public static void main(String[] args) throws IOException {
        FakeTag blank = new FakeTag();
        require(new Session().run(blank) == CardWrite.Result.VERIFIED);
        require(blank.writes == 14 && Arrays.equals(blank.memory, Payload.pack(MESSAGE)));
        require(Arrays.equals(Arrays.copyOfRange(blank.header, 12, 16), TagMemory.CC));
        require(new Session().run(blank) == CardWrite.Result.VERIFIED && blank.writes == 14);

        FakeTag formatted = new FakeTag();
        System.arraycopy(TagMemory.CC, 0, formatted.header, 12, 4);
        formatted.memory = Payload.pack(new byte[]{(byte) 0xd8, 0, 0, 0});
        Session direct = new Session();
        require(direct.run(formatted, UID, MESSAGE, false, false, null, () -> true)
                == CardWrite.Result.VERIFIED);
        require(direct.offer.get() == null);
        require(formatted.writes == 13 && Arrays.equals(formatted.memory, Payload.pack(MESSAGE)));

        FakeTag cleared = new FakeTag();
        System.arraycopy(TagMemory.CC, 0, cleared.header, 12, 4);
        cleared.memory = Payload.pack(new byte[]{(byte) 0xd8, 0, 0, 0});
        cleared.memory[10] = 7;
        Session reuse = new Session();
        require(reuse.run(cleared, UID, MESSAGE, false, false, null, () -> true) == CardWrite.Result.CONFIRM_OVERWRITE);
        require(reuse.run(cleared, UID, MESSAGE, true, false, null, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        CardWrite.Permission reuseApproved = reuse.offer.get();
        require(reuseApproved.isClearedNdef() && cleared.writes == 0);
        require(reuse.run(cleared, "TWO", MESSAGE, true, false, reuseApproved, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        require(reuse.run(cleared, UID, OTHER, true, false, reuseApproved, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        cleared.memory[10] = 6;
        require(reuse.run(cleared, UID, MESSAGE, true, false, reuseApproved, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        rejects(() -> reuse.run(cleared, UID, MESSAGE, false, true, reuseApproved, () -> true));
        require(cleared.writes == 0);
        cleared.memory[6] = 0; // Remove the terminator, leaving ambiguity about the remaining bytes.
        rejects(() -> reuse.run(cleared, UID, MESSAGE, true, false, null, () -> true));
        require(cleared.writes == 0);
        cleared.memory[6] = (byte) 0xfe;
        cleared.memory[10] = 7;
        require(reuse.run(cleared, UID, MESSAGE, true, false, reuseApproved, () -> true)
                == CardWrite.Result.VERIFIED);
        require(cleared.writes == 13 && Arrays.equals(cleared.memory, Payload.pack(MESSAGE)));

        FakeTag cancelledReuse = new FakeTag();
        System.arraycopy(TagMemory.CC, 0, cancelledReuse.header, 12, 4);
        cancelledReuse.memory[0] = 3;
        cancelledReuse.memory[2] = (byte) 0xfe;
        cancelledReuse.memory[15] = 11;
        var cancelReuse = new Session();
        require(cancelReuse.run(cancelledReuse) == CardWrite.Result.CONFIRM_OVERWRITE);
        require(cancelReuse.run(cancelledReuse) == CardWrite.Result.CONFIRM_OVERWRITE);
        require(cancelledReuse.writes == 0);

        FakeTag locked = new FakeTag();
        locked.header[10] = 1;
        rejects(() -> new Session().run(locked));
        require(locked.writes == 0);
        FakeTag password = new FakeTag();
        password.config[3] = 4;
        rejects(() -> new Session().run(password));
        require(password.writes == 0);
        FakeTag source = new FakeTag();
        rejects(() -> new Session().run(source, UID, MESSAGE, false, true, null, () -> true));
        require(source.writes == 0);

        // Brushy: recognizable personal content plus the donor flag still cannot establish a destination.
        FakeTag brushy = new FakeTag();
        brushy.memory = Payload.pack(OTHER);
        System.arraycopy(TagMemory.CC, 0, brushy.header, 12, 4);
        Session reuseBrushy = new Session();
        rejects(() -> reuseBrushy.run(brushy, UID, MESSAGE, false, true, null, () -> true));
        require(brushy.writes == 0 && reuseBrushy.offer.get() == null);

        // Dad Bible: use UID-bound legacy provenance even when NFC Tools made a different NDEF image.
        boolean legacyRecord = GenericCardProvenance.isRecorded("a".repeat(64));
        FakeTag external = new FakeTag();
        System.arraycopy(TagMemory.CC, 0, external.header, 12, 4);
        byte[] externalNdef = Payload.pack(OTHER);
        System.arraycopy(externalNdef, 0, external.memory, 2, 46);
        Session repeat = new Session();
        require(repeat.run(external, UID, MESSAGE, false, false, null, () -> true) == CardWrite.Result.CONFIRM_OVERWRITE);
        require(repeat.run(external, UID, MESSAGE, legacyRecord, true, null, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        require(external.writes == 0);
        CardWrite.Permission previousImage = repeat.offer.get();
        external.memory[1] = 2; // Memory Control TLV before NDEF must never be overwritten.
        rejects(() -> repeat.run(external, UID, MESSAGE, legacyRecord, true, previousImage, () -> true));
        external.memory[1] = 0;
        require(repeat.run(external, UID, MESSAGE, legacyRecord, true, previousImage, () -> true)
                == CardWrite.Result.VERIFIED);
        require(Arrays.equals(external.memory, Payload.pack(MESSAGE)));
        Session secondUse = new Session();
        require(secondUse.run(external, UID, OTHER, true, true, null, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        require(secondUse.run(external, UID, OTHER, true, true, secondUse.offer.get(), () -> true)
                == CardWrite.Result.VERIFIED);
        require(Arrays.equals(external.memory, Payload.pack(OTHER)));

        // NFC Tools can leave tail bytes behind its empty NDEF terminator.
        for (boolean residualData : new boolean[]{false, true}) {
            FakeTag externallyCleared = new FakeTag();
            System.arraycopy(TagMemory.CC, 0, externallyCleared.header, 12, 4);
            externallyCleared.memory = Payload.pack(new byte[]{(byte) 0xd0, 0, 0});
            if (residualData) externallyCleared.memory[34] = 42;
            Session clear = new Session();
            rejects(() -> clear.run(externallyCleared, UID, MESSAGE, false, true, null, () -> true));
            require(externallyCleared.writes == 0 && clear.offer.get() == null);
            require(clear.run(externallyCleared, UID, MESSAGE, true, true, null, () -> true)
                    == CardWrite.Result.CONFIRM_OVERWRITE);
            CardWrite.Permission allowed = clear.offer.get();
            require(allowed.isClearedNdef() && externallyCleared.writes == 0);
            externallyCleared.header[10] = 1;
            rejects(() -> clear.run(externallyCleared, UID, MESSAGE, true, true, allowed, () -> true));
            externallyCleared.header[10] = 0;
            byte[] approved = externallyCleared.memory;
            externallyCleared.memory = Payload.pack(OTHER);
            require(clear.run(externallyCleared, UID, MESSAGE, true, true, allowed, () -> true)
                    == CardWrite.Result.CONFIRM_OVERWRITE);
            require(externallyCleared.writes == 0);
            externallyCleared.memory = approved;
            require(clear.run(externallyCleared, UID, MESSAGE, true, true, allowed, () -> true) == CardWrite.Result.VERIFIED);
            require(Arrays.equals(externallyCleared.memory, Payload.pack(MESSAGE)));
        }
        byte[] emptyTail = Payload.pack(new byte[]{(byte) 0xd0, 0, 0});
        require(MemoryPolicy.logicallyEmptyNdef(emptyTail) && !MemoryPolicy.residualAfterEmptyNdef(emptyTail));
        emptyTail[30] = 42;
        require(MemoryPolicy.logicallyEmptyNdef(emptyTail) && MemoryPolicy.residualAfterEmptyNdef(emptyTail));
        emptyTail[5] = 0;
        require(!MemoryPolicy.logicallyEmptyNdef(emptyTail));
        require(!MemoryPolicy.logicallyEmptyNdef(new byte[48]));
        require(GenericCardProvenance.isRecorded("a".repeat(64)));
        require(GenericCardProvenance.isRecorded(GenericCardProvenance.VERIFIED_EMPTY));
        require(!GenericCardProvenance.isRecorded("unverified"));

        FakeTag overwrite = new FakeTag();
        overwrite.memory = Payload.pack(OTHER);
        System.arraycopy(TagMemory.CC, 0, overwrite.header, 12, 4);
        Session session = new Session();
        require(session.run(overwrite, UID, MESSAGE, false, false, null, () -> true) == CardWrite.Result.CONFIRM_OVERWRITE);
        require(session.run(overwrite) == CardWrite.Result.CONFIRM_OVERWRITE);
        CardWrite.Permission accepted = session.offer.get();
        require(session.run(overwrite, "TWO", MESSAGE, true, false, accepted, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        require(overwrite.writes == 0);
        overwrite.memory[47] = 1;
        require(session.run(overwrite, UID, MESSAGE, true, false, accepted, () -> true)
                == CardWrite.Result.CONFIRM_OVERWRITE);
        require(overwrite.writes == 0);
        overwrite.memory[47] = 0;
        require(session.run(overwrite, UID, MESSAGE, true, false, accepted, () -> true) == CardWrite.Result.VERIFIED);
        require(overwrite.writes == 13);

        for (int pageAttempt = 1; pageAttempt <= 14; pageAttempt++) {
            FakeTag intermittent = new FakeTag();
            intermittent.failOn = pageAttempt;
            Session recovery = new Session();
            rejects(() -> recovery.run(intermittent));
            require(intermittent.writes == pageAttempt);
            FakeTag otherTag = new FakeTag();
            rejects(() -> recovery.run(otherTag, "TWO", MESSAGE, true, false, null, () -> true));
            rejects(() -> recovery.run(otherTag, UID, OTHER, true, false, null, () -> true));
            require(otherTag.writes == 0);
            require(recovery.run(intermittent) == CardWrite.Result.VERIFIED);
            require(Arrays.equals(intermittent.memory, Payload.pack(MESSAGE)));
        }

        FakeTag cancel = new FakeTag();
        Session stopped = new Session();
        rejects(() -> stopped.run(cancel, UID, MESSAGE, true, false, null, () -> false));
        require(cancel.writes == 0 && stopped.retry.get() == null);
        rejects(() -> stopped.run(cancel, UID, MESSAGE, true, false, null, () -> cancel.writes < 2));
        require(cancel.writes == 2 && stopped.retry.get() != null);
        require(stopped.run(cancel) == CardWrite.Result.VERIFIED);

        FakeTag restart = new FakeTag();
        String physicalUid = "04123456789ABC";
        Session beforeRestart = new Session();
        restart.failOn = 5;
        rejects(() -> beforeRestart.run(restart, physicalUid, MESSAGE, false, false, null, () -> true));
        CardWrite.Permission restored = CardWrite.restore(beforeRestart.retry.get().journalSnapshot());
        Session afterRestart = new Session();
        afterRestart.retry.set(restored);
        int interruptedWrites = restart.writes;
        rejects(() -> afterRestart.run(restart, "04123456789ABD", MESSAGE, false, false, null, () -> true));
        require(restart.writes == interruptedWrites);
        require(afterRestart.run(restart, physicalUid, MESSAGE, false, false, null, () -> true) == CardWrite.Result.VERIFIED);
        int completedWrites = restart.writes;
        afterRestart.retry.set(restored);
        require(afterRestart.run(restart, physicalUid, MESSAGE, false, false, null, () -> true) == CardWrite.Result.VERIFIED);
        require(restart.writes == completedWrites);

        FakeTag mismatch = new FakeTag();
        mismatch.corruptReadback = true;
        Session failed = new Session();
        rejects(() -> failed.run(mismatch));
        require(failed.retry.get() != null);
        mismatch.corruptReadback = false;
        require(failed.run(mismatch) == CardWrite.Result.VERIFIED);
        System.out.println(checks + " NFC transport and policy assertions passed");
    }
}
