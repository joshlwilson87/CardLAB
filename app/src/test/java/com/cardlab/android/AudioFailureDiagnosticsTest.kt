package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class AudioFailureDiagnosticsTest {
    @Test fun statusOnlyFailure() {
        requireYotoSuccess(200)
        val failure = runCatching { requireYotoSuccess(403) }.exceptionOrNull() as YotoHttpFailure
        assertEquals(403, failure.status)
        assertEquals("Yoto HTTP 403", failure.message)
    }
}
