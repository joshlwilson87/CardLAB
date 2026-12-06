package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class MyoLimitsTest {
    private fun track(seconds: Double, bytes: Long) =
        YotoTranscodedAudio("hash", seconds, bytes, "mp3", "mono")

    @Test fun shapeBoundaries() {
        requireMyoShape("x".repeat(140), 100)
        assertEquals(MyoLimit.TITLE, myoShapeIssue("x".repeat(141), 1))
        assertEquals(MyoLimit.TRACK_COUNT, myoShapeIssue("Mix", 101))
        assertEquals(MyoLimit.EMPTY, myoShapeIssue("Mix", 0))
    }

    @Test fun readyAudioBoundariesAndDuplicateOccurrences() {
        val audio = track(3600.0, 100_000_000)
        requireMyoReadyAudio(List(5) { audio })
        val error = assertThrows(MyoLimitFailure::class.java) { requireMyoReadyAudio(List(6) { audio }) }
        assertEquals(MyoLimit.TOTAL_DURATION, error.limit)
        assertEquals(MyoLimit.TOTAL_SIZE, assertThrows(MyoLimitFailure::class.java) {
            requireMyoReadyAudio(List(6) { track(1.0, 100_000_000) })
        }.limit)
        assertEquals(MyoLimit.TRACK_SIZE, assertThrows(MyoLimitFailure::class.java) {
            requireMyoReadyAudio(listOf(track(1.0, 100_000_001)))
        }.limit)
        assertEquals(MyoLimit.TRACK_DURATION, assertThrows(MyoLimitFailure::class.java) {
            requireMyoReadyAudio(listOf(track(3600.01, 1)))
        }.limit)
    }
}
