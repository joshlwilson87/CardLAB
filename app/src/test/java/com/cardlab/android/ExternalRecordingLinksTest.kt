package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl

class ExternalRecordingLinksTest {
    @Test fun publicSearchUsesOnlyTitleAndArtist() {
        val track = ImportedTrack("Song & title", listOf("Artist"), 1000, sourceId = "private")
        val url = youtubeSearchLink(track).toHttpUrl()
        assertEquals("www.youtube.com", url.host)
        assertEquals("Song & title Artist", url.queryParameter("search_query"))
        assertFalse(url.toString().contains("private"))
    }
    @Test fun userVideoLinksAreCanonicalAndNotMediaSources() {
        val expected = "https://www.youtube.com/watch?v=abcdefghijk"
        assertEquals(expected, canonicalYoutubeVideo("https://youtu.be/abcdefghijk?si=discard"))
        assertEquals(expected, canonicalYoutubeVideo(expected + "&list=discard"))
        for (bad in listOf("http://youtu.be/abcdefghijk", "https://youtube.com.evil.example/watch?v=abcdefghijk",
            "https://www.youtube.com/results?search_query=song", "https://user@youtu.be/abcdefghijk",
            "https://youtu.be/short", expected + "&v=other")) assertNull(canonicalYoutubeVideo(bad))
        val row = TrackReview(ImportedTrack("Song", emptyList(), null), videoLink = expected)
        assertNull(row.candidate)
        assertFalse(PlaylistReview("List", listOf(row)).ready)
    }
    @Test fun filenameFallbackSuggestsButDoesNotChangeMetadata() {
        val track = ImportedTrack("Song", listOf("Artist"), 180000)
        val file = AudioCandidate("Artist - Song", emptyList(), 180000, AudioOrigin.LOCAL_FILE, "content://test/1")
        assertEquals(listOf(file), localReviewMatches(track, listOf(file)))
        assertTrue(localReviewMatches(track, listOf(file.copy(title = "Different - Song"))).isEmpty())
        assertTrue(localReviewMatches(track, listOf(file.copy(durationMs = 250000))).isEmpty())
        assertTrue(localReviewMatches(track, listOf(file.copy(origin = AudioOrigin.AUTHORIZED_DOWNLOAD))).isEmpty())
    }
}
