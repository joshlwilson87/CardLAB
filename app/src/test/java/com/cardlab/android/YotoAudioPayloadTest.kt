package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class YotoAudioPayloadTest {
    private val audio = YotoTranscodedAudio("abc123", 12.5, 1000, "mp3", "mono")
    private val tracks = listOf(CloudTrack(4, "First", audio.receipt()),
        CloudTrack(1, "Second", audio.receipt()))

    @Test fun receiptRoundTrip() {
        assertEquals(audio, YotoTranscodedAudio.fromReceipt(audio.receipt()))
    }

    @Test fun preservesOrderAndDuplicates() {
        val payload = YotoAudioPayload.create("Mix", tracks)
        val chapters = payload.getJSONObject("content").getJSONArray("chapters")
        assertEquals(2, chapters.length())
        assertEquals("First", chapters.getJSONObject(0).getString("title"))
        assertEquals("Second", chapters.getJSONObject(1).getString("title"))
        assertEquals("yoto:#abc123", chapters.getJSONObject(1).getJSONArray("tracks")
            .getJSONObject(0).getString("trackUrl"))
        val media = payload.getJSONObject("metadata").getJSONObject("media")
        assertEquals(25.0, media.getDouble("duration"), 0.001)
        assertEquals(2000L, media.getLong("fileSize"))
    }

    @Test fun verificationRejectsChangedContent() {
        val card = YotoAudioPayload.create("Mix", tracks, existing = CloudPlaylistReceipt("abc12"))
        assertTrue(YotoAudioGateway.matches(card, "abc12", "Mix", tracks))
        assertFalse(YotoAudioGateway.matches(card, "abc12", "Mix", tracks.reversed()))
        assertFalse(YotoAudioGateway.matches(card, "other", "Mix", tracks))
        assertFalse(YotoAudioGateway.matches(card, "abc12", "Other", tracks))
        card.put("deleted", true)
        assertFalse(YotoAudioGateway.matches(card, "abc12", "Mix", tracks))
    }
}
