package com.cardlab.android

import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class PodcastFeedsTest {
    private val pinned = PodcastEpisode("p", "Favourite", "https://example.com/p.mp3", 10L)
    private val played = PodcastEpisode("l", "Already marked", "https://example.com/l.mp3", 40L)
    private val recent = PodcastEpisode("n", "Newest", "https://example.com/n.mp3", 30L)
    private val older = PodcastEpisode("o", "Older", "https://example.com/o.mp3", 20L)
    private val recipe = PodcastRecipe("https://example.com/rss", "Show", listOf(recent, older, pinned, played),
        pinned = setOf(pinned.id), listened = setOf(played.id), maximum = 2)

    @Test fun favouritesRemainFixedAndFreshDiscoveryReservesRoomForPins() {
        assertEquals(listOf(pinned), recipe.selected())
        val fresh = recipe.copy(mode = PodcastMode.DISCOVERY)
        assertEquals(listOf(recent, pinned), fresh.selected())
        assertEquals(listOf(pinned, recent), fresh.copy(newestFirst = false).selected())
        val shuffled = fresh.copy(shuffle = true)
        assertEquals(shuffled.selected(), shuffled.selected())
    }

    @Test fun refreshRetainsPinnedEpisodesRemovedFromFeed() {
        val refreshed = recipe.refreshed(PodcastFeed("Updated show", listOf(older, recent)))
        assertEquals("Updated show", refreshed.title)
        assertEquals(listOf(pinned), refreshed.selected())
        assertFalse(refreshed.episodes.contains(played))
        assertEquals(0L, parsePodcastDate("Thu, 01 Jan 1970 00:00:00 GMT"))
    }

    @Test fun downloadsRequirePublicAddressesAndCredentialFreeTlsUrls() {
        assertTrue(publicDownloadUrl("https://example.com/audio?temporary=signature".toHttpUrl()))
        assertFalse(publicDownloadUrl("http://example.com/audio".toHttpUrl()))
        assertFalse(publicDownloadUrl("https://user:secret@example.com/audio".toHttpUrl()))
        assertFalse(publicDownloadUrl("https://example.com:8443/audio".toHttpUrl()))
        assertFalse(publicDownloadUrl("https://localhost/audio".toHttpUrl()))
        listOf("127.0.0.1", "169.254.169.254", "192.168.0.5", "10.0.0.1", "100.64.3.4", "::1", "fc00::1").forEach {
            assertFalse(isPublicAddress(InetAddress.getByName(it)))
        }
        assertTrue(isPublicAddress(InetAddress.getByName("1.1.1.1")))
    }
}
