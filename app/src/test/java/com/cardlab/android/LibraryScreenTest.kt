package com.cardlab.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryScreenTest {
    private val audio = Playlist("aaaa1", "Bedtime", null, null, updatedAt = 200)
    private val podcast = Playlist("bbbb2", "Amazing Animals", null, null, podcast = true, updatedAt = 100)
    private val untimed = Playlist("cccc3", "Afternoon", null, null)
    private val library = listOf(audio, podcast, untimed)

    @Test fun searchFiltersAndSortKeepStableIds() {
        assertEquals(listOf("bbbb2"), libraryItems(library, " animals ", LibraryFilter.PODCASTS, LibrarySort.TITLE_ASC).map { it.id })
        assertEquals(listOf(untimed, audio), libraryItems(library, "", LibraryFilter.PLAYLISTS, LibrarySort.TITLE_ASC))
        assertEquals(listOf(audio, podcast, untimed), libraryItems(library, "", LibraryFilter.ALL, LibrarySort.UPDATED))
        assertEquals(listOf(audio, podcast, untimed), libraryItems(library, "", LibraryFilter.ALL, LibrarySort.TITLE_DESC))
    }

    @Test fun recentItemsKeepLocalOrderAndIgnoreDeletedIdsAndDuplicates() {
        assertEquals(listOf(podcast, audio), recentLibraryItems(library, listOf("gone", podcast.id, podcast.id)))
    }

    @Test fun yotoMetadataIdentifiesPodcastsAndUpdateTime() {
        val parsed = YotoClient.parseLibrary("""{"cards":[
          {"cardId":"aaaa1","title":"A playlist"},
          {"cardId":"bbbb2","title":"A podcast","metadata":{"feedUrl":"https://example.org/rss"},"updatedAt":"2025-03-01T00:00:00.000Z"},
          {"cardId":"cccc3","title":"A deleted item","deleted":true}
        ]}""")
        assertEquals(listOf("aaaa1", "bbbb2"), parsed.map { it.id })
        assertTrue(parsed.last().podcast)
        assertEquals(java.time.Instant.parse("2025-03-01T00:00:00Z").toEpochMilli(), parsed.last().updatedAt)
    }

    @Test fun cardToolsAndPlaylistSettingsReturnToTheirOrigins() {
        val cards = AppNavigation().select(AppPage.Cards)
        assertEquals(cards, cards.open(AppPage.CardManagement).open(AppPage.History).back().back())
        val playlist = AppNavigation().select(AppPage.Home).open(AppPage.Library).open(AppPage.PlaylistDetail)
        assertEquals(playlist, AppNavigation.restore(playlist.open(AppPage.Settings).save()).back())
        assertEquals(AppPage.Library, playlist.back().current)
    }
}
