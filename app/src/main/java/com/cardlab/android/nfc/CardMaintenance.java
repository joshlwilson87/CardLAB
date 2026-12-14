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
            Predicate<byte[]> verifiedGeneric, boolean recordedDestination, Consumer<Permission> offer, Consumer<Permission> beforeMutation) throws IOException {
        CardWrite.requireActive(active);
        byte[] header = tag.read(0);
        TagMemory.requireWritable(header);
        byte[] cc = Arrays.copyOfRange(header, 12, 16);
        byte[] config = tag.read(16);
        if (config.length != 16 || (config[3] & 255) != 255 || config[4] != 0)
            throw new IOException("Restricted card configuration.");
        byte[] memory = tag.memory();
        if (memory.length != 48) throw new IOException("Incomplete user memory.");
        boolean known = verifiedGeneric.test(memory);
        boolean reusableCleared = operation == Operation.RESET && recordedDestination
                && GenericCardProvenance.isFormattedCleared(cc, memory);
        if (protectedSource && !known && !reusableCleared && recovery == null)
            throw new IOException(GenericCardProvenance.protectedMessage(recordedDestination));
        boolean formatted = Arrays.equals(cc, TagMemory.CC);
        byte[] empty = new byte[48];
        empty[0] = 3; empty[2] = (byte) 0xfe;
        if (recovery != null && (!recovery.uid.equals(uid) || recovery.operation != operation
                || !interrupted(recovery, cc, memory, empty))) {
            throw new IOException("Present the same unchanged card to recover maintenance.");
        }
        if (recovery == null && operation == Operation.FORMAT && !MemoryPolicy.blank(memory))
            throw new IOException("Format requires a blank generic card.");
        if (recovery == null && operation == Operation.RESET && (!formatted ||
                !(MemoryPolicy.blank(memory) || known || reusableCleared)))
            throw new IOException("Reset requires a formatted blank card or an exact match to a verified CardLAB write. Unknown or changed data was left untouched.");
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
        // Publish an empty NDEF first, then clear the remaining user pages.
        CardWrite.requireActive(active);
        tag.write(4, Arrays.copyOf(empty, 4));
        for (int page = 5; page <= 15; page++) {
            CardWrite.requireActive(active);
            tag.write(page, new byte[4]);
        }
        if (!formatted) {
            CardWrite.requireActive(active);
            tag.write(3, TagMemory.CC.clone());
        }
        if (!Arrays.equals(tag.memory(), empty) ||
            !Arrays.equals(Arrays.copyOfRange(tag.read(0), 12, 16), TagMemory.CC))
            throw new IOException("Maintenance read-back mismatch.");
        CardWrite.requireActive(active);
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
