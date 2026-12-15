package com.cardlab.android.nfc;

import java.io.IOException;

/** Shared user-area assignment policy. Hardware is checked independently before using it. */
enum DestinationPolicy {
    BLANK("Blank generic destination"),
    CONFIRM("Confirmation required to replace existing data on this generic card"),
    PROTECTED_DONOR("CardLAB protects this donor. No verified destination record exists for this card. Use another generic destination."),
    UNSUPPORTED_CONTENT("Unrecognized or restricted user-area layout. CardLAB left the card unchanged.");

    final String description;

    DestinationPolicy(String description) { this.description = description; }

    static DestinationPolicy assess(MemoryPolicy.Layout layout, boolean donor, boolean verifiedDestination) {
        if (donor && !verifiedDestination) return PROTECTED_DONOR;
        return switch (layout) {
            case BLANK -> donor ? CONFIRM : BLANK;
            case NDEF, CLEARED_WITH_RESIDUAL -> CONFIRM;
            case UNSUPPORTED -> UNSUPPORTED_CONTENT;
        };
    }

    boolean eligible() { return this == BLANK || this == CONFIRM; }

    void requireEligible() throws IOException {
        if (!eligible()) throw new IOException(description);
    }
}
