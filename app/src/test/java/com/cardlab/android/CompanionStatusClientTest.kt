package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class CompanionStatusClientTest {
    @Test fun acceptsOnlyKnownProtocol() {
        assertTrue(CompanionStatusClient.compatibleProtocol(1))
        assertTrue(CompanionStatusClient.compatibleProtocol(2))
        for (version in listOf(Int.MIN_VALUE, -1, 0, 3, Int.MAX_VALUE)) {
            assertFalse(CompanionStatusClient.compatibleProtocol(version))
        }
    }
}
