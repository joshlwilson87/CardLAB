package com.cardlab.android.nfc;

import dev.dovie.yotocopy.TagMemory;
import java.util.Arrays;

public final class DestinationPolicyTest {
    private static final byte[] LINK = Payload.candidate("External12");
    private static final byte[] TEXT = {(byte) 0xd1, 1, 4, 0x54, 2, 'e', 'n', 'X'};
    private static int checks;

    private static void check(boolean pass) {
        if (!pass) throw new AssertionError("Destination policy check " + (checks + 1));
        checks++;
    }

    private static MemoryPolicy.Layout layout(byte[] data) {
        return MemoryPolicy.destinationLayout(data, ndef -> Arrays.equals(ndef, LINK) || Arrays.equals(ndef, TEXT));
    }

    public static void main(String[] args) {
        byte[] external = new byte[48];
        byte[] packed = Payload.pack(LINK);
        System.arraycopy(packed, 0, external, 4, LINK.length + 2);
        check(layout(external) == MemoryPolicy.Layout.NDEF); // Optional terminator, NULL padding
        external[LINK.length + 9] = (byte) 0xfe;
        external[47] = 9;
        check(layout(external) == MemoryPolicy.Layout.NDEF);
        check(layout(Payload.pack(TEXT)) == MemoryPolicy.Layout.NDEF);
        byte[] paddedEmptyNdef = new byte[48];
        paddedEmptyNdef[0] = 3;
        paddedEmptyNdef[5] = (byte) 0xfe;
        check(layout(paddedEmptyNdef) == MemoryPolicy.Layout.BLANK);
        paddedEmptyNdef[6] = 9;
        check(layout(paddedEmptyNdef) == MemoryPolicy.Layout.CLEARED_WITH_RESIDUAL);
        external[0] = 1;
        check(layout(external) == MemoryPolicy.Layout.UNSUPPORTED); // Lock Control TLV
        external[0] = 0;
        external[LINK.length + 6] = 2;
        check(layout(external) == MemoryPolicy.Layout.UNSUPPORTED); // Memory Control TLV
        external[LINK.length + 6] = 3;
        check(layout(external) == MemoryPolicy.Layout.UNSUPPORTED); // A second NDEF TLV
        external[LINK.length + 6] = 0;
        external[6] ^= 1;
        check(layout(external) == MemoryPolicy.Layout.UNSUPPORTED); // Fails NDEF validation

        for (MemoryPolicy.Layout layout : MemoryPolicy.Layout.values())
            check(DestinationPolicy.assess(layout, true, false) == DestinationPolicy.PROTECTED_DONOR);
        check(DestinationPolicy.assess(MemoryPolicy.Layout.BLANK, false, false) == DestinationPolicy.BLANK);
        check(DestinationPolicy.assess(MemoryPolicy.Layout.NDEF, false, false) == DestinationPolicy.NEEDS_PROVENANCE);
        check(DestinationPolicy.assess(MemoryPolicy.Layout.NDEF, true, true) == DestinationPolicy.CONFIRM);
        check(DestinationPolicy.assess(MemoryPolicy.Layout.UNSUPPORTED, false, true) == DestinationPolicy.UNSUPPORTED_CONTENT);

        byte[] header = new byte[16];
        byte[] config = new byte[16];
        System.arraycopy(TagMemory.CC, 0, header, 12, 4);
        config[3] = (byte) 0xff;
        check(CardHardware.assess(header, config) == CardHardware.WRITABLE);
        check(CardHardware.assess(header, null) == CardHardware.UNAVAILABLE);
        header[10] = 1;
        check(CardHardware.assess(header, config) == CardHardware.LOCKED);
        header[10] = 0;
        header[15] = 0x0f;
        check(CardHardware.assess(header, config) == CardHardware.UNRECOGNIZED_FORMAT);
        header[15] = 0;
        config[4] = 1;
        check(CardHardware.assess(header, config) == CardHardware.RESTRICTED);
        System.out.println(checks + " NFC destination and hardware policy checks passed");
    }
}
