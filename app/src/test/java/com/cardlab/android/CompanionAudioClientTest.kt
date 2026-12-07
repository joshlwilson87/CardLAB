package com.cardlab.android

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class CompanionAudioClientTest {
    @Test fun acceptsOnlyValidStatusTuples() {
        assertEquals(CompanionAudioStatus(2, 12, 12), CompanionAudioStatus.parse(longArrayOf(2, 12, 12)))
        assertEquals(CompanionAudioStatus(1, 0, null), CompanionAudioStatus.parse(longArrayOf(1, 0, -1)))
        for (invalid in listOf(longArrayOf(), longArrayOf(5, 1, 1), longArrayOf(2, 0, 0),
            longArrayOf(2, 1, 2), longArrayOf(1, 2, 1), longArrayOf(1, -1, -1),
            longArrayOf(1, COMPANION_AUDIO_LIMIT + 1, -1))) {
            assertTrue(runCatching { CompanionAudioStatus.parse(invalid) }.isFailure)
        }
    }

    @Test fun exactBoundedCopy() {
        val bytes = byteArrayOf(1, 2, 3)
        val output = ByteArrayOutputStream()
        copyCompanionResult(ByteArrayInputStream(bytes), output, 3) {}
        assertArrayEquals(bytes, output.toByteArray())
        for (length in listOf(0L, 2L, 4L, COMPANION_AUDIO_LIMIT + 1)) {
            assertTrue(runCatching {
                copyCompanionResult(ByteArrayInputStream(bytes), ByteArrayOutputStream(), length) {}
            }.isFailure)
        }
        assertTrue(runCatching {
            copyCompanionResult(ByteArrayInputStream(bytes), ByteArrayOutputStream(), 3) { error("Cancelled") }
        }.isFailure)
    }
}
