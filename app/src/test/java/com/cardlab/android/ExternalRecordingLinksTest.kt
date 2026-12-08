package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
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
    @Test fun returnPrefillsOnlyNewValidPublicVideoIntoEmptyField() {
        val url = "https://www.youtube.com/watch?v=abcdefghijk"
        assertEquals(url, returnedVideoLink("", 100, 101, "https://youtu.be/abcdefghijk?si=discard"))
        assertEquals("", returnedVideoLink("", 100, 99, url))
        assertEquals("", returnedVideoLink("", 100, 101, "unrelated private text"))
        assertEquals("", returnedVideoLink("", 100, 101, null))
        assertEquals("existing edit", returnedVideoLink("existing edit", 100, 101, url))
    }
    @Test fun strongFilenameSuggestionBeatsWeakTitleOnlyMatch() {
        val track = ImportedTrack("Song", listOf("Artist"), 180000)
        val weak = AudioCandidate("Song", listOf("Other"), null, AudioOrigin.LOCAL_FILE, "content://test/weak")
        val strong = AudioCandidate("Artist - Song", emptyList(), 180000, AudioOrigin.LOCAL_FILE, "content://test/strong")
        assertEquals(listOf(strong, weak), localReviewMatches(track, listOf(weak, strong)))
    }
    @Test fun filenameFallbackSuggestsButDoesNotChangeMetadata() {
        val track = ImportedTrack("Song", listOf("Artist"), 180000)
        val file = AudioCandidate("Artist - Song", emptyList(), 180000, AudioOrigin.LOCAL_FILE, "content://test/1")
        assertEquals(listOf(file), localReviewMatches(track, listOf(file)))
        assertTrue(localReviewMatches(track, listOf(file.copy(title = "Different - Song"))).isEmpty())
        assertTrue(localReviewMatches(track, listOf(file.copy(durationMs = 250000))).isEmpty())
        assertTrue(localReviewMatches(track, listOf(file.copy(origin = AudioOrigin.AUTHORIZED_DOWNLOAD))).isEmpty())
    }
    @Test fun folderImportCanMatchTaggedArtistAfterPipeSuffix() {
        val title = "Praise (feat. Brandon Lake, Chris Brown & Chandler Moore)"
        val track = ImportedTrack(title, listOf("Elevation Worship", "Brandon Lake"), 304000)
        val file = AudioCandidate("$title | Elevation Worship", listOf("Elevation Worship"), 304000,
            AudioOrigin.LOCAL_FILE, "content://test/praise")
        assertEquals(0, AudioMatcher.score(track, file).confidence)
        val matches = localReviewMatches(track, listOf(file))
        assertEquals(listOf(file), matches)
        assertEquals(file, automaticLocalRecording(track, matches))
        assertEquals(95, localReviewScore(track, file).confidence)
        assertEquals(RecordingMatch.UNCERTAIN, localReviewScore(track, file).match)
        assertNull(automaticLocalRecording(track, matches + file.copy(reference = "content://test/duplicate")))
    }

    @Test fun localMatchingDoesNotSelectAnotherEditionOrAnUnrelatedChannel() {
        val track = ImportedTrack("Payphone (Explicit)", listOf("Maroon 5"), 223000)
        val clean = AudioCandidate("Payphone (Clean Version) | Maroon 5", listOf("Maroon 5"), 223000,
            AudioOrigin.LOCAL_FILE, "content://test/clean")
        val unrelated = clean.copy(title = "Payphone (Explicit) | Music Vibes", artists = listOf("Music Vibes"))
        assertNull(automaticLocalRecording(track, localReviewMatches(track, listOf(clean, unrelated))))
    }

    @Test fun folderAndPickerUrisForOneDocumentDoNotCreateAnAmbiguousTie() {
        val track = ImportedTrack("Praise", listOf("Elevation Worship"), 304000)
        val file = AudioCandidate("Praise", track.artists, 304000, AudioOrigin.LOCAL_FILE,
            "content://com.android.externalstorage.documents/document/primary%3ADownload%2FPraise.m4a")
        val folderFile = file.copy(reference =
            "content://com.android.externalstorage.documents/tree/primary%3ADownload/document/primary%3ADownload%2FPraise.m4a")
        assertEquals(listOf(file), localReviewMatches(track, listOf(file, folderFile)))
        assertEquals(file, automaticLocalRecording(track, listOf(file, folderFile)))
        assertNull(automaticLocalRecording(track, listOf(file, file.copy(reference = file.reference.replace("Praise", "Praise2")))))
    }

    @Test fun folderMatchUsesFilenameWithFeaturedCreditsAndShortVideoIntro() {
        val track = ImportedTrack("Praise (feat. Brandon Lake)", listOf("Elevation Worship", "Brandon Lake"), 304000)
        val file = AudioCandidate("Audio download", emptyList(), 319000, AudioOrigin.LOCAL_FILE,
            "content://test/praise", fileTitle = "Praise|Elevation Worship (Official Video)")
        val matches = localReviewMatches(track, listOf(file))
        val session = PlaylistReviewSession()
        val review = PlaylistReview("List", listOf(TrackReview(track)))
        session.restore(review)
        assertEquals(1, session.applyLocalMatches(review, listOf(matches)))
        assertEquals(file, session.review!!.rows.single().candidate)
        assertEquals(ReviewDecision.UNREVIEWED, session.review!!.rows.single().decision)
        val live = file.copy(fileTitle = "Praise (Live)|Elevation Worship")
        assertNull(automaticLocalRecording(track, localReviewMatches(track, listOf(live))))
    }

    @Test fun musicBrainzOffersOnlyOneCanonicalLinkForMatchingRecordings() {
        val track = ImportedTrack("Song", listOf("Artist"), 180000)
        fun relation(type: String, resource: String) =
            JSONObject().put("type", type).put("url", JSONObject().put("resource", resource))
        fun response(vararg rows: JSONObject) = JSONObject().put("recordings", JSONArray(rows.toList()))
        fun recording(vararg links: JSONObject) = JSONObject().put("title", "Song").put("length", 180000)
            .put("relations", JSONArray(links.toList()))

        val link = relation("free streaming", "https://youtu.be/abcdefghijk?si=discard")
        val duplicate = relation("video", "https://www.youtube.com/watch?v=abcdefghijk")
        val other = relation("video", "https://www.youtube.com/watch?v=ABCDEFGHIJK")
        val music = relation("free streaming", "https://music.youtube.com/watch?v=ABCDEFGHIJK")
        val unsafe = relation("video", "https://youtube.com.evil.example/watch?v=abcdefghijk")
        val unrelated = relation("covers and versions", "https://youtu.be/ABCDEFGHIJK")
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk",
            uniqueMusicBrainzVideo(track, response(recording(link, duplicate, unsafe, unrelated, music))))
        assertNull(uniqueMusicBrainzVideo(track, response(recording(link, other))))
        assertEquals("https://www.youtube.com/watch?v=abcdefghijk",
            uniqueMusicBrainzVideo(track, response(recording(link), recording(music))))
        assertNull(uniqueMusicBrainzVideo(track, response(recording(link).put("length", 240000))))
        assertNull(uniqueMusicBrainzVideo(track, response(recording(unsafe, unrelated))))
    }

}
