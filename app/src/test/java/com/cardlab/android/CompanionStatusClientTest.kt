package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class CompanionStatusClientTest {
    @Test fun acceptsOnlyKnownProtocol() {
        assertTrue(CompanionStatusClient.compatibleProtocol(1))
        for (version in listOf(Int.MIN_VALUE, -1, 0, 2, Int.MAX_VALUE)) {
            assertFalse(CompanionStatusClient.compatibleProtocol(version))
        }
    }
}
