package com.cardlab.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VideoDiscoveryTest {
    private val track = ImportedTrack("Song", listOf("Artist"), 180_000)
    private val link = "https://www.youtube.com/watch?v=abcdefghijk"
    private val result = PublicVideoLookup(listOf(PublicVideoSuggestion(link, "Song", "Artist")), reliable = true)

    private fun recording(title: String = "Song", artist: String = "Artist", duration: Long = 180_000,
        version: String = "", url: String = link
    ) = JSONObject().put("title", title).put("length", duration).put("disambiguation", version)
        .put("artist-credit", JSONArray().put(JSONObject().put("name", artist)))
        .put("relations", JSONArray().put(JSONObject().put("type", "video")
            .put("url", JSONObject().put("resource", url))))

    @Test fun catalogueMatchWithoutIsrcRequiresTitleArtistAndDuration() {
        assertEquals(link, videoLinksForRecordings(track, listOf(recording()), false).matchedLink)
        assertNull(videoLinksForRecordings(track, listOf(recording(artist = "Other")), false).matchedLink)
        assertNull(videoLinksForRecordings(track, listOf(recording(duration = 205_000)), false).matchedLink)
        assertNull(videoLinksForRecordings(track.copy(durationMs = null), listOf(recording()), false).matchedLink)
        assertNull(videoLinksForRecordings(track, listOf(recording(title = "Another song")), false).matchedLink)
    }

    @Test fun alternateVersionsAndConflictingVideoLinksStayInReview() {
        listOf("live", "remix", "acoustic", "cover", "clean", "explicit").forEach { version ->
            val outcome = videoLinksForRecordings(track, listOf(recording(version = version)), false)
            assertNull(outcome.matchedLink)
            assertTrue(outcome.suggestions.isNotEmpty())
        }
        val other = recording(url = "https://youtu.be/ABCDEFGHIJK")
        assertEquals(2, videoLinksForRecordings(track, listOf(recording(), other), false).suggestions.size)
        assertNull(videoLinksForRecordings(track, listOf(recording(), other), false).matchedLink)
        assertNull(videoLinksForRecordings(track, listOf(recording()), false, allowAutomatic = false).matchedLink)
        assertNull(videoLinksForRecordings(track.copy(explicit = true), listOf(recording()), false).matchedLink)
        assertEquals(link, videoLinksForRecordings(track.copy(explicit = true), listOf(recording(version = "explicit")), false).matchedLink)
    }

    @Test fun reorderAndManualChoicesDoNotGetOverwrittenByBatchResult() {
        val other = track.copy(title = "Other track")
        val session = PlaylistReviewSession()
        session.restore(PlaylistReview("Draft", listOf(TrackReview(track), TrackReview(other))))
        val generation = session.videoGeneration
        session.move(0, 1)
        session.applyVideoResult(generation, track, result)
        val draft = session.draftWithVideos()!!
        assertNull(draft.rows[0].videoLookup)
        assertEquals(link, draft.rows[1].videoLookup?.matchedLink)
        assertNull(draft.rows[1].candidate)
        assertEquals(ReviewDecision.UNREVIEWED, draft.rows[1].decision)

        val manual = "https://www.youtube.com/watch?v=ABCDEFGHIJK"
        session.restore(PlaylistReview("Other draft", listOf(TrackReview(track, videoLink = manual),
            TrackReview(track, videoEdited = true))))
        session.applyVideoResult(generation, track, result)
        session.applyVideoResult(session.videoGeneration, track, result)
        val saved = session.draftWithVideos()!!
        assertEquals(manual, saved.rows.first().videoLink)
        assertNull(saved.rows[1].videoLookup)
    }

    @Test fun resultsRoundTripAndOnlyFailedOrUnmatchedTracksRetry() {
        assertEquals(result, readPublicVideoLookup(JSONObject(result.draftJson().toString())))
        val failed = PublicVideoLookup(failed = true)
        assertEquals(failed, readPublicVideoLookup(failed.draftJson()))
        assertFalse(TrackReview(track, videoLookup = result).canDiscoverVideo(retry = true))
        assertTrue(TrackReview(track, videoLookup = failed).canDiscoverVideo(retry = true))
        assertTrue(TrackReview(track, videoLookup = PublicVideoLookup()).canDiscoverVideo(retry = true))
        assertFalse(TrackReview(track, videoEdited = true).canDiscoverVideo(retry = true))
    }

    @Test fun batchDeduplicatesTracksAndCancellationStopsApplyingResults() = runBlocking {
        var calls = 0
        discoverPublicVideos(listOf(track, track.copy(sourceId = "duplicate")), { calls++; result }) { _, _ -> }
        assertEquals(1, calls)
        val requested = CompletableDeferred<Unit>()
        val pending = CompletableDeferred<PublicVideoLookup>()
        val job = launch {
            discoverPublicVideos(listOf(track, track.copy(title = "Other")), {
                calls++
                requested.complete(Unit)
                pending.await()
            }) { _, _ -> fail("Cancelled lookup must not apply.") }
        }
        requested.await()
        job.cancelAndJoin()
        pending.complete(result)
        assertEquals(2, calls)
    }
}
