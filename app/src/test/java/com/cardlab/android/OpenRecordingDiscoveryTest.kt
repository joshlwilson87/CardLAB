package com.cardlab.android

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OpenRecordingDiscoveryTest {
    private fun commons(license: String, declared: String, restrictions: String = "", host: String = "upload.wikimedia.org"): JSONObject {
        fun value(s: String) = JSONObject().put("value", s)
        val ext = JSONObject().put("License", value(license)).put("LicenseShortName", value(declared))
            .put("Restrictions", value(restrictions)).put("Artist", value("Composition: John Newton; Performance: Example Band"))
        val file = JSONObject().put("title", "File:Amazing Grace - Example Band.mp3").put("imageinfo", JSONArray().put(
            JSONObject().put("mime", "audio/mpeg").put("url", "https://$host/wikipedia/commons/example.mp3?utm_source=test")
                .put("extmetadata", ext).put("metadata", JSONArray().put(JSONObject().put("name", "playtime_seconds").put("value", 123)))))
        return JSONObject().put("query", JSONObject().put("pages", JSONObject().put("1", file)))
    }

    @Test fun commonsRequiresRecordingSpecificPermissionAndTrustedAssetHost() {
        val match = CommonsRecordingDiscovery.parse(commons("pd", "Public domain")).single()
        assertEquals("Amazing Grace", match.title)
        assertEquals(listOf("Example Band"), match.artists)
        assertEquals(123000L, match.durationMs)
        assertEquals("Public domain", match.provenance?.permission)
        assertEquals("John Newton", match.composer)
        assertFalse(match.reference.contains('?'))
        assertTrue(CommonsRecordingDiscovery.parse(commons("other", "Copyrighted")).isEmpty())
        assertTrue(CommonsRecordingDiscovery.parse(commons("pd", "Public domain", restrictions = "Restricted")).isEmpty())
        assertTrue(CommonsRecordingDiscovery.parse(commons("pd", "Public domain", host = "unknown.example")).isEmpty())
    }

    @Test fun archiveUsesOpenOriginalMediaAndRejectsRestrictedOrMixedItems() {
        val content = JSONObject("""{"metadata":{"identifier":"example","mediatype":"audio","title":"Amazing Grace","licenseurl":"http://creativecommons.org/publicdomain/zero/1.0/"},"files":[{"name":"Song space.mp3","source":"original","length":"42.2"},{"name":"work.ogg","source":"derivative"}]}""")
        val candidate = requireNotNull(ArchiveRecordingDiscovery.parseItem("example", content))
        assertEquals("CC0", candidate.provenance?.permission)
        assertEquals(42200L, candidate.durationMs)
        assertEquals("https://archive.org/download/example/Song%20space.mp3", candidate.reference)
        val metadata = content.getJSONObject("metadata")
        metadata.put("access-restricted-item", "true")
        assertNull(ArchiveRecordingDiscovery.parseItem("example", content))
        metadata.remove("access-restricted-item")
        content.getJSONArray("files").put(JSONObject().put("name", "second.mp3").put("source", "original"))
        assertNull(ArchiveRecordingDiscovery.parseItem("example", content))
    }

    @Test fun archiveNormalizesTrackTagsOnlyWhenTheItemCorroboratesThem() {
        val content = JSONObject("""{"metadata":{"identifier":"song","mediatype":"audio","title":"Choir - Amazing Grace","licenseurl":"https://creativecommons.org/publicdomain/zero/1.0/"},"files":[{"name":"track.mp3","source":"original","title":"Choir - Hymn Album - 01 - Amazing Grace"}]}""")
        val candidate = requireNotNull(ArchiveRecordingDiscovery.parseItem("song", content))
        assertEquals("Amazing Grace", candidate.title)
        assertEquals(listOf("Choir"), candidate.artists)
        assertEquals("Hymn Album", candidate.album)
        content.getJSONObject("metadata").put("title", "Unrelated release")
        assertEquals("Choir - Hymn Album - 01 - Amazing Grace", ArchiveRecordingDiscovery.parseItem("song",content)?.title)
    }

    @Test fun excludesUnknownRestrictedAndAttributionDependentLicenses() {
        assertEquals("CC0", recordingPermission("https://creativecommons.org/publicdomain/zero/1.0/"))
        assertNull(recordingPermission("https://creativecommons.org/licenses/by/4.0/"))
        assertNull(recordingPermission("https://creativecommons.org/licenses/by-nc-nd/4.0/"))
        assertNull(recordingPermission("https://creativecommons.org.example/publicdomain/zero/1.0/"))
    }

    @Test fun cachesDuplicateQueriesAndRefreshesAnExplicitUnmatchedRetry() = runBlocking {
        var calls = 0
        val source = CachedRecordingDiscovery(AudioDiscovery { calls++; emptyList() })
        source.discover(ImportedTrack("Amazing Grace", emptyList(), null))
        source.discover(ImportedTrack("Amazing Grace (Live)", listOf("Different"), 123000))
        assertEquals(1, calls)
        source.retry(ImportedTrack("Amazing Grace", emptyList(), null))
        assertEquals(2, calls)
    }

    @Test fun matchLabelsDistinguishIdentityAndAlternativePerformers() {
        val track = ImportedTrack("Amazing Grace", listOf("Choir A"), 180_000, isrc = "USABC1234567")
        val candidate = AudioCandidate("Amazing Grace", listOf("Choir B"), 180_000, AudioOrigin.LOCAL_FILE, "content://recording")
        assertEquals(RecordingMatch.ALTERNATIVE, AudioMatcher.score(track, candidate).match)
        assertEquals(RecordingMatch.EXACT, AudioMatcher.score(track, candidate.copy(isrc = "US-ABC-12-34567")).match)
        assertEquals(RecordingMatch.PROBABLE, AudioMatcher.score(track, candidate.copy(artists = track.artists)).match)
        assertFalse(eligibleForBulkApproval(TrackReview(track, candidate)))
    }

    @Test fun fifteenTrackReviewPreservesDuplicatesAndPersistsRightsInJobs() {
        val track = ImportedTrack("A deliberately long hymn title heard in multiple arrangements", listOf("Choir"), 180_000)
        val evidence = RecordingProvenance("Internet Archive", "CC0", "https://archive.org/details/example")
        val candidate = AudioCandidate(track.title, track.artists, 180_000, AudioOrigin.AUTHORIZED_DOWNLOAD,
            "approved-audio:" + "a".repeat(64), provenance = evidence)
        val unmatched = TrackReview(ImportedTrack("Unmatched", emptyList(), null))
        val draft = PlaylistReview("15 hymns", List(13) { TrackReview(track, candidate).approve() } + unmatched + unmatched.skip())
        assertEquals(ReviewCounts(13, 1, 13, 1), reviewCounts(draft))
        assertFalse(draft.ready)
        val approved = draft.copy(rows = draft.rows.map { if (it.candidate == null) it.skip() else it })
        val job = AudioJob(collection = AudioCollection.from(approved), accountKey = "account")
        val read = AudioJobCodec.decode(AudioJobCodec.encode(job))
        assertEquals((0..12).toList(), read.collection.items.map { it.occurrence })
        assertTrue(read.collection.items.all { it.source.provenance == evidence })
    }
}
