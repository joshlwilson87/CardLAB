package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class ProbeBatchTest {
    @Test fun preservesOrderAndDuplicates() {
        val a = "https://example.org/recording-a.mp3"
        val b = "https://example.org/recording-b.m4a"
        assertEquals(listOf(a, b, a), parseProbeBatch("  $a\n\n$b\r\n$a"))
    }
    @Test fun rejectsInvalidOrCredentialedInput() {
        listOf("", "http://example.org/a", "file:///tmp/a", "https://user:pass@example.org/a",
            "https://example.org/a#fragment", "https:///missing-host").forEach {
            assertNull(parseProbeBatch(it))
        }
    }
    @Test fun limitsBatchAndIndividualUrlSize() {
        val a = "https://example.org/a"
        assertEquals(10, parseProbeBatch(List(10) { a }.joinToString("\n"))?.size)
        assertNull(parseProbeBatch(List(11) { a }.joinToString("\n")))
        assertNull(parseProbeBatch(a + "a".repeat(2048)))
    }
}
