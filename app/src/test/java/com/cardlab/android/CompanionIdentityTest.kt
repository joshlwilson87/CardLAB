package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class CompanionIdentityTest {
    private val signer = "a".repeat(64)
    @Test fun exactSignerSetRequired() {
        assertTrue(CompanionIdentity.trustedSigners(setOf(signer), setOf(signer)))
        assertFalse(CompanionIdentity.trustedSigners(emptySet(), emptySet()))
        assertFalse(CompanionIdentity.trustedSigners(setOf(signer), emptySet()))
        assertFalse(CompanionIdentity.trustedSigners(setOf(signer), setOf("b".repeat(64))))
        assertFalse(CompanionIdentity.trustedSigners(setOf(signer), setOf(signer, "b".repeat(64))))
        assertFalse(CompanionIdentity.trustedSigners(setOf("invalid"), setOf("invalid")))
    }
}
