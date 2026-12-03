package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class YotoProcessingIdentityTest {
    @Test fun identityIsStableAcrossLibraryChanges() {
        val first = YotoClient.ownedAccountKey("""{"cards":[{"userId":"owner-a","cardId":"one"}]}""")
        val second = YotoClient.ownedAccountKey("""{"cards":[{"userId":"owner-a","cardId":"two"},{"userId":"owner-a","cardId":"three"}]}""")
        assertEquals(first, second)
        assertTrue(first.matches(Regex("[0-9a-f]{64}")))
        assertNotEquals(first, YotoClient.ownedAccountKey("""{"cards":[{"userId":"owner-b"}]}"""))
    }

    @Test fun rejectsUnverifiedOwnership() {
        listOf(
            """{"cards":[]}""",
            """{"cards":[{"userId":"a"},{"userId":"b"}]}""",
            """{"cards":[{"userId":"a"},{}]}""",
            """{"cards":[{"userId":null}]}""",
            """{"cards":[{"userId":" "}]}""",
            """{"cards":[{"userId":123}]}"""
        ).forEach { body ->
            assertThrows(RuntimeException::class.java) { YotoClient.ownedAccountKey(body) }
        }
    }
}
