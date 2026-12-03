package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class YotoProcessingIdentityTest {
    @Test fun subjectWorksWithoutAnyPlaylistsAndIsStableAcrossProfileChanges() {
        val first = YotoClient.processingSubjectKey("""{"sub":"auth0|a"}""")
        val second = YotoClient.processingSubjectKey("""{"sub":"auth0|a","name":"New name"}""")
        assertEquals(first, second)
        assertTrue(first.matches(Regex("[0-9a-f]{64}")))
        assertNotEquals(first, YotoClient.processingSubjectKey("""{"sub":"auth0|b"}"""))
    }

    @Test fun rejectsMissingAndInvalidSubjects() {
        listOf("{}", """{"sub":null}""", """{"sub":" "}""", """{"sub":123}""",
            """{"sub":"a b"}""", """{"cards":[{"userId":"a"}]}""").forEach { body ->
            assertThrows(IllegalArgumentException::class.java) { YotoClient.processingSubjectKey(body) }
        }
    }
}
