package com.cardlab.android

import org.junit.Assert.*
import org.junit.Test

class AlternativePlaylistImporterTest {
    @Test fun csvHandlesQuotesAndDuplicates() {
        val text = "Track Name,Artist Name(s),Duration (ms)\r\n\"Song, One\",A;B,1234\r\n\"Song, One\",A;B,1234"
        val result = AlternativePlaylistImporter.parse("Mix", text, PlaylistImportFormat.CSV)
        assertEquals(2, result.playlist.tracks.size)
        assertEquals(ImportedTrack("Song, One", listOf("A","B"), 1234L), result.playlist.tracks.first())
        assertEquals(result.playlist.tracks.first(), result.playlist.tracks.last())
    }
    @Test fun m3uUsesMetadataWithoutAcquiringAudio() {
        val result = AlternativePlaylistImporter.parse("Mix", "#EXTM3U\n#EXTINF:180,Artist - Song\nhttps://example.com/private.mp3?secret=x\nOther.mp3", PlaylistImportFormat.M3U)
        assertEquals(ImportedTrack("Song", listOf("Artist"), 180000L), result.playlist.tracks.first())
        assertEquals("Other", result.playlist.tracks.last().title)
        assertNull(result.playlist.tracks.first().sourceId)
    }
    @Test fun textPreservesOrder() {
        val result = AlternativePlaylistImporter.parse("Mix", "A - First\nSecond\nA - First", PlaylistImportFormat.TEXT)
        assertEquals(listOf("First","Second","First"), result.playlist.tracks.map { it.title })
    }
    @Test fun csvReportsBadDuration() {
        val result = AlternativePlaylistImporter.parse("Mix", "title,duration_ms\nSong,-1", PlaylistImportFormat.CSV)
        assertNull(result.playlist.tracks.first().durationMs)
        assertEquals(1, result.warnings.size)
    }
    @Test(expected = IllegalArgumentException::class) fun malformedCsvRejected() {
        AlternativePlaylistImporter.parse("Mix", "title\n\"unfinished", PlaylistImportFormat.CSV)
    }
}
