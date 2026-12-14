package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public final class CardWrite {
    interface Transport {
        byte[] read(int page) throws IOException;
        byte[] memory() throws IOException;
        void write(int page, byte[] data) throws IOException;
    }

    public enum Result { VERIFIED, CONFIRM_OVERWRITE }

    static final class Snapshot {
        final byte[] cc;
        final byte[] memory;

        Snapshot(byte[] cc, byte[] memory) {
            this.cc = cc.clone();
            this.memory = memory.clone();
        }

        boolean isClearedNdef() {
            return GenericCardProvenance.isFormattedCleared(cc, memory);
        }

        boolean sameAs(Snapshot other) {
            return Arrays.equals(cc, other.cc) && Arrays.equals(memory, other.memory);
        }
    }

    public static final class Permission {
        final String uid;
        final byte[] message;
        final Snapshot snapshot;

        Permission(String uid, byte[] message, Snapshot snapshot) {
            this.uid = uid;
            this.message = message.clone();
            this.snapshot = snapshot;
        }

        public boolean isClearedNdef() {
            return snapshot.isClearedNdef();
        }

        public String destinationUid() { return uid; }

        public byte[] payload() { return message.clone(); }

        public boolean matchesPayload(byte[] payload) { return Arrays.equals(message, payload); }

        public String journalSnapshot() {
            Base64.Encoder encoder = Base64.getEncoder();
            return uid + ":" + encoder.encodeToString(message) + ":"
                    + encoder.encodeToString(snapshot.cc) + ":" + encoder.encodeToString(snapshot.memory);
        }

        boolean matches(String uid, byte[] message) {
            return this.uid.equals(uid) && Arrays.equals(this.message, message);
        }
    }

    public static Permission restore(String encoded) {
        String[] fields = encoded.split(":", -1);
        if (fields.length != 4 || !fields[0].matches("[0-9A-F]{14}"))
            throw new IllegalArgumentException("Invalid saved write recovery.");
        Base64.Decoder decoder = Base64.getDecoder();
        byte[] message = decoder.decode(fields[1]);
        byte[] cc = decoder.decode(fields[2]);
        byte[] memory = decoder.decode(fields[3]);
        if (message.length == 0 || message.length > 46 || memory.length != 48
                || !(Arrays.equals(cc, TagMemory.CC) || Arrays.equals(cc, new byte[4])))
            throw new IllegalArgumentException("Invalid saved write recovery.");
        return new Permission(fields[0], message, new Snapshot(cc, memory));
    }

    static Result run(Transport tag, String uid, byte[] message, boolean protectedSource,
                      boolean allowOverwrite, Permission overwrite, Permission recovery,
                      BooleanSupplier active, Predicate<byte[]> canReplace,
                      java.util.function.Consumer<Permission> onSnapshot,
                      java.util.function.Consumer<Permission> beforeMutation) throws IOException {
        return run(tag, uid, message, protectedSource, allowOverwrite, overwrite, recovery,
                active, canReplace, memory -> false, false, onSnapshot, beforeMutation);
    }

    static Result run(Transport tag, String uid, byte[] message, boolean protectedSource,
                      boolean allowOverwrite, Permission overwrite, Permission recovery,
                      BooleanSupplier active, Predicate<byte[]> canReplace, Predicate<byte[]> verifiedGeneric, boolean recordedDestination,
                      java.util.function.Consumer<Permission> onSnapshot,
                      java.util.function.Consumer<Permission> beforeMutation) throws IOException {
        requireActive(active);
        if (recovery != null && !recovery.matches(uid, message)) {
            throw new IOException("Present the same card to recover the interrupted write.");
        }
        byte[] header = tag.read(0);
        TagMemory.requireWritable(header);
        byte[] cc = Arrays.copyOfRange(header, 12, 16);
        byte[] config = tag.read(16);
        if (config.length != 16 || (config[3] & 255) != 255 || config[4] != 0) {
            throw new IOException("Password protection or non-default access configuration.");
        }
        byte[] packed = Payload.pack(message);
        Snapshot current = new Snapshot(cc, tag.memory());
        requireActive(active);
        boolean known = verifiedGeneric.test(current.memory);
        boolean reuseClearedDonor = protectedSource && recordedDestination && current.isClearedNdef();
        if (protectedSource && !known && !reuseClearedDonor && recovery == null)
            throw new IOException(GenericCardProvenance.protectedMessage(recordedDestination));
        if (current.sameAs(new Snapshot(TagMemory.CC, packed))) return Result.VERIFIED;
        if (recovery != null && !couldBeInterrupted(recovery.snapshot, current, packed)) {
            throw new IOException("Card content no longer matches the interrupted write.");
        }
        if (recovery == null && (reuseClearedDonor || !MemoryPolicy.blank(current.memory))) {
            if (!current.isClearedNdef()) {
                if (!allowOverwrite && !known) throw new IOException("This card needs a blank or previously verified generic destination.");
                if (!canReplace.test(current.memory)) {
                    throw new IOException("This card has unrecognized data. Use a blank generic destination.");
                }
            }
            if (overwrite == null || !overwrite.matches(uid, message) || !overwrite.snapshot.sameAs(current)) {
                onSnapshot.accept(new Permission(uid, message, current));
                return Result.CONFIRM_OVERWRITE;
            }
        }
        requireActive(active);
        beforeMutation.accept(new Permission(uid, message, current));
        write(tag, 4, new byte[]{3, 0, 0, 0}, active);
        for (int page = 5; page <= 15; page++) {
            int offset = (page - 4) * 4;
            write(tag, page, Arrays.copyOfRange(packed, offset, offset + 4), active);
        }
        write(tag, 4, Arrays.copyOf(packed, 4), active);
        if (!Arrays.equals(cc, TagMemory.CC)) write(tag, 3, TagMemory.CC, active);
        if (!Arrays.equals(tag.memory(), packed)
                || !Arrays.equals(Arrays.copyOfRange(tag.read(0), 12, 16), TagMemory.CC)) {
            throw new IOException("Read-back mismatch.");
        }
        requireActive(active);
        return Result.VERIFIED;
    }

    private static boolean couldBeInterrupted(Snapshot original, Snapshot actual, byte[] packed) {
        if (!Arrays.equals(original.cc, actual.cc)) return false;
        byte[] expected = original.memory.clone();
        byte[] invalidated = {3, 0, 0, 0};
        // An interrupted write may tear the in-flight page. Every other page must match the
        // original data or the exact sequence of writes that preceded that page.
        if (sameExceptPage(expected, actual.memory, 0)) return true;
        System.arraycopy(invalidated, 0, expected, 0, 4);
        for (int offset = 4; offset < expected.length; offset += 4) {
            if (sameExceptPage(expected, actual.memory, offset)) return true;
            System.arraycopy(packed, offset, expected, offset, 4);
        }
        return sameExceptPage(expected, actual.memory, 0);
    }

    private static boolean sameExceptPage(byte[] expected, byte[] actual, int offset) {
        for (int index = 0; index < expected.length; index++) {
            if ((index < offset || index >= offset + 4) && expected[index] != actual[index]) return false;
        }
        return true;
    }

    private static void write(Transport tag, int page, byte[] bytes, BooleanSupplier active) throws IOException {
        requireActive(active);
        tag.write(page, bytes);
    }

    static void requireActive(BooleanSupplier active) throws IOException {
        if (!active.getAsBoolean()) throw new IOException("The NFC screen is no longer active.");
    }

    private CardWrite() {}
}
