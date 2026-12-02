package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Standalone maintenance; callers must positively identify a writable MF0UL11. */
public final class CardMaintenance {
    public enum Operation { FORMAT, ERASE }
    public enum Result { CONFIRM, VERIFIED }
    public static final class Permission {
        private final String uid;
        private final Operation operation;
        private final byte[] cc, memory;
        private Permission(String uid, Operation operation, byte[] cc, byte[] memory) {
            this.uid = uid; this.operation = operation;
            this.cc = cc.clone(); this.memory = memory.clone();
        }
        private boolean matches(Permission other) {
            return uid.equals(other.uid) && operation == other.operation
                && Arrays.equals(cc, other.cc) && Arrays.equals(memory, other.memory);
        }
    }
    static Result run(CardWrite.Transport tag, String uid, Operation operation,
            boolean protectedSource, Permission permission, BooleanSupplier active,
            Predicate<byte[]> recognizedLink, Consumer<Permission> offer) throws IOException {
        CardWrite.requireActive(active);
        if (protectedSource) throw new IOException("Protected source card.");
        byte[] header = tag.read(0);
        TagMemory.requireWritable(header);
        byte[] cc = Arrays.copyOfRange(header, 12, 16);
        byte[] config = tag.read(16);
        if (config.length != 16 || (config[3] & 255) != 255 || config[4] != 0)
            throw new IOException("Restricted card configuration.");
        byte[] memory = tag.memory();
        if (memory.length != 48) throw new IOException("Incomplete user memory.");
        boolean formatted = Arrays.equals(cc, TagMemory.CC);
        byte[] empty = new byte[48];
        empty[0] = 3; empty[2] = (byte) 0xfe;
        if (operation == Operation.FORMAT && !MemoryPolicy.blank(memory))
            throw new IOException("Format requires a blank generic card.");
        if (operation == Operation.ERASE && (!formatted ||
                !(MemoryPolicy.blank(memory) || MemoryPolicy.terminatedEmptyNdef(memory)
                  || recognizedLink.test(memory))))
            throw new IOException("Unrecognized or unformatted card. Left unchanged.");
        CardWrite.requireActive(active);
        if (formatted && Arrays.equals(memory, empty)) return Result.VERIFIED;
        Permission current = new Permission(uid, operation, cc, memory);
        if (permission == null || !permission.matches(current)) {
            offer.accept(current);
            return Result.CONFIRM;
        }
        // Invalidate the NDEF first; never write UID, lock or configuration pages.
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
    private CardMaintenance() {}
}
