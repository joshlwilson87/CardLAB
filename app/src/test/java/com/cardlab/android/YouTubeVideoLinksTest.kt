package com.cardlab.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class YouTubeVideoLinksTest {
    private val track = ImportedTrack("Song", listOf("Artist"), 180_000)
    private val link = "https://www.youtube.com/watch?v=abcdefghijk"

    private fun video(
        title: String = "Song",
        channel: String = "Artist - Topic",
        duration: String = "PT3M",
        id: String = "abcdefghijk",
        privacy: String = "public"
    ) = JSONObject().put("id", id)
        .put("snippet", JSONObject().put("title", title).put("channelTitle", channel))
        .put("contentDetails", JSONObject().put("duration", duration))
        .put("status", JSONObject().put("privacyStatus", privacy).put("uploadStatus", "processed"))

    @Test fun onlyUniqueArtistTopicMatchWithCloseDurationCanBeSavedAutomatically() {
        val reliable = rankYouTubeVideos(track, listOf(video(), video(channel = "A cover band", id = "ABCDEFGHIJK")))
        assertEquals(link, reliable.matchedLink)
        assertEquals("Reliable match", reliable.diagnostic)
        for (item in listOf(video(channel = "Artist"), video(channel = "Impostor"),
            video(duration = "PT3M10S"), video(duration = "invalid"))) {
            val result = rankYouTubeVideos(track, listOf(item))
            assertNull(result.matchedLink)
            assertEquals("Needs review", result.diagnostic)
        }
        assertNull(rankYouTubeVideos(track.copy(durationMs = null), listOf(video())).matchedLink)
    }

    @Test fun mismatchedVersionsAndRatingsAreNeverAutoSelected() {
        listOf("Live", "Remix", "Acoustic", "Cover", "Clean", "Explicit", "Instrumental").forEach {
            val result = rankYouTubeVideos(track, listOf(video(title = "Song ($it)")))
            assertNull(it, result.matchedLink)
            assertEquals(1, result.suggestions.size)
        }
        assertNull(rankYouTubeVideos(track.copy(explicit = true), listOf(video())).matchedLink)
        assertEquals(link, rankYouTubeVideos(track.copy(title = "Song - Live"),
            listOf(video(title = "Artist - Song (Live) (Official Video)"))).matchedLink)
    }

    @Test fun equallyPlausiblePublicResultsNeedReviewAndNonPublicResultsAreExcluded() {
        val ambiguous = rankYouTubeVideos(track, listOf(video(), video(id = "ABCDEFGHIJK", channel = "ArtistVEVO")))
        assertEquals(2, ambiguous.suggestions.size)
        assertNull(ambiguous.matchedLink)
        val hidden = rankYouTubeVideos(track, listOf(video(privacy = "unlisted"), video(privacy = "private"),
            video(title = "Unrelated"), video(id = "wrong")))
        assertTrue(hidden.suggestions.isEmpty())
        assertEquals("No results found", hidden.diagnostic)
    }

    @Test fun providersReportQuotaCredentialsAndAvailabilitySeparately() {
        val quota = JSONObject().put("error", JSONObject().put("errors",
            JSONArray().put(JSONObject().put("reason", "quotaExceeded"))))
        assertEquals(VideoLookupStatus.QUOTA_EXHAUSTED, youtubeFailure(403, quota))
        assertEquals(VideoLookupStatus.QUOTA_EXHAUSTED, youtubeFailure(429, JSONObject()))
        assertEquals(VideoLookupStatus.KEY_REJECTED, youtubeFailure(403, JSONObject()))
        assertEquals(VideoLookupStatus.UNAVAILABLE, youtubeFailure(503, JSONObject()))
        val result = PublicVideoLookup(failed = true, status = VideoLookupStatus.KEY_REQUIRED)
        assertEquals(result, readPublicVideoLookup(result.draftJson()))
        assertTrue(TrackReview(track, videoLookup = result).canDiscoverVideo(retry = true))
    }

    @Test fun temporaryYouTubeMetadataExpiresWithoutTouchingManualLinks() {
        val result = rankYouTubeVideos(track, listOf(video()))
        assertEquals(result, readPublicVideoLookup(result.draftJson()))
        assertNull(readPublicVideoLookup(result.copy(youtubeAt = 1L).draftJson()))
    }
}
