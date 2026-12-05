package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class CanvaConnectionProfileTest {
    @Test fun validatesProfileWithoutRevealingBearer() {
        val session = "s".repeat(43)
        fun profile(url: String, token: String = session) = """{"endpoint":"$url","session":"$token"}"""
        assertEquals("https://gateway.example/", StudioCanvaConnection.importProfile(profile("https://gateway.example")).endpoint)
        for (url in listOf("http://gateway.example", "https://name:pass@gateway.example", "https://gateway.example/?secret=a")) {
            assertTrue(runCatching { StudioCanvaConnection.importProfile(profile(url)) }.isFailure)
        }
        assertTrue(runCatching { StudioCanvaConnection.importProfile(profile("https://gateway.example", "short")) }.isFailure)
    }
}
