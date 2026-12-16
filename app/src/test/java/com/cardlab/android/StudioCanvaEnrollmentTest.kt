package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class StudioCanvaEnrollmentTest {
    @Test fun pendingClaimPersistsWithTheSameProofAndUsesTheServerHashFormat() {
        val proof = canvaNonce()
        assertTrue(proof.matches(Regex("[A-Za-z0-9_-]{43}")))
        assertNotEquals(proof, canvaNonce())
        val pending = StudioCanvaEnrollmentState("attempt", proof, 1234567)
        assertEquals(pending, StudioCanvaEnrollmentState.decode(pending.encode()))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            StudioCanvaEnrollmentState.challenge("abc"))
    }
}
