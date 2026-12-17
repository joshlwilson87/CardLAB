package com.cardlab.android

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class YotoPlaylistEditDraftTest {
    private fun card(): JSONObject {
        val audio = YotoTranscodedAudio("abc123", 12.5, 1000, "mp3", "mono")
        return YotoAudioPayload.create("Mix", listOf(
            CloudTrack(1, "First", audio.receipt()),
            CloudTrack(2, "Second", audio.receipt()),
            CloudTrack(3, "Third", audio.receipt())
        ), existing = CloudPlaylistReceipt("abc12")).apply {
            getJSONObject("content").getJSONArray("chapters").getJSONObject(1)
                .put("customMetadata", "keep")
        }
    }

    @Test fun editsPreserveRecordingAndMetadata() {
        val original = card()
        val before = original.toString()
        val draft = YotoPlaylistEditDraft(original)
        draft.move(1, 0)
        draft.rename(0, "Renamed")
        draft.remove(2)
        assertEquals(2, draft.size)
        assertEquals("Renamed", draft.trackTitle(0))
        val chapter = draft.snapshotChapters().getJSONObject(0)
        assertEquals("keep", chapter.getString("customMetadata"))
        val track = chapter.getJSONArray("tracks").getJSONObject(0)
        assertEquals("Renamed", track.getString("title"))
        assertEquals("yoto:#abc123", track.getString("trackUrl"))
        assertEquals(before, original.toString())
        assertEquals(before, draft.originalCard().toString())
    }

    @Test fun snapshotsCannotMutateDraft() {
        val draft = YotoPlaylistEditDraft(card())
        draft.snapshotChapters().getJSONObject(0).put("title", "Changed")
        draft.originalCard().put("title", "Changed")
        assertEquals("First", draft.trackTitle(0))
        assertEquals("Mix", draft.title)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsStreamingTrack() {
        val original = card()
        original.getJSONObject("content").getJSONArray("chapters").getJSONObject(0)
            .getJSONArray("tracks").getJSONObject(0).put("trackUrl", "https://example.com/stream")
        YotoPlaylistEditDraft(original)
    }

    @Test fun structuralComparisonIgnoresObjectOrderButNotTrackOrder() {
        assertTrue(playlistJsonEqual(
            JSONObject("""{"duration":12,"tracks":[1,2]}"""),
            JSONObject("""{"tracks":[1,2],"duration":12.0}""")
        ))
        assertFalse(playlistJsonEqual(
            JSONObject("""{"tracks":[1,2]}"""),
            JSONObject("""{"tracks":[2,1]}""")
        ))
        assertFalse(playlistJsonEqual(
            JSONObject("""{"cover":null}"""), JSONObject("{}")
        ))
    }

    @Test fun saveKeepsIdentityCoverKeysAndUpdatesTotals() {
        val original = card()
        original.getJSONObject("metadata").put("cover", JSONObject().put("imageL", "cover"))
        val draft = YotoPlaylistEditDraft(original)
        draft.move(1, 0)
        draft.remove(2)
        val payload = draft.savePayload()
        assertEquals("abc12", payload.getString("cardId"))
        val metadata = payload.getJSONObject("metadata")
        assertEquals("cover", metadata.getJSONObject("cover").getString("imageL"))
        assertEquals(25.0, metadata.getJSONObject("media").getDouble("duration"), 0.001)
        assertEquals(2000L, metadata.getJSONObject("media").getLong("fileSize"))
        val chapters = payload.getJSONObject("content").getJSONArray("chapters")
        assertEquals("02", chapters.getJSONObject(0).getString("key"))
        assertEquals("01", chapters.getJSONObject(1).getString("key"))
    }

    @Test fun lostSaveResponseIsVerifiedAgainstOriginalIdWithoutRepeatingPost() = runBlocking {
        var remote = card().apply {
            getJSONObject("metadata").put("cover", JSONObject().put("imageL", "original-cover"))
        }
        val draft = YotoPlaylistEditDraft(remote)
        draft.replaceAudio(1, YotoTranscodedAudio("replacement", 30.0, 2000, "mp3", "mono").receipt(), "Replacement")
        val calls = mutableListOf<String>()
        var posted: JSONObject? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val operation = "${request.method} ${request.url.encodedPath}"
            calls.add(operation)
            val body = when (operation) {
                "GET /content/mine" -> """{"cards":[{"cardId":"abc12"}]}"""
                "GET /content/abc12" -> JSONObject().put("card", remote).toString()
                "POST /content" -> {
                    val sent = Buffer()
                    requireNotNull(request.body).writeTo(sent)
                    posted = JSONObject(sent.readUtf8())
                    remote = JSONObject(requireNotNull(posted).toString())
                    remote.getJSONObject("content").getJSONArray("chapters").getJSONObject(1)
                        .getJSONArray("tracks").getJSONObject(0).put("uid", "assigned-by-yoto")
                    throw java.io.IOException("Simulated lost response after update")
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val gateway = YotoAudioGateway({ "mock-token" }, { "audio/mpeg" }, client = client)
        gateway.saveEditDraft(draft)
        assertEquals(listOf("GET /content/mine", "GET /content/abc12", "POST /content", "GET /content/abc12"), calls)
        val payload = requireNotNull(posted)
        assertEquals("abc12", payload.getString("cardId"))
        assertEquals("original-cover", payload.getJSONObject("metadata").getJSONObject("cover").getString("imageL"))
        val chapters = payload.getJSONObject("content").getJSONArray("chapters")
        assertEquals(listOf("First", "Replacement", "Third"), (0 until 3).map { chapters.getJSONObject(it).getString("title") })
        val replacement = chapters.getJSONObject(1)
        assertEquals("02", replacement.getString("key"))
        assertEquals("keep", replacement.getString("customMetadata"))
        assertEquals("yoto:#replacement", replacement.getJSONArray("tracks").getJSONObject(0).getString("trackUrl"))
    }
    @Test fun appendAndReplaceReusePreparedAudio() {
        val draft = YotoPlaylistEditDraft(card())
        val audio = YotoTranscodedAudio("new456", 20.0, 2000, "mp3", "stereo").receipt()
        draft.append(CloudTrack(4, "Fourth", audio))
        draft.replaceAudio(1, audio)
        val chapters = draft.savePayload().getJSONObject("content").getJSONArray("chapters")
        assertEquals(4, chapters.length())
        assertEquals("04", chapters.getJSONObject(3).getString("key"))
        assertEquals("Second", chapters.getJSONObject(1).getString("title"))
        assertEquals("keep", chapters.getJSONObject(1).getString("customMetadata"))
        for (index in listOf(1, 3)) {
            val track = chapters.getJSONObject(index).getJSONArray("tracks").getJSONObject(0)
            assertEquals("yoto:#new456", track.getString("trackUrl"))
            assertEquals(2000L, track.getLong("fileSize"))
        }
    }
}
