package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class CompanionFailureTest {
    @Test fun safeNumericDiagnostics() {
        assertEquals("Audio source returned HTTP 403.", CompanionSourceFailure(403).safeDetail())
        assertTrue(CompanionSourceFailure(2).safeDetail().contains("DNS"))
        assertTrue(CompanionSourceFailure(3).safeDetail().contains("timed out"))
        assertTrue(CompanionSourceFailure(4).safeDetail().contains("TLS"))
        assertTrue(CompanionSourceFailure(900).safeDetail().contains("without a diagnostic"))
    }
}
