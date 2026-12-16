package com.cardlab.android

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
}
