package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Standalone maintenance; callers must positively identify a writable MF0UL11. */
public final class CardMaintenance {
    public enum Operation { FORMAT, RESET }
    public enum Result { CONFIRM, VERIFIED }
    public static final class Permission {
        private final String uid;
        private final Operation operation;
        private final byte[] cc, memory;
        private Permission(String uid, Operation operation, byte[] cc, byte[] memory) {
            this.uid = uid; this.operation = operation;
            this.cc = cc.clone(); this.memory = memory.clone();
        }
        public String resetRecoverySnapshot() {
            if (operation != Operation.RESET) throw new IllegalStateException("Not a reset snapshot.");
            return uid + ":" + java.util.Base64.getEncoder().encodeToString(memory);
        }

        private boolean matches(Permission other) {
            return uid.equals(other.uid) && operation == other.operation
                && Arrays.equals(cc, other.cc) && Arrays.equals(memory, other.memory);
        }
    }
    /** Restores the encrypted, previously confirmed journal after an app restart. */
    public static Permission restoreReset(String snapshot) {
        String[] fields = snapshot.split(":", -1);
        if (fields.length != 2 || !fields[0].matches("[0-9A-F]{14}"))
            throw new IllegalArgumentException("Invalid reset recovery.");
        byte[] memory = java.util.Base64.getDecoder().decode(fields[1]);
        if (memory.length != 48) throw new IllegalArgumentException("Invalid reset recovery.");
        return new Permission(fields[0], Operation.RESET, TagMemory.CC, memory);
    }

    static Result run(CardWrite.Transport tag, String uid, Operation operation,
            boolean protectedSource, Permission permission, Permission recovery, BooleanSupplier active,
            Predicate<byte[]> validNdef, boolean recordedDestination, Consumer<Permission> offer, Consumer<Permission> beforeMutation) throws IOException {
        CardWrite.requireActive(active);
        CardWrite.Snapshot snapshot = CardWrite.readWritable(tag);
        byte[] cc = snapshot.cc;
        byte[] memory = snapshot.memory;
        boolean formatted = Arrays.equals(cc, TagMemory.CC);
        byte[] empty = new byte[48];
        empty[0] = 3; empty[2] = (byte) 0xfe;
        if (recovery != null && (!recovery.uid.equals(uid) || recovery.operation != operation
                || !interrupted(recovery, cc, memory, empty))) {
            throw new IOException("Present the same unchanged card to recover maintenance.");
        }
        if (recovery == null) {
            snapshot.requireEligible(protectedSource, recordedDestination, validNdef);
            if (operation == Operation.FORMAT && !MemoryPolicy.blank(memory))
                throw new IOException("Format requires a blank generic card. Use Reset reusable card for a verified populated destination.");
            if (operation == Operation.FORMAT && protectedSource && !formatted)
                throw new IOException("CardLAB protects this donor. Its format could not be verified.");
            if (operation == Operation.RESET && !formatted)
                throw new IOException("Reset requires a standard formatted card. Use Format blank card for an unused card.");
        }
        CardWrite.requireActive(active);
        if (formatted && Arrays.equals(memory, empty) && (permission == null || recovery != null)) {
            return Result.VERIFIED;
        }
        Permission current = new Permission(uid, operation, cc, memory);
        if (recovery == null) {
            if (permission == null) {
                offer.accept(current);
                return Result.CONFIRM;
            }
            if (!permission.matches(current)) throw new IOException("Present the same unchanged card you confirmed.");
        }
        beforeMutation.accept(recovery == null ? current : recovery);
        CardWrite.writeNdef(tag, cc, empty, true, active);
        return Result.VERIFIED;
    }
    private static boolean interrupted(Permission original, byte[] cc, byte[] observed, byte[] empty) {
        if (!Arrays.equals(original.cc, cc) && !(Arrays.equals(cc, TagMemory.CC)
                && Arrays.equals(original.cc, new byte[4]) && Arrays.equals(observed, empty))) return false;

        byte[] expected = original.memory.clone();
        for (int offset = 0; offset < expected.length; offset += 4) {
            if (sameOutsidePage(expected, observed, offset)) return true;
            System.arraycopy(empty, offset, expected, offset, 4);
        }
        return Arrays.equals(expected, observed);
    }

    private static boolean sameOutsidePage(byte[] expected, byte[] actual, int offset) {
        for (int index = 0; index < expected.length; index++) {
            if ((index < offset || index >= offset + 4) && expected[index] != actual[index]) return false;
        }
        return true;
    }

    private CardMaintenance() {}
}
